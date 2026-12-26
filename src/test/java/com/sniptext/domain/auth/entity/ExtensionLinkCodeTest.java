package com.sniptext.domain.auth.entity;

import static com.sniptext.fixture.ExtensionLinkCodeFixture.EXPIRES_AT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sniptext.fixture.RefreshTokenFixture;

class ExtensionLinkCodeTest {

	private static final String HASH = RefreshTokenFixture.hash(1);

	@Test
	@DisplayName("연결 코드를 만들면 받은 값이 들어가고 쓰지 않은 상태로 시작한다")
	void create() {
		ExtensionLinkCode linkCode = ExtensionLinkCode.create(1L, HASH, EXPIRES_AT);

		assertThat(linkCode.getUserId()).isEqualTo(1L);
		assertThat(linkCode.getCodeHash()).isEqualTo(HASH);
		assertThat(linkCode.getExpiresAt()).isEqualTo(EXPIRES_AT);
		assertThat(linkCode.getUsedAt()).isNull();
	}

	@ParameterizedTest
	@ValueSource(ints = {63, 65})
	@DisplayName("해시가 64자가 아니면 IllegalArgumentException이고 메시지에 해시를 넣지 않는다")
	void hashLength(int length) {
		String hash = "a".repeat(length);

		assertThatThrownBy(() -> ExtensionLinkCode.create(1L, hash, EXPIRES_AT))
			.isInstanceOf(IllegalArgumentException.class)
			.message().doesNotContain(hash);
	}

	@Test
	@DisplayName("필수 값이 없으면 IllegalArgumentException")
	void missingValues() {
		assertThatThrownBy(() -> ExtensionLinkCode.create(null, HASH, EXPIRES_AT))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> ExtensionLinkCode.create(1L, null, EXPIRES_AT))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> ExtensionLinkCode.create(1L, HASH, null))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
