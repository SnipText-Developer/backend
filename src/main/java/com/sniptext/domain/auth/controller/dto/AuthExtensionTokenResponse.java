package com.sniptext.domain.auth.controller.dto;

import java.time.LocalDateTime;

import com.sniptext.domain.auth.entity.SocialProvider;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionTokenResult;
import com.sniptext.domain.user.service.dto.result.UserDetailResult;

/** 확장 토큰 발급 결과 (S2 명세 24번). 확장은 쿠키를 쓰지 않으므로 재발급 토큰도 본문에 담는다. */
public record AuthExtensionTokenResponse(
	String accessToken,
	LocalDateTime accessTokenExpiresAt,
	String refreshToken,
	LocalDateTime refreshTokenExpiresAt,
	AuthExtensionUserResponse user
) {

	public static AuthExtensionTokenResponse from(AuthExtensionTokenResult result) {
		return new AuthExtensionTokenResponse(
			result.accessToken(),
			result.accessTokenExpiresAt(),
			result.refreshToken(),
			result.refreshTokenExpiresAt(),
			AuthExtensionUserResponse.from(result.user())
		);
	}

	/** 토큰과 이메일은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionTokenResponse[userId=%s]".formatted(user.userId());
	}

	/** 확장 프로필 첫 표시용 회원 정보. 필드는 내 정보(S1 명세 5번)와 같다. */
	public record AuthExtensionUserResponse(
		Long userId,
		String nickname,
		String email,
		String profileImageUrl,
		SocialProvider loginType
	) {

		static AuthExtensionUserResponse from(UserDetailResult result) {
			return new AuthExtensionUserResponse(result.userId(), result.nickname(), result.email(),
				result.profileImageUrl(), result.loginType());
		}

		/** 이메일은 로그에 남기지 않는다. */
		@Override
		public String toString() {
			return "AuthExtensionUserResponse[userId=%s]".formatted(userId);
		}

	}

}
