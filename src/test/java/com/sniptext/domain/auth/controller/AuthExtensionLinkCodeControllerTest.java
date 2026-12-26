package com.sniptext.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.jayway.jsonpath.JsonPath;
import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.entity.ExtensionLinkCode;
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.auth.repository.RefreshTokenRepository;
import com.sniptext.domain.auth.service.RefreshTokenIssuer;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.domain.user.service.UserCommandService;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import jakarta.servlet.http.Cookie;

/**
 * S2 명세 23번. 실제로 커밋되는지 보려고 클래스에 @Transactional을 붙이지 않는다.
 * 대신 회원을 직접 지운다 (연결 코드는 외래키 CASCADE로 함께 지워진다).
 */
@Import(MutableClockConfiguration.class)
class AuthExtensionLinkCodeControllerTest extends IntegrationTestSupport {

	private static final String PATH = "/api/v1/auth/extension/link-codes";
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
	private UserCommandService userCommandService;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private MutableClock clock;

	private Long userId;

	@BeforeEach
	void setUp() {
		clock.setTo(FIXED);
		userId = userRepository.save(UserFixture.user("link@gmail.com")).getId();
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("로그인한 회원이 부르면 201 AUTH201_2로 코드와 1분 뒤 만료 시각(+09:00)을 주고 캐시하지 않는다")
	void issue() throws Exception {
		String body = mockMvc.perform(request(userId, login(userId)))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.isSuccess").value(true))
			.andExpect(jsonPath("$.code").value("AUTH201_2"))
			.andExpect(jsonPath("$.message").value("확장 연결 코드가 발급되었습니다."))
			.andExpect(jsonPath("$.result.length()").value(2))
			.andExpect(jsonPath("$.result.linkCode").value(startsWith("lc_")))
			.andExpect(jsonPath("$.result.expiresAt").value("2026-12-26T14:01:00+09:00"))
			.andReturn().getResponse().getContentAsString();

		String linkCode = JsonPath.read(body, "$.result.linkCode");
		assertThat(extensionLinkCodeRepository.findAll()).singleElement().satisfies(saved -> {
			assertThat(saved.getUserId()).isEqualTo(userId);
			assertThat(saved.getCodeHash()).isEqualTo(RefreshTokenFixture.hashOf(linkCode));
		});
	}

	@Test
	@DisplayName("접근 토큰이 없으면 COMMON401_1이고 코드를 만들지 않는다 (다른 인증 API와 달리 로그인이 필요하다)")
	void withoutToken() throws Exception {
		mockMvc.perform(post(PATH))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("COMMON401_1"))
			.andExpect(jsonPath("$.result").value(nullValue()));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	@Test
	@DisplayName("위조된 접근 토큰이면 COMMON401_2이고 코드를 만들지 않는다")
	void invalidToken() throws Exception {
		mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer invalid.access.token"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("COMMON401_2"));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	@Test
	@DisplayName("쿼리로 다른 회원 번호를 보내도 로그인한 회원의 코드가 발급된다")
	void ignoresUserIdParameter() throws Exception {
		Long otherId = userRepository.save(UserFixture.user("other@gmail.com")).getId();

		mockMvc.perform(request(userId, login(userId)).param("userId", otherId.toString()))
			.andExpect(status().isCreated());

		assertThat(extensionLinkCodeRepository.findAll()).extracting(ExtensionLinkCode::getUserId)
			.containsExactly(userId);
	}

	@Test
	@DisplayName("재발급 토큰 쿠키가 없거나 모르는 값이면 AUTH401_5다")
	void withoutCookie() throws Exception {
		assertRejected(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(userId)));
		assertRejected(request(userId, "unknown-token"));
	}

	@Test
	@DisplayName("다른 회원의 재발급 토큰이거나 확장의 재발급 토큰이면 AUTH401_5다")
	void otherUserOrExtensionToken() throws Exception {
		Long otherId = userRepository.save(UserFixture.user("other@gmail.com")).getId();
		String extensionToken = transactionTemplate.execute(status ->
			refreshTokenIssuer.issueForReissue(userId, ClientType.EXTENSION, RefreshTokenFixture.FAMILY_ID));

		assertRejected(request(userId, login(otherId)));
		assertRejected(request(userId, extensionToken));
	}

	@Test
	@DisplayName("재발급 토큰이 만료되기 1마이크로초 전에는 발급되고, 만료 시각부터는 AUTH401_5다")
	void expiryBoundary() throws Exception {
		String token = login(userId);

		clock.setTo(FIXED.plus(RefreshTokenIssuer.TTL));
		assertRejected(request(userId, token));

		clock.setTo(FIXED.plus(RefreshTokenIssuer.TTL).minusNanos(1_000));
		mockMvc.perform(request(userId, token)).andExpect(status().isCreated());
	}

	@Test
	@DisplayName("로그아웃한 뒤에는 남은 접근 토큰과 이전 쿠키로 불러도 AUTH401_5다")
	void afterLogout() throws Exception {
		String token = login(userId);
		mockMvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("refreshToken", token))).andExpect(status().isOk());

		assertRejected(request(userId, token));
	}

	@Test
	@DisplayName("재발급으로 교체된 이전 쿠키면 AUTH401_5지만, 계보를 폐기하지 않아 새 토큰은 계속 쓸 수 있다")
	void rotatedTokenKeepsFamily() throws Exception {
		String oldToken = login(userId);
		String newToken = mockMvc.perform(post("/api/v1/auth/reissue").cookie(new Cookie("refreshToken", oldToken)))
			.andExpect(status().isOk())
			.andReturn().getResponse().getCookie("refreshToken").getValue();

		assertRejected(request(userId, oldToken));

		mockMvc.perform(request(userId, newToken)).andExpect(status().isCreated());
	}

	@Test
	@DisplayName("로그아웃이 끝나기 전에 부르면 기다렸다가 AUTH401_5가 되어 코드가 남지 않는다")
	void waitsForConcurrentLogout() throws Exception {
		String token = login(userId);
		String accessToken = bearer(userId);
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			// 로그아웃과 같은 순서로 처리하고 커밋 직전에 멈춘 상태를 만든다
			Future<Integer> issuing = transactionTemplate.execute(status -> {
				userCommandService.lockUser(userId);
				refreshTokenRepository.revokeAllByUserId(userId, FIXED);
				extensionLinkCodeRepository.deleteUnusedByUserId(userId);
				Future<Integer> request = executor.submit(() -> mockMvc.perform(post(PATH)
						.header(HttpHeaders.AUTHORIZATION, accessToken).cookie(new Cookie("refreshToken", token)))
					.andReturn().getResponse().getStatus());
				assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
				return request;
			});

			assertThat(issuing.get(10, TimeUnit.SECONDS)).isEqualTo(401);
		}
		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	@Test
	@DisplayName("탈퇴한 회원의 토큰이면 USER404_1이다")
	void deletedUser() throws Exception {
		Long deletedId = userRepository.save(UserFixture.deletedUser("gone@gmail.com", FIXED.minusDays(1))).getId();

		mockMvc.perform(request(deletedId, login(deletedId)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("USER404_1"));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	private String login(Long ownerId) {
		return transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(ownerId));
	}

	private MockHttpServletRequestBuilder request(Long ownerId, String refreshToken) {
		return post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(ownerId)).cookie(new Cookie("refreshToken", refreshToken));
	}

	/** 거절되면 코드가 저장되지 않고, 쿠키도 건드리지 않는다. */
	private void assertRejected(MockHttpServletRequestBuilder request) throws Exception {
		mockMvc.perform(request)
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("AUTH401_5"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

}
