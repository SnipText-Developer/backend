package com.sniptext.domain.auth.service.dto.result;

import java.time.LocalDateTime;

import com.sniptext.domain.user.service.dto.result.UserDetailResult;

/** 확장 토큰 발급 결과. 웹과 달리 재발급 토큰도 응답 본문으로 내보낸다 (확장은 쿠키를 쓰지 않는다). */
public record AuthExtensionTokenResult(
	String accessToken,
	LocalDateTime accessTokenExpiresAt,
	String refreshToken,
	LocalDateTime refreshTokenExpiresAt,
	UserDetailResult user
) {

	/** 토큰과 이메일은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionTokenResult[userId=%s]".formatted(user.userId());
	}

}
