package com.sniptext.domain.auth.controller.dto;

import com.sniptext.domain.auth.service.dto.command.AuthLogoutCommand;

import io.swagger.v3.oas.annotations.media.Schema;

/** 확장 로그아웃 (S2 명세 26번). 토큰이 비어 있어도 성공이라 빈 값을 막지 않는다. */
public record AuthExtensionLogoutRequest(
	@Schema(description = "확장에 저장된 재발급 토큰", requiredMode = Schema.RequiredMode.REQUIRED,
		example = "rt_Pq81sNd2Lk6Xw0Ve4Ry9Bm5Tc")
	String refreshToken
) {

	public AuthLogoutCommand toCommand() {
		return new AuthLogoutCommand(refreshToken);
	}

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionLogoutRequest[]";
	}

}
