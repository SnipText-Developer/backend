package com.sniptext.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.auth.repository.RefreshTokenRepository;
import com.sniptext.domain.auth.service.AuthCommandService;
import com.sniptext.domain.auth.service.RefreshTokenIssuer;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionLinkCodeIssueCommand;
import com.sniptext.domain.user.entity.User;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.domain.user.service.UserCommandService;
import com.sniptext.fixture.ExtensionLinkCodeFixture;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import jakarta.servlet.http.Cookie;

/**
 * S2 명세 24번. 실제로 커밋되는지 보려고 클래스에 @Transactional을 붙이지 않는다.
 * 대신 회원을 직접 지운다 (토큰·연결 코드는 외래키 CASCADE로 함께 지워진다).
 */
@Import(MutableClockConfiguration.class)
class AuthExtensionTokenControllerTest extends IntegrationTestSupport {

	private static final String PATH = "/api/v1/auth/extension/token";
	private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 26, 14, 0);

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private ExtensionLinkCodeRepository extensionLinkCodeRepository;

	@Autowired
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private RefreshTokenIssuer refreshTokenIssuer;

	@Autowired
	private AuthCommandService authCommandService;

	@Autowired
	private UserCommandService userCommandService;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private MutableClock clock;

	private User user;
	private String webToken;
	private String linkCode;

	@BeforeEach
	void setUp() {
		clock.setTo(FIXED);
		user = userRepository.save(UserFixture.user("link@gmail.com"));
		webToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(user.getId()));
		linkCode = authCommandService.issueExtensionLinkCode(
			new AuthExtensionLinkCodeIssueCommand(user.getId(), webToken)).linkCode();
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("접근 토큰 없이 연결 코드만으로 200 AUTH200_4, 토큰 2개와 만료 시각, 회원 정보를 본문으로 주고 쿠키는 쓰지 않는다")
	void exchange() throws Exception {
		request(linkCode)
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.isSuccess").value(true))
			.andExpect(jsonPath("$.code").value("AUTH200_4"))
			.andExpect(jsonPath("$.message").value("확장 프로그램에 로그인되었습니다."))
			.andExpect(jsonPath("$.result.length()").value(5))
			.andExpect(jsonPath("$.result.accessTokenExpiresAt").value("2026-12-26T14:30:00+09:00"))
			.andExpect(jsonPath("$.result.refreshTokenExpiresAt").value("2027-01-09T14:00:00+09:00"))
			.andExpect(jsonPath("$.result.user.length()").value(5))
			.andExpect(jsonPath("$.result.user.userId").value(user.getId()))
			.andExpect(jsonPath("$.result.user.nickname").value(user.getNickname()))
			.andExpect(jsonPath("$.result.user.email").value(user.getEmail()))
			.andExpect(jsonPath("$.result.user.profileImageUrl").value(user.getProfileImageUrl()))
			.andExpect(jsonPath("$.result.user.loginType").value("GOOGLE"));
	}

	@Test
	@DisplayName("받은 접근 토큰으로 내 정보를 볼 수 있고, 응답의 만료 시각은 토큰에 담긴 만료 시각과 같다")
	void accessTokenWorks() throws Exception {
		String body = body(request(linkCode));
		String accessToken = JsonPath.read(body, "$.result.accessToken");

		mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.result.userId").value(user.getId()));

		String claims = new String(Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]), StandardCharsets.UTF_8);
		long exp = JsonPath.<Number>read(claims, "$.exp").longValue();
		assertThat(OffsetDateTime.parse(JsonPath.<String>read(body, "$.result.accessTokenExpiresAt")).toEpochSecond())
			.isEqualTo(exp);
	}

	@Test
	@DisplayName("재발급 토큰은 해시로만, 확장용으로 웹과 다른 계보에 저장되고 만료 시각은 응답과 같다")
	void savesExtensionToken() throws Exception {
		String refreshToken = JsonPath.read(body(request(linkCode)), "$.result.refreshToken");

		RefreshToken web = findToken(webToken);
		RefreshToken extension = findToken(refreshToken);
		assertThat(extension.getUserId()).isEqualTo(user.getId());
		assertThat(extension.getClientType()).isEqualTo(ClientType.EXTENSION);
		assertThat(extension.getFamilyId()).isNotEqualTo(web.getFamilyId());
		assertThat(extension.getExpiresAt()).isEqualTo(LocalDateTime.of(2027, 1, 9, 14, 0));
		assertThat(web.isRevoked()).isFalse();
	}

	@Test
	@DisplayName("한 번 쓴 코드는 사용 시각이 남고, 다시 보내면 AUTH401_6이며 먼저 받은 토큰은 그대로다")
	void usedCode() throws Exception {
		String refreshToken = JsonPath.read(body(request(linkCode)), "$.result.refreshToken");
		assertThat(extensionLinkCodeRepository.findAll()).singleElement()
			.satisfies(code -> assertThat(code.getUsedAt()).isEqualTo(FIXED));

		assertRejected(linkCode);

		assertThat(findToken(refreshToken).isRevoked()).isFalse();
		assertThat(refreshTokenRepository.count()).isEqualTo(2);
	}

	@Test
	@DisplayName("모르는 코드면 AUTH401_6이다")
	void unknownCode() throws Exception {
		assertRejected("lc_unknown");
		assertNoExtensionToken();
	}

	@Test
	@DisplayName("발급 1분이 되는 순간부터 AUTH401_6이고, 1마이크로초 전에는 성공한다")
	void expiryBoundary() throws Exception {
		clock.setTo(FIXED.plusMinutes(1));
		assertRejected(linkCode);
		assertNoExtensionToken();

		clock.setTo(FIXED.plusMinutes(1).minusNanos(1_000));
		request(linkCode).andExpect(status().isOk());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"{}", "{\"linkCode\": null}", "{\"linkCode\": \"\"}", "{\"linkCode\": \"  \"}"})
	@DisplayName("linkCode가 없거나 비어 있으면 COMMON400_1이다")
	void blankCode(String json) throws Exception {
		mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(json))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("COMMON400_1"));
	}

	@Test
	@DisplayName("코드를 받은 뒤 탈퇴한 회원이면 USER404_1이고 토큰을 만들지 않는다")
	void deletedUser() throws Exception {
		Long deletedId = userRepository.save(UserFixture.deletedUser("gone@gmail.com", FIXED)).getId();
		extensionLinkCodeRepository.save(
			ExtensionLinkCodeFixture.linkCode(deletedId, RefreshTokenFixture.hashOf("lc_gone")));

		request("lc_gone")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("USER404_1"));

		assertNoExtensionToken();
	}

	@Test
	@DisplayName("웹에서 로그아웃하면 그 전에 받은 코드는 AUTH401_6이다")
	void afterLogout() throws Exception {
		logout();

		assertRejected(linkCode);
		assertNoExtensionToken();
	}

	@Test
	@DisplayName("확장이 연결된 뒤 웹에서 로그아웃하면 확장의 재발급 토큰도 폐기된다")
	void logoutRevokesExtensionToken() throws Exception {
		String refreshToken = JsonPath.read(body(request(linkCode)), "$.result.refreshToken");

		logout();

		assertThat(findToken(refreshToken).isRevoked()).isTrue();
	}

	@Test
	@DisplayName("웹 토큰의 재사용이 감지되면 그 회원의 확장 토큰과 안 쓴 코드도 못 쓰고, 다른 웹 로그인과 다른 회원의 확장은 그대로다")
	void webReuseRevokesExtension() throws Exception {
		String extensionToken = JsonPath.read(body(request(linkCode)), "$.result.refreshToken");
		String otherWebToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(user.getId()));
		String unusedCode = authCommandService.issueExtensionLinkCode(
			new AuthExtensionLinkCodeIssueCommand(user.getId(), otherWebToken)).linkCode();
		Long otherId = userRepository.save(UserFixture.user("other@gmail.com")).getId();
		String otherUserToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForExtensionLink(otherId));
		reissue(webToken).andExpect(status().isOk());

		reissue(webToken).andExpect(status().isUnauthorized());

		assertThat(findToken(extensionToken).isRevoked()).isTrue();
		assertRejected(unusedCode);
		assertThat(findToken(otherWebToken).isRevoked()).isFalse();
		assertThat(findToken(otherUserToken).isRevoked()).isFalse();
	}

	@Test
	@DisplayName("로그아웃 뒤 남은 옛 웹 쿠키로 재발급을 불러도, 다시 로그인해 연결한 확장은 끊기지 않는다")
	void staleCookieKeepsExtension() throws Exception {
		logout();
		String newWebToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(user.getId()));
		String newCode = authCommandService.issueExtensionLinkCode(
			new AuthExtensionLinkCodeIssueCommand(user.getId(), newWebToken)).linkCode();
		String extensionToken = JsonPath.read(body(request(newCode)), "$.result.refreshToken");

		reissue(webToken).andExpect(status().isUnauthorized());

		assertThat(findToken(extensionToken).isRevoked()).isFalse();
	}

	@Test
	@DisplayName("옛 웹 로그인의 토큰이 모두 만료됐으면 그 토큰으로 재발급을 불러도, 다시 로그인해 연결한 확장은 끊기지 않는다")
	void expiredFamilyKeepsExtension() throws Exception {
		reissue(webToken).andExpect(status().isOk());
		clock.setTo(FIXED.plusDays(14));
		String newWebToken = transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(user.getId()));
		String newCode = authCommandService.issueExtensionLinkCode(
			new AuthExtensionLinkCodeIssueCommand(user.getId(), newWebToken)).linkCode();
		String extensionToken = JsonPath.read(body(request(newCode)), "$.result.refreshToken");

		reissue(webToken).andExpect(status().isUnauthorized());

		assertThat(findToken(extensionToken).isRevoked()).isFalse();
	}

	@Test
	@DisplayName("같은 코드로 동시에 두 번 오면 하나만 200이고 확장 토큰도 하나만 생긴다")
	void concurrentExchange() throws Exception {
		Callable<Integer> exchange = () -> request(linkCode).andReturn().getResponse().getStatus();
		CountDownLatch start = new CountDownLatch(1);
		Callable<Integer> waiting = () -> {
			start.await();
			return exchange.call();
		};
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<Integer> first = executor.submit(waiting);
			Future<Integer> second = executor.submit(waiting);
			start.countDown();

			assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 401);
		}
		assertThat(extensionTokens()).hasSize(1);
	}

	@Test
	@DisplayName("로그아웃이 처리되는 중에 오면 끝날 때까지 기다렸다가 AUTH401_6이 되고, 유효한 토큰이 남지 않는다")
	void waitsForConcurrentLogout() throws Exception {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			// 로그아웃이 토큰을 폐기하고 코드를 지우기 직전에 교환 요청이 온 상황.
			// 회원 행을 먼저 잠그지 않으면 교환이 코드 행을 쥔 채 회원 행을 기다려, 로그아웃의 코드 삭제와 교착이 난다
			Future<Integer> exchanging = transactionTemplate.execute(status -> {
				userCommandService.lockUser(user.getId());
				refreshTokenRepository.revokeAllByUserId(user.getId(), FIXED);
				Future<Integer> request = executor.submit(() -> request(linkCode).andReturn().getResponse().getStatus());
				assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
				extensionLinkCodeRepository.deleteUnusedByUserId(user.getId());
				return request;
			});

			assertThat(exchanging.get(10, TimeUnit.SECONDS)).isEqualTo(401);
		}
		assertThat(refreshTokenRepository.findAll()).allMatch(RefreshToken::isRevoked);
	}

	private ResultActions request(String code) throws Exception {
		return mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
			.content("{\"linkCode\": \"%s\"}".formatted(code)));
	}

	private ResultActions reissue(String refreshToken) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/reissue").cookie(new Cookie("refreshToken", refreshToken)));
	}

	private void logout() throws Exception {
		mockMvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("refreshToken", webToken))).andExpect(status().isOk());
	}

	private static String body(ResultActions result) throws Exception {
		return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	private RefreshToken findToken(String rawToken) {
		return refreshTokenRepository.findByTokenHash(RefreshTokenFixture.hashOf(rawToken)).orElseThrow();
	}

	private List<RefreshToken> extensionTokens() {
		return refreshTokenRepository.findAll().stream()
			.filter(token -> token.getClientType() == ClientType.EXTENSION)
			.toList();
	}

	private void assertRejected(String code) throws Exception {
		request(code)
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("AUTH401_6"))
			.andExpect(jsonPath("$.message").value("연결 시간이 지났어요. 다시 로그인해주세요."))
			.andExpect(jsonPath("$.result").value(nullValue()));
	}

	private void assertNoExtensionToken() {
		assertThat(extensionTokens()).isEmpty();
	}

}
