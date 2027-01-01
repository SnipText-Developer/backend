package com.sniptext.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.auth.repository.SocialAccountRepository;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionLinkCodeIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionTokenIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLoginCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLogoutCommand;
import com.sniptext.domain.auth.service.dto.command.AuthReissueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthSignUpCommand;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.ExtensionLinkCodeFixture;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.SocialAccountFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.global.client.google.GoogleAccount;
import com.sniptext.global.client.google.GoogleAuthCodeClient;
import com.sniptext.global.client.google.GoogleLoginException;
import com.sniptext.global.exception.BusinessException;
import com.sniptext.global.security.JwtTokenProvider;
import com.sniptext.global.security.SignupTokenClaims;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * 인증 실패 지표. 실패 하나에 맞는 이유만 1 오르고 나머지는 그대로인지 모든 카운터를 비교해 확인한다.
 * 카운터는 테스트끼리 공유하므로 값이 아니라 늘어난 만큼을 본다. 커밋까지 보려고 @Transactional을 붙이지 않고 회원을 직접 지운다.
 */
@Import(MutableClockConfiguration.class)
class AuthFailureMetricsTest extends IntegrationTestSupport {

	private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 26, 14, 0);
	private static final String SUB = "109876543210987654321";
	private static final String EMAIL = "metrics@gmail.com";
	private static final AuthLoginCommand LOGIN = new AuthLoginCommand("code", "verifier", "https://sniptext.kr/callback");

	@MockitoBean
	private GoogleAuthCodeClient googleAuthCodeClient;

	@Autowired
	private AuthCommandService authCommandService;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private SocialAccountRepository socialAccountRepository;

	@Autowired
	private ExtensionLinkCodeRepository extensionLinkCodeRepository;

	@Autowired
	private RefreshTokenIssuer refreshTokenIssuer;

	@Autowired
	private JwtTokenProvider jwtTokenProvider;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private MutableClock clock;

	private Long userId;
	private Long deletedUserId;

	@BeforeEach
	void setUp() {
		clock.setTo(FIXED);
		userId = userRepository.save(UserFixture.user(EMAIL)).getId();
		deletedUserId = userRepository.save(UserFixture.deletedUser("gone@gmail.com", FIXED.minusDays(1))).getId();
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("모든 실패를 0으로 미리 등록하고, 태그는 action·client·reason만 쓴다")
	void registersAllAtZero() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();

		new AuthFailureMetrics(registry);

		assertThat(registry.find(AuthFailureMetrics.NAME).counters()).hasSize(18).allSatisfy(counter -> {
			assertThat(counter.count()).isZero();
			assertThat(counter.getId().getTags()).extracting(Tag::getKey).containsExactly("action", "client", "reason");
		});
	}

	@Test
	@DisplayName("로그인 실패를 구글 거절·구글 장애·탈퇴 회원으로 나눠 센다")
	void login() {
		given(googleAuthCodeClient.exchange(LOGIN.code(), LOGIN.codeVerifier(), LOGIN.redirectUri()))
			.willReturn(Optional.empty())
			.willThrow(new GoogleLoginException("구글 토큰 교환 실패: 503 unknown"))
			.willReturn(Optional.of(new GoogleAccount(SUB, EMAIL, null, null)));
		socialAccountRepository.save(SocialAccountFixture.google(deletedUserId, SUB));

		assertCounted("login/web/google_rejected", () -> authCommandService.login(LOGIN));
		assertCounted("login/web/google_unavailable", () -> authCommandService.login(LOGIN));
		assertCounted("login/web/user_not_found", () -> authCommandService.login(LOGIN));
	}

	@Test
	@DisplayName("가입 실패를 가입용 토큰 오류·이미 가입됨으로 나눠 센다")
	void signUp() {
		String signupToken = jwtTokenProvider.issueSignupToken(new SignupTokenClaims(SUB, EMAIL, null, null));

		assertCounted("signup/web/token_invalid", () -> authCommandService.signUp(new AuthSignUpCommand("invalid")));
		assertCounted("signup/web/already_signed_up",
			() -> authCommandService.signUp(new AuthSignUpCommand(signupToken)));
	}

	@Test
	@DisplayName("웹 재발급 실패를 토큰 없음과 유효하지 않은 토큰(모르는 값·확장 토큰·만료)으로 나눠 센다")
	void reissueInvalid() {
		String webToken = webToken(userId);
		String extensionToken = extensionToken(userId);

		assertCounted("reissue/web/token_missing", () -> reissue(null, ClientType.WEB));
		assertCounted("reissue/web/token_missing", () -> reissue(" ", ClientType.WEB));
		assertCounted("reissue/web/token_invalid", () -> reissue("unknown", ClientType.WEB));
		assertCounted("reissue/web/token_invalid", () -> reissue(extensionToken, ClientType.WEB));
		clock.advance(RefreshTokenIssuer.TTL);
		assertCounted("reissue/web/token_invalid", () -> reissue(webToken, ClientType.WEB));
	}

	@Test
	@DisplayName("로그인이 살아 있을 때 옛 토큰이 오면 재사용, 그 로그인이 끊긴 뒤 또 오면 끝난 로그인의 토큰으로 센다")
	void reissueReused() {
		String webToken = webToken(userId);
		reissue(webToken, ClientType.WEB);

		assertCounted("reissue/web/token_reused", () -> reissue(webToken, ClientType.WEB));
		assertCounted("reissue/web/token_revoked", () -> reissue(webToken, ClientType.WEB));
	}

	@Test
	@DisplayName("로그아웃 뒤 남은 토큰으로 재발급하면 재사용이 아니라 끝난 로그인의 토큰으로 센다")
	void reissueAfterLogout() {
		String webToken = webToken(userId);
		String extensionToken = extensionToken(userId);
		authCommandService.logout(new AuthLogoutCommand(webToken));

		assertCounted("reissue/web/token_revoked", () -> reissue(webToken, ClientType.WEB));
		assertCounted("reissue/extension/token_revoked", () -> reissue(extensionToken, ClientType.EXTENSION));
	}

	@Test
	@DisplayName("확장의 재발급 실패는 웹과 따로 센다")
	void reissueExtension() {
		String extensionToken = extensionToken(userId);
		reissue(extensionToken, ClientType.EXTENSION);

		assertCounted("reissue/extension/token_reused", () -> reissue(extensionToken, ClientType.EXTENSION));
		assertCounted("reissue/extension/token_invalid", () -> reissue("unknown", ClientType.EXTENSION));
	}

	@Test
	@DisplayName("탈퇴한 회원의 재발급·연결 코드 발급·확장 토큰 발급을 각각 센다")
	void deletedUser() {
		String webToken = webToken(deletedUserId);
		String extensionToken = extensionToken(deletedUserId);
		extensionLinkCodeRepository.save(
			ExtensionLinkCodeFixture.linkCode(deletedUserId, RefreshTokenFixture.hashOf("lc_deleted")));

		assertCounted("reissue/web/user_not_found", () -> reissue(webToken, ClientType.WEB));
		assertCounted("reissue/extension/user_not_found", () -> reissue(extensionToken, ClientType.EXTENSION));
		assertCounted("extension_link_code/web/user_not_found", () -> issueLinkCode(deletedUserId, webToken));
		assertCounted("extension_token/extension/user_not_found", () -> issueExtensionToken("lc_deleted"));
	}

	@Test
	@DisplayName("연결 코드 발급은 쿠키가 없거나 폐기된 토큰이면, 확장 토큰 발급은 모르는·만료된·이미 쓴 코드면 센다")
	void extensionLink() {
		String webToken = webToken(userId);
		String usedCode = issueLinkCode(userId, webToken);
		String expiredCode = issueLinkCode(userId, webToken);
		issueExtensionToken(usedCode);
		reissue(webToken, ClientType.WEB);

		assertCounted("extension_link_code/web/token_invalid", () -> issueLinkCode(userId, null));
		assertCounted("extension_link_code/web/token_invalid", () -> issueLinkCode(userId, webToken));
		assertCounted("extension_token/extension/code_invalid", () -> issueExtensionToken("lc_unknown"));
		assertCounted("extension_token/extension/code_invalid", () -> issueExtensionToken(usedCode));
		clock.advance(Duration.ofMinutes(1));
		assertCounted("extension_token/extension/code_invalid", () -> issueExtensionToken(expiredCode));
	}

	@Test
	@DisplayName("성공한 로그인·재발급·확장 연결과, 토큰이 없어도 성공인 로그아웃은 세지 않는다")
	void successIsNotCounted() {
		socialAccountRepository.save(SocialAccountFixture.google(userId, SUB));
		given(googleAuthCodeClient.exchange(LOGIN.code(), LOGIN.codeVerifier(), LOGIN.redirectUri()))
			.willReturn(Optional.of(new GoogleAccount(SUB, EMAIL, null, null)));
		Map<String, Double> before = counts();

		String webToken = reissue(authCommandService.login(LOGIN).refreshToken(), ClientType.WEB);
		issueExtensionToken(issueLinkCode(userId, webToken));
		authCommandService.logout(new AuthLogoutCommand(null));
		authCommandService.logoutExtension(new AuthLogoutCommand("unknown"));

		assertThat(counts()).isEqualTo(before);
	}

	private void assertCounted(String expected, ThrowingCallable action) {
		Map<String, Double> counts = counts();

		assertThatThrownBy(action).isInstanceOf(BusinessException.class);

		counts.merge(expected, 1.0, Double::sum);
		assertThat(counts()).isEqualTo(counts);
	}

	private Map<String, Double> counts() {
		return meterRegistry.find(AuthFailureMetrics.NAME).counters().stream().collect(Collectors.toMap(
			counter -> String.join("/", counter.getId().getTag("action"), counter.getId().getTag("client"),
				counter.getId().getTag("reason")), Counter::count));
	}

	private String webToken(Long ownerId) {
		return transactionTemplate.execute(status -> refreshTokenIssuer.issueForNewLogin(ownerId));
	}

	private String extensionToken(Long ownerId) {
		return transactionTemplate.execute(status -> refreshTokenIssuer.issueForExtensionLink(ownerId));
	}

	private String reissue(String refreshToken, ClientType clientType) {
		return authCommandService.reissue(new AuthReissueCommand(refreshToken, clientType)).refreshToken();
	}

	private String issueLinkCode(Long ownerId, String refreshToken) {
		return authCommandService.issueExtensionLinkCode(
			new AuthExtensionLinkCodeIssueCommand(ownerId, refreshToken)).linkCode();
	}

	private void issueExtensionToken(String linkCode) {
		authCommandService.issueExtensionToken(new AuthExtensionTokenIssueCommand(linkCode));
	}

}
