package com.sniptext.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import com.jayway.jsonpath.JsonPath;
import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.entity.RefreshToken;
import com.sniptext.domain.auth.repository.RefreshTokenRepository;
import com.sniptext.domain.auth.service.RefreshTokenIssuer;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.global.security.AccessTokenResult;
import com.sniptext.global.security.JwtTokenProvider;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import jakarta.servlet.http.Cookie;

/**
 * S2 명세 25·26번 (확장 재발급·로그아웃). 실제로 커밋되는지 보려고 클래스에 @Transactional을 붙이지 않는다.
 * 대신 회원을 직접 지운다 (토큰은 외래키 CASCADE로 함께 지워진다).
 */
@Import(MutableClockConfiguration.class)
class AuthExtensionSessionControllerTest extends IntegrationTestSupport {

	private static final String REISSUE = "/api/v1/auth/extension/reissue";
	private static final String LOGOUT = "/api/v1/auth/extension/logout";
	private static final String WEB_REISSUE = "/api/v1/auth/reissue";
	private static final String WEB_LOGOUT = "/api/v1/auth/logout";
	private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 31, 18, 0);

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private RefreshTokenIssuer refreshTokenIssuer;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private MutableClock clock;

	private Long userId;
	private String webToken;
	private String extensionToken;
	private String otherExtensionToken;

	@BeforeEach
	void setUp() {
		clock.setTo(FIXED);
		userId = userRepository.save(UserFixture.user("session@gmail.com")).getId();
		webToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(userId));
		extensionToken = linkExtension(userId);
		otherExtensionToken = linkExtension(userId);
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("재발급하면 200 AUTH200_5, 새 토큰 2개와 만료 시각을 본문으로 주고 쿠키는 쓰지 않는다")
	void reissue() throws Exception {
		clock.advance(Duration.ofHours(1));

		String body = body(send(REISSUE, extensionToken)
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.isSuccess").value(true))
			.andExpect(jsonPath("$.code").value("AUTH200_5"))
			.andExpect(jsonPath("$.message").value("토큰이 재발급되었습니다."))
			.andExpect(jsonPath("$.result.length()").value(4))
			.andExpect(jsonPath("$.result.accessTokenExpiresAt").value("2026-12-31T19:30:00+09:00"))
			.andExpect(jsonPath("$.result.refreshTokenExpiresAt").value("2027-01-14T19:00:00+09:00")));

		assertThat(jwtTokenProvider.parseAccessToken(JsonPath.read(body, "$.result.accessToken")))
			.isEqualTo(new AccessTokenResult.Authenticated(userId));
		RefreshToken old = findToken(extensionToken);
		RefreshToken renewed = findToken(JsonPath.read(body, "$.result.refreshToken"));
		assertThat(old.isRevoked()).isTrue();
		assertThat(renewed.isRevoked()).isFalse();
		assertThat(renewed.getClientType()).isEqualTo(ClientType.EXTENSION);
		assertThat(renewed.getFamilyId()).isEqualTo(old.getFamilyId());
		assertThat(renewed.getExpiresAt()).isEqualTo(LocalDateTime.of(2027, 1, 14, 19, 0));
	}

	@Test
	@DisplayName("이미 쓴 확장 토큰이 다시 오면 AUTH401_5이고 그 확장만 끊긴다. 웹과 다른 확장은 유지된다")
	void reuseRevokesOnlyThisExtension() throws Exception {
		String renewed = JsonPath.read(body(send(REISSUE, extensionToken)), "$.result.refreshToken");

		assertReissueRejected(extensionToken);

		assertThat(findToken(renewed).isRevoked()).isTrue();
		assertActive(webToken, otherExtensionToken);
	}

	@Test
	@DisplayName("같은 확장 토큰으로 동시에 재발급하면 하나만 200이고, 재사용으로 보아 유효한 토큰이 남지 않는다")
	void concurrentReissue() throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		Callable<Integer> reissue = () -> {
			start.await();
			return send(REISSUE, extensionToken).andReturn().getResponse().getStatus();
		};
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<Integer> first = executor.submit(reissue);
			Future<Integer> second = executor.submit(reissue);
			start.countDown();

			assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 401);
		}
		assertThat(familyOf(extensionToken)).hasSize(2).allMatch(RefreshToken::isRevoked);
	}

	@Test
	@DisplayName("만료 시각이 되면 AUTH401_5이고, 1마이크로초 전이면 재발급된다")
	void expiryBoundary() throws Exception {
		clock.setTo(FIXED.plusDays(14).minusNanos(1_000));
		send(REISSUE, extensionToken).andExpect(status().isOk());

		clock.setTo(FIXED.plusDays(14));
		assertReissueRejected(otherExtensionToken);
	}

	@Test
	@DisplayName("모르는 토큰이면 AUTH401_5다")
	void unknownToken() throws Exception {
		assertReissueRejected("unknown-token");
	}

	@Test
	@DisplayName("웹 토큰으로 확장 재발급을 부르면 AUTH401_5이고, 웹 토큰은 폐기되지 않는다")
	void extensionReissueRejectsWebToken() throws Exception {
		assertReissueRejected(webToken);

		assertActive(webToken);
	}

	@Test
	@DisplayName("확장 토큰을 쿠키에 넣어 웹 재발급을 부르면 AUTH401_5이고, 확장 토큰은 폐기되지 않는다")
	void webReissueRejectsExtensionToken() throws Exception {
		mockMvc.perform(post(WEB_REISSUE).cookie(new Cookie("refreshToken", extensionToken)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("AUTH401_5"));

		assertActive(extensionToken);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"refreshToken\": null}", "{\"refreshToken\": \"\"}", "{\"refreshToken\": \" \"}"})
	@DisplayName("재발급 토큰이 비어 있으면 재발급은 COMMON400_1, 로그아웃은 AUTH200_6이다")
	void blankToken(String content) throws Exception {
		sendBody(REISSUE, content).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("COMMON400_1"));
		sendBody(LOGOUT, content).andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("AUTH200_6"));

		assertActive(webToken, extensionToken, otherExtensionToken);
	}

	@Test
	@DisplayName("탈퇴한 회원의 토큰이면 재발급은 USER404_1, 로그아웃은 AUTH200_6이다")
	void deletedUser() throws Exception {
		Long deletedId = userRepository.save(UserFixture.deletedUser("gone@gmail.com", FIXED.minusDays(1))).getId();
		String token = linkExtension(deletedId);

		send(REISSUE, token).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("USER404_1"));
		send(LOGOUT, token).andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("AUTH200_6"));
	}

	@Test
	@DisplayName("로그아웃하면 200 AUTH200_6이고 그 확장만 끊긴다. 웹과 다른 확장은 유지되고 쿠키도 건드리지 않는다")
	void logout() throws Exception {
		send(LOGOUT, extensionToken).andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.isSuccess").value(true))
			.andExpect(jsonPath("$.code").value("AUTH200_6"))
			.andExpect(jsonPath("$.message").value("로그아웃되었습니다."))
			.andExpect(jsonPath("$.result").value(nullValue()));

		assertThat(findToken(extensionToken).isRevoked()).isTrue();
		assertActive(webToken, otherExtensionToken);
		assertReissueRejected(extensionToken);
	}

	@Test
	@DisplayName("재발급이 먼저 끝난 뒤 이전 토큰으로 로그아웃해도 새 토큰까지 폐기된다. 웹과 다른 확장은 유지된다")
	void logoutWithRotatedToken() throws Exception {
		String renewed = JsonPath.read(body(send(REISSUE, extensionToken)), "$.result.refreshToken");

		send(LOGOUT, extensionToken).andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("AUTH200_6"));

		assertThat(findToken(renewed).isRevoked()).isTrue();
		assertActive(webToken, otherExtensionToken);
	}

	@Test
	@DisplayName("모르는 토큰이나 웹 토큰으로 확장 로그아웃을 불러도 성공이고 아무것도 폐기하지 않는다")
	void logoutWithOtherToken() throws Exception {
		for (String token : List.of("unknown-token", webToken)) {
			send(LOGOUT, token).andExpect(status().isOk())
				.andExpect(jsonPath("$.code").value("AUTH200_6"));
		}

		assertActive(webToken, extensionToken, otherExtensionToken);
	}

	@Test
	@DisplayName("만료된 토큰으로 확장 로그아웃을 불러도 성공이다")
	void logoutWithExpiredToken() throws Exception {
		clock.setTo(FIXED.plusDays(14));

		send(LOGOUT, extensionToken).andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("AUTH200_6"));
	}

	@Test
	@DisplayName("확장 토큰을 쿠키에 넣어 웹 로그아웃을 불러도 성공이지만, 웹과 확장 모두 폐기되지 않는다")
	void webLogoutIgnoresExtensionToken() throws Exception {
		mockMvc.perform(post(WEB_LOGOUT).cookie(new Cookie("refreshToken", extensionToken)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("AUTH200_1"));

		assertActive(webToken, extensionToken, otherExtensionToken);
	}

	private String linkExtension(Long ownerId) {
		return transactionTemplate.execute(status -> refreshTokenIssuer.issueForExtensionLink(ownerId));
	}

	private ResultActions send(String path, String refreshToken) throws Exception {
		return sendBody(path, "{\"refreshToken\": \"%s\"}".formatted(refreshToken));
	}

	private ResultActions sendBody(String path, String content) throws Exception {
		return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(content));
	}

	private static String body(ResultActions result) throws Exception {
		return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	private void assertReissueRejected(String refreshToken) throws Exception {
		send(REISSUE, refreshToken)
			.andExpect(status().isUnauthorized())
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.code").value("AUTH401_5"))
			.andExpect(jsonPath("$.message").value("다시 로그인해주세요."))
			.andExpect(jsonPath("$.result").value(nullValue()));
	}

	private void assertActive(String... rawTokens) {
		assertThat(rawTokens).allSatisfy(token -> assertThat(findToken(token).isRevoked()).isFalse());
	}

	private RefreshToken findToken(String rawToken) {
		return refreshTokenRepository.findByTokenHash(RefreshTokenFixture.hashOf(rawToken)).orElseThrow();
	}

	private List<RefreshToken> familyOf(String rawToken) {
		String familyId = findToken(rawToken).getFamilyId();
		return refreshTokenRepository.findAll().stream()
			.filter(token -> token.getFamilyId().equals(familyId))
			.toList();
	}

}
