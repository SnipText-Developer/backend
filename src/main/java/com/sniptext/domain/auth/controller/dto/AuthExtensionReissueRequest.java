package com.sniptext.domain.auth.controller.dto;

import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.service.dto.command.AuthReissueCommand;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/** 확장 접근 토큰 재발급 (S2 명세 25번). */
public record AuthExtensionReissueRequest(
	@Schema(description = "확장에 저장된 재발급 토큰", requiredMode = Schema.RequiredMode.REQUIRED,
		example = "rt_Jx92kLm0Qa7Vb3Nc8Pz1Ws4Yd")
	@NotBlank String refreshToken
) {

	public AuthReissueCommand toCommand() {
		return new AuthReissueCommand(refreshToken, ClientType.EXTENSION);
	}

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionReissueRequest[]";
	}

}
