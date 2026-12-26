package com.sniptext.fixture;

import java.time.LocalDateTime;

import com.sniptext.domain.auth.entity.ExtensionLinkCode;

/** 테스트용 확장 연결 코드. 생성 인자가 바뀌면 여기만 고친다. */
public final class ExtensionLinkCodeFixture {

	public static final LocalDateTime EXPIRES_AT = LocalDateTime.of(2026, 12, 26, 14, 1);

	private ExtensionLinkCodeFixture() {
	}

	public static ExtensionLinkCode linkCode(Long userId, String codeHash) {
		return ExtensionLinkCode.create(userId, codeHash, EXPIRES_AT);
	}

}
