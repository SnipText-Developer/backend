package com.sniptext.domain.auth.service.dto.command;

/** 확장 연결 코드 발급 입력. userId는 접근 토큰의 회원이고, 쿠키가 없으면 refreshToken은 null이다. */
public record AuthExtensionLinkCodeIssueCommand(Long userId, String refreshToken) {

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionLinkCodeIssueCommand[userId=" + userId + "]";
	}

}
