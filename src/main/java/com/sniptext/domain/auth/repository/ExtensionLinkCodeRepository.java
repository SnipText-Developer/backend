package com.sniptext.domain.auth.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sniptext.domain.auth.entity.ExtensionLinkCode;

public interface ExtensionLinkCodeRepository extends JpaRepository<ExtensionLinkCode, Long> {

	/** 회원의 아직 쓰지 않은 연결 코드를 지워 더는 쓸 수 없게 한다 (로그아웃). 이미 쓴 코드는 다시 쓸 수 없으므로 남긴다. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from ExtensionLinkCode c where c.userId = :userId and c.usedAt is null")
	int deleteUnusedByUserId(@Param("userId") Long userId);

}
