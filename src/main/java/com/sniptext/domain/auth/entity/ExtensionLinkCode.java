package com.sniptext.domain.auth.entity;

import java.time.LocalDateTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.sniptext.global.entity.BaseCreatedTimeEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 확장 연결 코드 (1분, 한 번만). 웹에 로그인된 회원이 받아 크롬 확장에 넘기고, 확장이 토큰으로 바꾼다 (S2 명세 23·24번).
 * 원문은 저장하지 않고 SHA-256 해시(16진수 64자)만 저장한다.
 */
@Getter
@Entity
@Table(name = "extension_link_codes")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExtensionLinkCode extends BaseCreatedTimeEntity {

	public static final int CODE_HASH_LENGTH = 64;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false)
	private Long userId;

	// 컬럼이 CHAR라 VARCHAR로 매핑하면 스키마 검증(validate)에서 기동이 멈춘다
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "code_hash", nullable = false, length = CODE_HASH_LENGTH)
	private String codeHash;

	@Column(name = "expires_at", nullable = false)
	private LocalDateTime expiresAt;

	/** 토큰으로 바꾼 시각. null이면 아직 쓰지 않았다 (만료는 따로 본다) */
	@Column(name = "used_at")
	private LocalDateTime usedAt;

	@Builder(access = AccessLevel.PRIVATE)
	private ExtensionLinkCode(Long userId, String codeHash, LocalDateTime expiresAt) {
		this.userId = userId;
		this.codeHash = codeHash;
		this.expiresAt = expiresAt;
	}

	/** 여기서 실패하면 코드 발급 쪽의 버그라 IllegalArgumentException(500)이다. 메시지에 해시를 넣지 않는다. */
	public static ExtensionLinkCode create(Long userId, String codeHash, LocalDateTime expiresAt) {
		require(userId != null, "회원 ID가 없다");
		require(codeHash != null && codeHash.length() == CODE_HASH_LENGTH, "코드 해시가 64자가 아니다");
		require(expiresAt != null, "만료 시각이 없다");
		return ExtensionLinkCode.builder()
			.userId(userId)
			.codeHash(codeHash)
			.expiresAt(expiresAt)
			.build();
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalArgumentException("확장 연결 코드 규칙 위반: " + message);
		}
	}

}
