package com.sniptext.domain.auth.controller.dto;

import com.sniptext.domain.auth.service.dto.command.AuthExtensionTokenIssueCommand;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/** 연결 코드로 확장 토큰 발급 (S2 명세 24번). */
public record AuthExtensionTokenRequest(
	@Schema(description = "23번에서 받은 연결 코드 (1분, 한 번만 쓸 수 있음)", requiredMode = Schema.RequiredMode.REQUIRED,
		example = "lc_8Qm2xV7rTn0bY4kJ9wLs3eHd")
	@NotBlank String linkCode
) {

	public AuthExtensionTokenIssueCommand toCommand() {
		return new AuthExtensionTokenIssueCommand(linkCode);
	}

	/** 연결 코드는 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionTokenRequest[]";
	}

}
