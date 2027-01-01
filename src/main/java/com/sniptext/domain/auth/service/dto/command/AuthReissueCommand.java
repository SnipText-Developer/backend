package com.sniptext.domain.auth.service.dto.command;

import com.sniptext.domain.auth.entity.ClientType;

/** 재발급 입력. 웹은 쿠키가 없으면 refreshToken이 null이다. clientType은 요청한 곳이고, 토큰의 발급처와 다르면 거절한다. */
public record AuthReissueCommand(String refreshToken, ClientType clientType) {

	/** 토큰은 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthReissueCommand[]";
	}

}
