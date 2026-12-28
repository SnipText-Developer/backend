package com.sniptext.domain.auth.service.dto.result;

import java.time.LocalDateTime;

/** 확장 연결 코드 발급 결과. linkCode는 원문이며 이 응답에서만 볼 수 있다 (DB에는 해시만 있다). */
public record AuthExtensionLinkCodeResult(String linkCode, LocalDateTime expiresAt) {

	/** 연결 코드는 로그에 남기지 않는다. */
	@Override
	public String toString() {
		return "AuthExtensionLinkCodeResult[expiresAt=" + expiresAt + "]";
	}

}
