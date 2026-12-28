package com.sniptext.domain.auth.controller.dto;

import java.time.LocalDateTime;

import com.sniptext.domain.auth.service.dto.result.AuthExtensionLinkCodeResult;

/** 확장 연결 코드 발급 결과 (S2 명세 23번). */
public record AuthExtensionLinkCodeResponse(String linkCode, LocalDateTime expiresAt) {

	public static AuthExtensionLinkCodeResponse from(AuthExtensionLinkCodeResult result) {
		return new AuthExtensionLinkCodeResponse(result.linkCode(), result.expiresAt());
	}

	/** 연결 코드는 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionLinkCodeResponse[expiresAt=" + expiresAt + "]";
	}

}
