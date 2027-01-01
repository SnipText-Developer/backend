package com.sniptext.domain.auth.service.dto.command;

/** 로그아웃 입력 (웹·확장 공통). 쿠키나 본문에 토큰이 없으면 refreshToken은 null이다. */
public record AuthLogoutCommand(String refreshToken) {

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthLogoutCommand[]";
	}

}
