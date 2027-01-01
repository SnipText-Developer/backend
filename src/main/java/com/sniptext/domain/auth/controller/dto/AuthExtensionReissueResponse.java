package com.sniptext.domain.auth.controller.dto;

import java.time.LocalDateTime;

import com.sniptext.domain.auth.service.dto.result.AuthReissueResult;

/** 확장 재발급 결과 (S2 명세 25번). 확장은 쿠키를 쓰지 않으므로 새 재발급 토큰도 본문에 담는다. */
public record AuthExtensionReissueResponse(
	String accessToken,
	LocalDateTime accessTokenExpiresAt,
	String refreshToken,
	LocalDateTime refreshTokenExpiresAt
) {

	public static AuthExtensionReissueResponse from(AuthReissueResult result) {
		return new AuthExtensionReissueResponse(result.accessToken(), result.accessTokenExpiresAt(),
			result.refreshToken(), result.refreshTokenExpiresAt());
	}

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionReissueResponse[]";
	}

}
