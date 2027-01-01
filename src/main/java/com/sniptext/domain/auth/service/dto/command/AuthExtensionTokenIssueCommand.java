package com.sniptext.domain.auth.service.dto.command;

/** 확장 토큰 발급 입력. linkCode는 23번에서 발급한 연결 코드 원문이고, 빈 값은 요청 단계에서 걸렀다. */
public record AuthExtensionTokenIssueCommand(String linkCode) {

	/** 연결 코드는 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionTokenIssueCommand[]";
	}

}
