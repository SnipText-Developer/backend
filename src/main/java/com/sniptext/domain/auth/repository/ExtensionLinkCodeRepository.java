package com.sniptext.domain.auth.repository;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sniptext.domain.auth.entity.ExtensionLinkCode;

public interface ExtensionLinkCodeRepository extends JpaRepository<ExtensionLinkCode, Long> {

	Optional<ExtensionLinkCode> findByCodeHash(String codeHash);

	/**
	 * 아직 쓰지 않았고 만료 전인 코드만 사용 처리한다. 바뀐 행 수가 1이면 이 요청이 코드를 쓴 것이고, 0이면 쓸 수 없는 코드다.
	 * 만료 시각과 같으면 만료다. 확인과 사용 처리가 UPDATE 하나라, 같은 코드로 동시에 와도 한 요청만 1을 받는다.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("update ExtensionLinkCode c set c.usedAt = :now "
		+ "where c.id = :id and c.usedAt is null and c.expiresAt > :now")
	int useIfAvailable(@Param("id") Long id, @Param("now") LocalDateTime now);

	/** 회원의 아직 쓰지 않은 연결 코드를 지워 더는 쓸 수 없게 한다 (로그아웃). 이미 쓴 코드는 다시 쓸 수 없으므로 남긴다. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from ExtensionLinkCode c where c.userId = :userId and c.usedAt is null")
	int deleteUnusedByUserId(@Param("userId") Long userId);

}
