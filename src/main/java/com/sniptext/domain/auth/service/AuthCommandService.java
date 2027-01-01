package com.sniptext.domain.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.entity.ExtensionLinkCode;
import com.sniptext.domain.auth.entity.RefreshToken;
import com.sniptext.domain.auth.entity.SocialAccount;
import com.sniptext.domain.auth.entity.SocialProvider;
import com.sniptext.domain.auth.exception.AuthErrorCode;
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.auth.repository.RefreshTokenRepository;
import com.sniptext.domain.auth.repository.SocialAccountRepository;
import com.sniptext.domain.auth.service.AuthFailureMetrics.Failure;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionLinkCodeIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionTokenIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLoginCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLogoutCommand;
import com.sniptext.domain.auth.service.dto.command.AuthReissueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthSignUpCommand;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionLinkCodeResult;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionTokenResult;
import com.sniptext.domain.auth.service.dto.result.AuthLoginResult;
import com.sniptext.domain.auth.service.dto.result.AuthReissueResult;
import com.sniptext.domain.auth.service.dto.result.AuthSignUpResult;
import com.sniptext.domain.user.exception.UserErrorCode;
import com.sniptext.domain.user.service.UserCommandService;
import com.sniptext.domain.user.service.UserQueryService;
import com.sniptext.domain.user.service.dto.command.UserSignUpCommand;
import com.sniptext.global.client.google.GoogleAccount;
import com.sniptext.global.client.google.GoogleAuthCodeClient;
import com.sniptext.global.client.google.GoogleLoginException;
import com.sniptext.global.exception.BusinessException;
import com.sniptext.global.security.JwtTokenProvider;
import com.sniptext.global.security.SignupTokenClaims;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 로그인·가입·재발급·로그아웃과 확장 연결(코드 발급·토큰 발급). 클래스에 @Transactional을 붙이지 않는다.
 * 구글 호출(최대 수 초) 동안 DB 연결을 잡고 있지 않도록, DB 작업만 TransactionTemplate으로 묶는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthCommandService {

	/** 같은 구글 계정·같은 이메일의 가입이 이미 있다는 뜻의 유니크 제약. 그 밖의 무결성 위반은 코드 실수라 500이다 */
	private static final Set<String> ALREADY_SIGNED_UP_UNIQUES = Set.of("uk_users_email", "uk_social_provider_user");

	/** 만료 토큰 정리에서 한 트랜잭션에 지우는 개수. 잠금을 짧게 잡으려고 나눠 지운다 */
	static final int EXPIRED_TOKEN_DELETE_SIZE = 1000;

	/** 만료 토큰 정리 한 묶음이 잠금 충돌로 실패했을 때 시도하는 최대 횟수 */
	static final int EXPIRED_TOKEN_DELETE_MAX_ATTEMPTS = 3;

	/** 확장 연결 코드 수명. 웹이 받은 즉시 확장에 넘기므로 짧게 둔다 (S2 명세 23번) */
	private static final Duration EXTENSION_LINK_CODE_TTL = Duration.ofMinutes(1);

	/** 연결 코드임을 알아볼 수 있게 붙이는 머리말 (명세 예시와 같은 모양) */
	private static final String EXTENSION_LINK_CODE_PREFIX = "lc_";

	/**
	 * 확장에 알려 주는 접근 토큰 수명. JwtTokenProvider의 수명과 같아야 한다.
	 * 다르면 확장이 만료된 토큰을 계속 쓰게 되므로, 토큰에 담긴 만료 시각과 같은지 통합 테스트가 확인한다.
	 */
	private static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(30);

	private final GoogleAuthCodeClient googleAuthCodeClient;
	private final SocialAccountRepository socialAccountRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final ExtensionLinkCodeRepository extensionLinkCodeRepository;
	private final Clock clock;
	private final UserCommandService userCommandService;
	private final UserQueryService userQueryService;
	private final RefreshTokenIssuer refreshTokenIssuer;
	private final JwtTokenProvider jwtTokenProvider;
	private final TransactionTemplate transactionTemplate;
	private final AuthFailureMetrics failureMetrics;

	/**
	 * 구글 인가 코드로 로그인한다. 사용자 실패는 AUTH401_3, 구글 장애는 AUTH502_1.
	 * 처음 온 사용자는 회원을 만들지 않고 가입용 토큰만 준다 (약관 동의 전에는 개인정보를 저장하지 않는다).
	 * 연결된 회원이 탈퇴했으면 USER404_1이다.
	 */
	public AuthLoginResult login(AuthLoginCommand command) {
		GoogleAccount account = exchangeCode(command);

		Optional<SocialAccount> socialAccount = socialAccountRepository.findByProviderAndProviderUserId(
			SocialProvider.GOOGLE, account.subject());
		if (socialAccount.isEmpty()) {
			String signupToken = jwtTokenProvider.issueSignupToken(new SignupTokenClaims(
				account.subject(), account.email(), account.name(), account.pictureUrl()));
			return AuthLoginResult.signUpRequired(signupToken, account.email(), account.name(), account.pictureUrl());
		}

		Long userId = socialAccount.get().getUserId();
		return executeInTransaction(Failure.LOGIN_USER_NOT_FOUND, ClientType.WEB, status -> {
			userCommandService.recordLogin(userId);
			String refreshToken = refreshTokenIssuer.issueForNewLogin(userId);
			return AuthLoginResult.loggedIn(jwtTokenProvider.issueAccessToken(userId), refreshToken, userId,
				userQueryService.getNickname(userId));
		});
	}

	/**
	 * 가입을 완료하고 바로 로그인 처리한다. 회원·소셜 계정·약관 동의·재발급 토큰을 한 트랜잭션으로 저장한다.
	 * 토큰이 만료·위조면 AUTH401_4, 이미 가입됐으면 AUTH409_1.
	 * 유니크 위반 뒤 트랜잭션은 롤백 전용이라, AUTH409_1 변환은 트랜잭션이 끝난 뒤 바깥에서 한다.
	 */
	public AuthSignUpResult signUp(AuthSignUpCommand command) {
		SignupTokenClaims claims = jwtTokenProvider.parseSignupToken(command.signupToken())
			.orElseThrow(() -> failure(Failure.SIGNUP_TOKEN_INVALID, ClientType.WEB, AuthErrorCode.SIGNUP_TOKEN_INVALID));

		try {
			return transactionTemplate.execute(status -> {
				Long userId = userCommandService.signUp(
					new UserSignUpCommand(claims.email(), claims.name(), claims.profileImageUrl()));
				socialAccountRepository.save(SocialAccount.create(userId, SocialProvider.GOOGLE, claims.providerUserId()));
				String refreshToken = refreshTokenIssuer.issueForNewLogin(userId);
				return new AuthSignUpResult(jwtTokenProvider.issueAccessToken(userId), refreshToken, userId,
					userQueryService.getNickname(userId));
			});
		} catch (DataIntegrityViolationException e) {
			// 위반 예외 메시지에는 겹친 이메일이 들어 있으므로 원인으로 붙이거나 로그에 남기지 않는다
			if (isAlreadySignedUp(e)) {
				throw failure(Failure.SIGNUP_ALREADY_SIGNED_UP, ClientType.WEB, AuthErrorCode.ALREADY_SIGNED_UP);
			}
			throw e;
		}
	}

	/**
	 * 재발급 토큰을 새것으로 바꾸고 접근 토큰을 발급한다 (웹은 명세 3번, 확장은 S2 명세 25번).
	 * 토큰이 없거나 모르는 값이거나 만료면 AUTH401_5. 웹 요청에 확장 토큰이 오거나 그 반대여도 AUTH401_5이고,
	 * 그 토큰은 폐기하지 않는다.
	 * 이미 폐기된 토큰이 다시 오거나 같은 토큰으로 동시에 오면 탈취로 보고 계보 전체를 폐기한 뒤 AUTH401_5.
	 * 트랜잭션 안에서 예외를 던지면 계보 폐기까지 롤백되므로, 폐기를 커밋한 뒤 트랜잭션 바깥에서 던진다.
	 * 실패 응답이 모두 AUTH401_5라, 운영에서 구분할 수 있게 이유별로 세고 재사용 감지는 로그도 남긴다 (토큰 값은 넣지 않는다).
	 * 실패는 트랜잭션이 끝난 뒤에 센다. 안에서 세면 커밋에 실패해 500이 된 요청까지 세게 된다.
	 * 탈퇴했거나 없는 회원이면 USER404_1이다 (로그인과 같은 코드).
	 */
	public AuthReissueResult reissue(AuthReissueCommand command) {
		RefreshToken token = findToken(command.refreshToken())
			.filter(found -> found.getClientType() == command.clientType())
			.orElseThrow(() -> failure(
				isBlank(command.refreshToken()) ? Failure.REISSUE_TOKEN_MISSING : Failure.REISSUE_TOKEN_INVALID,
				command.clientType(), AuthErrorCode.REFRESH_TOKEN_INVALID));
		ReissueOutcome outcome = executeInTransaction(Failure.REISSUE_USER_NOT_FOUND, command.clientType(), status -> {
			// 회원 행을 먼저 잠가 같은 회원의 로그아웃과 순서를 정한다. 잠그지 않으면 로그아웃의 전체 폐기 뒤에
			// 이 요청이 새 토큰을 저장해 로그아웃이 풀린다. 탈퇴한 회원도 여기서 USER404_1로 막는다
			userCommandService.lockUser(token.getUserId());
			// 잠금을 기다리는 사이 다른 요청이 이 토큰을 교체했거나 토큰이 만료됐을 수 있다.
			// 그래서 폐기 여부는 잠금 뒤에 다시 읽은 값으로, 만료와 폐기 시각은 잠금을 얻은 뒤의 시각으로 판단한다
			RefreshToken current = refreshTokenRepository.findById(token.getId()).orElse(null);
			LocalDateTime now = LocalDateTime.now(clock);
			if (current == null || (!current.isRevoked() && current.isExpired(now))) {
				return ReissueOutcome.failed(Failure.REISSUE_TOKEN_INVALID);
			}
			if (current.isRevoked() || refreshTokenRepository.revokeIfActive(current.getId(), now) == 0) {
				// 계보를 폐기하면 알 수 없으므로 먼저 확인한다. 폐기된 행 수에는 만료된 토큰도 섞여 있어 쓰지 않는다
				boolean familyAlive = refreshTokenRepository.existsByFamilyIdAndRevokedAtIsNullAndExpiresAtAfter(
					token.getFamilyId(), now);
				refreshTokenRepository.revokeFamily(token.getFamilyId(), now);
				// 훔친 웹 토큰으로 확장 토큰까지 받아 뒀을 수 있어 확장 연결도 끊는다. 계보에 살아 있는 토큰이 없었으면
				// 로그아웃·만료 뒤 남은 옛 토큰일 수 있으므로, 그 토큰 하나로 멀쩡한 확장이 끊기지 않게 그대로 둔다
				if (familyAlive && token.getClientType() == ClientType.WEB) {
					refreshTokenRepository.revokeAllByUserIdAndClientType(token.getUserId(), ClientType.EXTENSION, now);
					extensionLinkCodeRepository.deleteUnusedByUserId(token.getUserId());
				}
				// 탈취 말고도 로그아웃 뒤 남은 탭·확장의 요청이 같은 경로를 탄다
				log.warn("폐기된 재발급 토큰으로 재발급 시도(재사용 또는 로그아웃 뒤 요청), 계보 폐기: userId={}, familyId={}",
					token.getUserId(), token.getFamilyId());
				return ReissueOutcome.failed(
					familyAlive ? Failure.REISSUE_TOKEN_REUSED : Failure.REISSUE_TOKEN_REVOKED);
			}
			String refreshToken = refreshTokenIssuer.issueForReissue(token.getUserId(), token.getClientType(),
				token.getFamilyId());
			return ReissueOutcome.reissued(new AuthReissueResult(
				jwtTokenProvider.issueAccessToken(token.getUserId()), now.plus(ACCESS_TOKEN_TTL),
				refreshToken, now.plus(RefreshTokenIssuer.TTL)));
		});
		if (outcome.failure() != null) {
			throw failure(outcome.failure(), command.clientType(), AuthErrorCode.REFRESH_TOKEN_INVALID);
		}
		return outcome.result();
	}

	/**
	 * 쿠키의 재발급 토큰이 유효(폐기·만료 전)하면 그 회원의 재발급 토큰을 웹·확장 모두 폐기하고 안 쓴 확장 연결 코드를 지운다.
	 * 쿠키가 없거나 모르는·폐기된·만료된 토큰, 확장 토큰이면 폐기하지 않고 그대로 성공이다 (명세 4번).
	 * 폐기·만료 토큰까지 받아 주면, 예전에 샌 토큰 하나로 누구든 그 회원을 언제든 강제 로그아웃시킬 수 있다.
	 */
	public void logout(AuthLogoutCommand command) {
		LocalDateTime requestedAt = LocalDateTime.now(clock);
		findToken(command.refreshToken())
			.filter(token -> token.getClientType() == ClientType.WEB && !token.isRevoked() && !token.isExpired(requestedAt))
			.ifPresent(token -> revokeAfterLock(token.getUserId(), now -> {
				refreshTokenRepository.revokeAllByUserId(token.getUserId(), now);
				// 남겨 두면 로그아웃 뒤에도 최대 1분 동안 그 코드로 확장이 새 토큰을 받을 수 있다
				extensionLinkCodeRepository.deleteUnusedByUserId(token.getUserId());
			}));
	}

	/**
	 * 이 확장의 계보만 폐기한다. 웹과 다른 기기의 확장은 그대로다 (S2 명세 26번).
	 * 토큰이 없거나 모르는 토큰, 웹 토큰이면 폐기하지 않고 그대로 성공이다.
	 * 이미 교체된 토큰이어도 계보를 폐기한다. 재발급이 먼저 끝난 뒤 이전 토큰으로 로그아웃이 오면, 거르는 순간 새 토큰이
	 * 14일 동안 살아남는다. 이전 토큰으로 재발급을 불러도 계보가 폐기되므로, 샌 옛 토큰으로 할 수 있는 일이 늘지는 않는다.
	 */
	public void logoutExtension(AuthLogoutCommand command) {
		findToken(command.refreshToken())
			.filter(token -> token.getClientType() == ClientType.EXTENSION)
			.ifPresent(token -> revokeAfterLock(token.getUserId(),
				now -> refreshTokenRepository.revokeFamily(token.getFamilyId(), now)));
	}

	/**
	 * 회원 행을 먼저 잠가 같은 회원의 재발급과 순서를 정한다. 잠그지 않으면 재발급이 이 폐기 뒤에 새 토큰을 저장해 로그아웃이 풀린다.
	 * 폐기 시각은 재발급과 같이 잠금을 얻은 뒤의 시각으로 정한다.
	 * 탈퇴한 회원이면 잠금이 USER404_1을 던지는데, 그 회원의 재발급은 이미 막혀 있으므로 폐기 없이 성공으로 둔다.
	 * 예외가 난 트랜잭션은 롤백 전용이 되므로 트랜잭션이 끝난 뒤 바깥에서 거른다.
	 */
	private void revokeAfterLock(Long userId, Consumer<LocalDateTime> revocation) {
		try {
			transactionTemplate.executeWithoutResult(status -> {
				userCommandService.lockUser(userId);
				revocation.accept(LocalDateTime.now(clock));
			});
		} catch (BusinessException e) {
			if (e.getResultCode() != UserErrorCode.USER_NOT_FOUND) {
				throw e;
			}
		}
	}

	/**
	 * 크롬 확장에 넘길 일회용 연결 코드를 발급한다. 원문은 결과로만 돌려주고 DB에는 해시만 저장한다.
	 * 같은 회원의 이전 코드는 지우지 않는다 (각자 1분 뒤 만료).
	 * 접근 토큰은 로그아웃해도 만료(30분)까지 살아 있으므로, 웹의 재발급 토큰이 유효한지도 확인한다.
	 * 토큰이 없거나 폐기·만료됐거나, 다른 회원의 것이거나 웹 토큰이 아니면 AUTH401_5. 탈퇴한 회원이면 USER404_1이다.
	 * 재발급과 겹쳐 방금 교체된 이전 토큰이 올 수 있으므로, 폐기된 토큰이어도 재발급과 달리 계보를 폐기하지 않는다.
	 */
	public AuthExtensionLinkCodeResult issueExtensionLinkCode(AuthExtensionLinkCodeIssueCommand command) {
		RefreshToken token = findToken(command.refreshToken())
			.filter(found -> found.getUserId().equals(command.userId()) && found.getClientType() == ClientType.WEB)
			.orElseThrow(() -> failure(Failure.LINK_CODE_TOKEN_INVALID, ClientType.WEB,
				AuthErrorCode.REFRESH_TOKEN_INVALID));
		return executeInTransaction(Failure.LINK_CODE_USER_NOT_FOUND, ClientType.WEB, status -> {
			// 회원 행을 먼저 잠가 같은 회원의 로그아웃과 순서를 정한다. 잠그지 않으면 확인과 저장 사이에 로그아웃이 끝나 코드가 남는다
			userCommandService.lockUser(token.getUserId());
			LocalDateTime now = LocalDateTime.now(clock);
			refreshTokenRepository.findById(token.getId())
				.filter(current -> !current.isRevoked() && !current.isExpired(now))
				.orElseThrow(() -> failure(Failure.LINK_CODE_TOKEN_INVALID, ClientType.WEB,
					AuthErrorCode.REFRESH_TOKEN_INVALID));

			String linkCode = EXTENSION_LINK_CODE_PREFIX + RefreshTokenIssuer.generate();
			LocalDateTime expiresAt = now.plus(EXTENSION_LINK_CODE_TTL);
			extensionLinkCodeRepository.save(
				ExtensionLinkCode.create(token.getUserId(), RefreshTokenIssuer.hash(linkCode), expiresAt));
			return new AuthExtensionLinkCodeResult(linkCode, expiresAt);
		});
	}

	/**
	 * 연결 코드를 한 번 쓰고 확장용 접근 토큰과 재발급 토큰을 발급한다 (S2 명세 24번).
	 * 코드가 없거나 만료(1분)됐거나 이미 쓰였으면 AUTH401_6, 탈퇴한 회원이면 USER404_1이다.
	 */
	public AuthExtensionTokenResult issueExtensionToken(AuthExtensionTokenIssueCommand command) {
		ExtensionLinkCode linkCode = extensionLinkCodeRepository.findByCodeHash(RefreshTokenIssuer.hash(command.linkCode()))
			.orElseThrow(() -> failure(Failure.EXTENSION_TOKEN_CODE_INVALID, ClientType.EXTENSION,
				AuthErrorCode.EXTENSION_LINK_CODE_INVALID));
		Long userId = linkCode.getUserId();
		return executeInTransaction(Failure.EXTENSION_TOKEN_USER_NOT_FOUND, ClientType.EXTENSION, status -> {
			// 회원 행을 먼저 잠가 같은 회원의 로그아웃과 순서를 정한다. 로그아웃이 먼저면 코드가 지워져 있어 아래에서 막히고,
			// 이 요청이 먼저면 여기서 만든 토큰을 로그아웃이 폐기한다
			userCommandService.lockUser(userId);
			// 만료 시각은 토큰을 만들기 전 시각으로 계산한다. 실제 만료보다 늦게 알려 주는 일이 없다
			LocalDateTime now = LocalDateTime.now(clock);
			if (extensionLinkCodeRepository.useIfAvailable(linkCode.getId(), now) == 0) {
				throw failure(Failure.EXTENSION_TOKEN_CODE_INVALID, ClientType.EXTENSION,
					AuthErrorCode.EXTENSION_LINK_CODE_INVALID);
			}
			String refreshToken = refreshTokenIssuer.issueForExtensionLink(userId);
			return new AuthExtensionTokenResult(
				jwtTokenProvider.issueAccessToken(userId), now.plus(ACCESS_TOKEN_TTL),
				refreshToken, now.plus(RefreshTokenIssuer.TTL),
				userQueryService.getDetail(userId));
		});
	}

	/**
	 * 만료된 재발급 토큰을 지우고 지운 개수를 돌려준다 (매일 04:00 정리 배치가 부른다).
	 * 폐기됐지만 만료 전인 토큰은 재사용 감지에 쓰므로 남긴다.
	 * 정해진 개수씩 각자 짧은 트랜잭션으로 지워, 같은 시각의 재발급·로그아웃이 오래 기다리지 않게 한다.
	 * 기준 시각은 시작할 때 한 번 정한다. 도는 동안 새로 만료된 토큰은 다음 날 지운다.
	 * 지워진 토큰이 다시 오면 재사용 감지 없이 AUTH401_5다. 만료돼 어차피 쓸 수 없는 토큰이라 허용한다.
	 */
	public int deleteExpiredRefreshTokens() {
		return deleteExpiredRefreshTokens(EXPIRED_TOKEN_DELETE_SIZE);
	}

	// 테스트에서 나눠 지우기를 작은 개수로 확인하려고 개수를 받는다
	int deleteExpiredRefreshTokens(int deleteSize) {
		if (deleteSize < 1) {
			throw new IllegalArgumentException("한 번에 지울 개수는 1 이상이어야 한다: " + deleteSize);
		}
		LocalDateTime now = LocalDateTime.now(clock);
		int total = 0;
		int deleted;
		do {
			deleted = deleteExpiredChunk(now, deleteSize);
			total += deleted;
		} while (deleted == deleteSize);
		return total;
	}

	/**
	 * 한 묶음을 지운다. 같은 순간 재발급의 계보 폐기나 로그아웃이 같은 만료 행을 건드리면 잠금 순서가 엇갈려 교착이 날 수 있다
	 * (삭제는 만료 인덱스 → 행 → 다른 인덱스, 폐기는 family·user 인덱스 → 행). 새벽이라 드물어서 잠금으로 막지 않는다.
	 * 교착이 나면 InnoDB는 바꾼 행이 적은 쪽을 되돌리므로, 대개 몇 행만 폐기하는 재발급·로그아웃 요청이 COMMON500_1로 실패한다
	 * (04:00 무렵 이 500이 보이면 교착을 먼저 의심한다). 드물게 배치가 되돌려지면 그 묶음만 다시 시도한다.
	 */
	private int deleteExpiredChunk(LocalDateTime now, int deleteSize) {
		for (int attempt = 1; ; attempt++) {
			try {
				return Objects.requireNonNull(
					transactionTemplate.execute(status -> refreshTokenRepository.deleteExpired(now, deleteSize)));
			} catch (PessimisticLockingFailureException e) {
				if (attempt >= EXPIRED_TOKEN_DELETE_MAX_ATTEMPTS) {
					throw e;
				}
				log.warn("만료 재발급 토큰 정리 중 잠금 충돌, 다시 시도: attempt={}", attempt);
			}
		}
	}

	private Optional<RefreshToken> findToken(String rawToken) {
		if (isBlank(rawToken)) {
			return Optional.empty();
		}
		return refreshTokenRepository.findByTokenHash(RefreshTokenIssuer.hash(rawToken));
	}

	private static boolean isBlank(String rawToken) {
		return rawToken == null || rawToken.isBlank();
	}

	/** 실패를 세고, 던질 예외를 돌려준다. */
	private BusinessException failure(Failure failure, ClientType clientType, AuthErrorCode errorCode) {
		failureMetrics.record(failure, clientType);
		return new BusinessException(errorCode);
	}

	/** 트랜잭션으로 실행한다. 회원이 탈퇴했거나 없어서(USER404_1) 실패하면 userNotFound로 세고 예외는 그대로 던진다. */
	private <T> T executeInTransaction(Failure userNotFound, ClientType clientType, TransactionCallback<T> action) {
		try {
			return transactionTemplate.execute(action);
		} catch (BusinessException e) {
			if (e.getResultCode() == UserErrorCode.USER_NOT_FOUND) {
				failureMetrics.record(userNotFound, clientType);
			}
			throw e;
		}
	}

	// 구글 호출 실패 원인에는 응답 내용이 들어 있을 수 있어 원인으로 붙이지 않는다.
	// 응답은 502로만 보이므로 장애·설정 오류를 추적할 수 있게 메시지(HTTP 상태와 구글 오류 종류만 담김)를 남긴다
	private GoogleAccount exchangeCode(AuthLoginCommand command) {
		try {
			return googleAuthCodeClient.exchange(command.code(), command.codeVerifier(), command.redirectUri())
				.orElseThrow(() -> failure(Failure.LOGIN_GOOGLE_REJECTED, ClientType.WEB,
					AuthErrorCode.GOOGLE_LOGIN_REJECTED));
		} catch (GoogleLoginException e) {
			log.warn("구글 로그인 실패: {}", e.getMessage());
			throw failure(Failure.LOGIN_GOOGLE_UNAVAILABLE, ClientType.WEB, AuthErrorCode.GOOGLE_UNAVAILABLE);
		}
	}

	private static boolean isAlreadySignedUp(DataIntegrityViolationException e) {
		for (Throwable cause = e; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation) {
				return violation.getKind() == ConstraintKind.UNIQUE
					&& ALREADY_SIGNED_UP_UNIQUES.contains(withoutTablePrefix(violation.getConstraintName()));
			}
		}
		return false;
	}

	// MySQL은 제약 이름 앞에 테이블 이름을 붙여 알려 준다 (users.uk_users_email)
	private static String withoutTablePrefix(String constraintName) {
		if (constraintName == null) {
			return "";
		}
		return constraintName.substring(constraintName.lastIndexOf('.') + 1);
	}

	/** 재발급 트랜잭션의 결과. 둘 중 하나만 채워진다. 실패해도 계보 폐기를 커밋해야 해서 예외 대신 값으로 돌려준다. */
	private record ReissueOutcome(AuthReissueResult result, Failure failure) {

		static ReissueOutcome reissued(AuthReissueResult result) {
			return new ReissueOutcome(result, null);
		}

		static ReissueOutcome failed(Failure failure) {
			return new ReissueOutcome(null, failure);
		}

	}

}
