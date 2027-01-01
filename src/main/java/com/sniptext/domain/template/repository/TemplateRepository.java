package com.sniptext.domain.template.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sniptext.domain.template.entity.Template;
import com.sniptext.domain.template.repository.dto.TrashTemplateRow;

import jakarta.persistence.LockModeType;

public interface TemplateRepository extends JpaRepository<Template, Long> {

	/** 본인 소유 조회. 휴지통 템플릿도 찾으므로 내 휴지통과 다른 회원 것을 호출자가 구분할 수 있다 */
	Optional<Template> findByIdAndUserId(Long id, Long userId);

	/**
	 * 휴지통을 제외한 본인 템플릿 전체, 생성 순(ID 오름차순). 목록은 페이지를 나누지 않는다.
	 * idx_templates_user_deleted (user_id, deleted_at)는 뒤에 기본 키가 붙어 있어 따로 정렬하지 않는다
	 */
	List<Template> findAllByUserIdAndDeletedAtIsNullOrderByIdAsc(Long userId);

	/**
	 * 본인의 휴지통 템플릿을 비관적 쓰기 잠금으로 찾는다 (SELECT ... FOR UPDATE). 복구가 쓴다.
	 * 영구 삭제·비우기·정리 배치는 모두 회원 행을 먼저 잠그므로 복구와 줄을 서고, 뒤에 온 복구는 여기서 빈 값을 받는다.
	 * 행 잠금은 회원을 잠그지 않고 지우는 경로가 생겨도 저장 전에 행이 사라지지 않게 남겨 둔 것이다.
	 * 잠금 순서는 회원 행 → 템플릿 행이다. 템플릿을 먼저 잠그고 회원을 잠그는 쪽이 생기면 교착이 날 수 있다
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from Template t where t.id = :id and t.userId = :userId and t.deletedAt is not null")
	Optional<Template> findTrashedByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

	/** 휴지통을 제외한 보유 개수. idx_templates_user_deleted (user_id, deleted_at)를 탄다 */
	long countByUserIdAndDeletedAtIsNull(Long userId);

	/**
	 * 회원 템플릿(휴지통 포함)의 가장 늦은 updated_at. 확장 동기화 버전에 쓴다. 템플릿이 없으면 비어 있다.
	 * idx_templates_user_updated (user_id, updated_at)의 끝 값을 읽으므로 행을 훑지 않는다
	 */
	@Query("select max(t.updatedAt) from Template t where t.userId = :userId")
	Optional<LocalDateTime> findLatestUpdatedAt(@Param("userId") Long userId);

	/**
	 * 활성 템플릿(휴지통 제외)에 같은 단축어 비교 키가 있는지. 생성 컬럼 active_shortcut_key는 휴지통이면 NULL이라
	 * 휴지통 조건을 따로 걸지 않아도 되고, 유니크 인덱스 uk_templates_user_active_shortcut을 그대로 탄다
	 */
	boolean existsByUserIdAndActiveShortcutKey(Long userId, String activeShortcutKey);

	/** existsByUserIdAndActiveShortcutKey에서 한 템플릿을 뺀 것. 자기 자신의 단축어는 중복이 아니므로 수정이 쓴다 */
	boolean existsByUserIdAndActiveShortcutKeyAndIdNot(Long userId, String activeShortcutKey, Long id);

	/**
	 * 넘긴 비교 키 중 활성 템플릿(휴지통 제외)이 이미 쓰는 키. 자동 번호 후보를 한 번에 확인할 때 쓴다.
	 * existsByUserIdAndActiveShortcutKey와 같이 생성 컬럼이라 휴지통 조건이 따로 없고, 유니크 인덱스를 그대로 탄다
	 */
	@Query("select t.activeShortcutKey from Template t where t.userId = :userId and t.activeShortcutKey in :keys")
	Set<String> findActiveShortcutKeys(@Param("userId") Long userId, @Param("keys") Collection<String> keys);

	/** 휴지통 개수. idx_templates_user_deleted (user_id, deleted_at)를 탄다 */
	long countByUserIdAndDeletedAtIsNotNull(Long userId);

	/**
	 * 휴지통 첫 페이지. 최근 삭제순, 같은 시각이면 ID가 큰 것부터.
	 * idx_templates_user_deleted는 뒤에 기본 키가 붙어 있어 이 정렬을 인덱스 역방향 스캔으로 처리한다
	 */
	@Query("""
		select new com.sniptext.domain.template.repository.dto.TrashTemplateRow(
			t.id, t.title.value, t.shortcut.value, t.deletedAt)
		from Template t
		where t.userId = :userId and t.deletedAt is not null
		order by t.deletedAt desc, t.id desc
		""")
	List<TrashTemplateRow> findTrashFirstPage(@Param("userId") Long userId, Limit limit);

	/** 휴지통 다음 페이지. 정렬이 같고, 커서가 가리키는 항목 바로 다음부터 읽는다. deleted_at 비교가 있어 휴지통만 걸린다 */
	@Query("""
		select new com.sniptext.domain.template.repository.dto.TrashTemplateRow(
			t.id, t.title.value, t.shortcut.value, t.deletedAt)
		from Template t
		where t.userId = :userId
		and (t.deletedAt < :deletedAt or (t.deletedAt = :deletedAt and t.id < :id))
		order by t.deletedAt desc, t.id desc
		""")
	List<TrashTemplateRow> findTrashAfter(@Param("userId") Long userId, @Param("deletedAt") LocalDateTime deletedAt,
		@Param("id") Long id, Limit limit);

	/**
	 * 본인의 휴지통 템플릿 하나를 엔티티를 읽지 않고 지운다. 지운 행 수(1 또는 0)를 돌려준다.
	 * 엔티티를 읽으면 본문을 복호화하므로, 복호화에 실패하는 행도 지울 수 있게 삭제 쿼리로 둔다.
	 * 지운 행이 1차 캐시에 남아 있으면 같은 트랜잭션의 다음 조회가 이미 없는 행을 돌려주므로 실행 뒤 캐시를 비우고,
	 * 비우면서 아직 내보내지 않은 변경이 사라지지 않게 실행 전에 내보낸다. 호출 뒤에는 미리 읽어 둔 엔티티를 고쳐도 반영되지 않는다
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Template t where t.id = :id and t.userId = :userId and t.deletedAt is not null")
	int deleteTrashedByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

	/** 본인의 휴지통을 모두 지우고 지운 개수를 돌려준다. 읽지 않고 지우는 이유와 캐시 처리는 deleteTrashedByIdAndUserId와 같다 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Template t where t.userId = :userId and t.deletedAt is not null")
	int deleteTrashedByUserId(@Param("userId") Long userId);

	/**
	 * 삭제 시각이 cutoff와 같거나 앞선 휴지통 템플릿을 가진 회원 ID, 오름차순 (00:10 정리 배치).
	 * 회원 ID만 읽어 본문을 복호화하지 않는다. idx_templates_deleted_at (deleted_at)을 탄다
	 */
	@Query("select distinct t.userId from Template t where t.deletedAt <= :cutoff order by t.userId")
	List<Long> findUserIdsHavingTrashedUntil(@Param("cutoff") LocalDateTime cutoff);

	/**
	 * 한 회원의 휴지통에서 삭제 시각이 cutoff와 같거나 앞선 템플릿을 지우고 지운 개수를 돌려준다 (00:10 정리 배치).
	 * 읽지 않고 지우는 이유와 캐시 처리는 deleteTrashedByIdAndUserId와 같다.
	 * 비우기와 같이 idx_templates_user_deleted (user_id, deleted_at)를 타서 잠그는 순서가 비우기와 같다
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from Template t where t.userId = :userId and t.deletedAt <= :cutoff")
	int deleteTrashedByUserIdUntil(@Param("userId") Long userId, @Param("cutoff") LocalDateTime cutoff);

}
