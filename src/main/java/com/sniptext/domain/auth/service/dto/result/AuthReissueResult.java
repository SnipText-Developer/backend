package com.sniptext.domain.auth.service.dto.result;

import java.time.LocalDateTime;

/** 재발급 결과. refreshToken은 웹에는 쿠키로, 확장에는 응답 본문으로 내보낸다. 만료 시각은 확장 응답에만 쓴다. */
public record AuthReissueResult(
	String accessToken,
	LocalDateTime accessTokenExpiresAt,
	String refreshToken,
	LocalDateTime refreshTokenExpiresAt
) {

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthReissueResult[]";
	}

}
