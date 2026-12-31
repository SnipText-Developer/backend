package com.sniptext.domain.template.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.sniptext.domain.template.entity.Shortcut;
import com.sniptext.domain.template.entity.Template;
import com.sniptext.domain.template.exception.TrashErrorCode;
import com.sniptext.domain.template.repository.TemplateRepository;
import com.sniptext.domain.template.service.dto.command.TrashPurgeCommand;
import com.sniptext.domain.template.service.dto.command.TrashRestoreCommand;
import com.sniptext.domain.template.service.dto.result.TemplateShortcutAssignResult;
import com.sniptext.domain.template.service.dto.result.TrashEmptyResult;
import com.sniptext.domain.template.service.dto.result.TrashPurgeResult;
import com.sniptext.domain.template.support.TrashRetention;
import com.sniptext.domain.user.exception.UserErrorCode;
import com.sniptext.domain.user.service.UserCommandService;
import com.sniptext.global.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TrashCommandService {

	private final TemplateRepository templateRepository;

	private final UserCommandService userCommandService;

	private final TemplateCommandService templateCommandService;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	/**
	 * 휴지통 템플릿을 내 템플릿으로 되돌린다. 한도·자동 번호·저장 규칙은 생성·갤러리 저장과 같다.
	 * 휴지통에 없으면 TRASH404_1, 한도 도달이면 TEMPLATE403_1, 번호 2~99가 모두 차면 TEMPLATE409_2 (앞의 것이 먼저다).
	 * 회원 잠금이 트랜잭션의 첫 조회여야 한다. MySQL 기본 격리 수준(REPEATABLE READ)은 첫 일반 조회 시점의 스냅샷을 끝까지 쓰므로,
	 * 템플릿을 먼저 읽으면 잠금을 기다리는 사이 커밋된 생성·복구를 개수 검사와 단축어 조회가 보지 못한다.
	 * 같은 템플릿을 동시에 복구해도 잠금으로 줄을 서므로, 뒤에 온 요청은 이미 꺼낸 템플릿을 읽어 TRASH404_1이 된다.
	 * 템플릿 행도 잠가 읽는다. 영구 삭제·비우기·정리 배치는 모두 회원 행을 먼저 잠가 복구와 줄을 서지만,
	 * 회원을 잠그지 않고 지우는 경로가 생겨도 저장 전에 행이 지워져 500이 나지 않게 하기 위해서다.
	 * 잠금 조회는 스냅샷을 만들지 않으므로 이어지는 개수 검사가 옛 값을 보는 문제는 생기지 않는다.
	 * 엔티티를 읽으므로 본문 복호화에 실패하는 행은 복구도 500이다.
	 */
	@Transactional
	public TemplateShortcutAssignResult restore(TrashRestoreCommand command) {
		userCommandService.lockUser(command.userId());

		Template template = templateRepository.findTrashedByIdAndUserIdForUpdate(command.templateId(), command.userId())
			.orElseThrow(() -> new BusinessException(TrashErrorCode.TRASHED_TEMPLATE_NOT_FOUND));

		templateCommandService.validateTemplateLimit(command.userId());

		Shortcut original = template.getShortcut();
		template.restore(templateCommandService.assignShortcut(command.userId(), original));

		return TemplateShortcutAssignResult.of(templateCommandService.save(template), original);
	}

	/**
	 * 본인 휴지통의 템플릿 하나를 영구 삭제한다. 없는 ID, 다른 회원의 템플릿, 휴지통 밖 템플릿, 이미 지운 템플릿은 TRASH404_1.
	 * 엔티티를 읽지 않고 삭제 쿼리로 지우므로 본문 복호화에 실패하는 행도 지운다.
	 * 복구·비우기와 같이 회원 행을 먼저 잠근다. 같은 회원의 휴지통 쓰기가 줄을 서므로, 같은 템플릿을 동시에 지우거나 복구와 겹치면
	 * 뒤에 온 쪽은 조건에 맞는 행이 없어 TRASH404_1이 된다. 잠금 순서(회원 행 → 템플릿 행)가 같아 서로 교착하지 않는다.
	 */
	@Transactional
	public TrashPurgeResult purge(TrashPurgeCommand command) {
		userCommandService.lockUser(command.userId());
		int deleted = templateRepository.deleteTrashedByIdAndUserId(command.templateId(), command.userId());
		if (deleted == 0) {
			throw new BusinessException(TrashErrorCode.TRASHED_TEMPLATE_NOT_FOUND);
		}
		return new TrashPurgeResult(command.templateId());
	}

	/**
	 * 본인 휴지통을 모두 영구 삭제하고 지운 개수를 돌려준다. 비어 있어도 성공이다. 읽지 않고 지우는 이유는 purge와 같다.
	 * 회원 행을 먼저 잠가야 한다. 비우기는 (user_id, deleted_at) 인덱스 → 기본 키 순서로 행을 잠그고, 복구는 기본 키를 잠근 뒤
	 * 저장할 때 같은 인덱스를 고치므로, 둘이 줄을 서지 않으면 교착이 나서 한쪽이 500이 된다.
	 */
	@Transactional
	public TrashEmptyResult empty(Long userId) {
		userCommandService.lockUser(userId);
		return new TrashEmptyResult(templateRepository.deleteTrashedByUserId(userId));
	}

	/**
	 * 휴지통에 들어간 지 30일이 지난 템플릿을 모든 회원에게서 영구 삭제하고 지운 개수를 돌려준다 (매일 00:10 정리 배치가 부른다).
	 * 삭제 시각으로 여러 회원의 행을 한 번에 지우면 복구와 교착이 난다 (배치는 삭제 시각 인덱스 → 기본 키, 복구는 기본 키 → 같은 인덱스).
	 * 그래서 대상 회원을 먼저 찾고, 회원마다 따로 트랜잭션을 열어 비우기와 같은 순서(회원 행 → 템플릿 행)로 잠근 뒤 지운다.
	 * 같은 회원의 복구·영구 삭제·비우기와 줄을 서므로, 겹친 복구는 먼저 잠근 쪽에 따라 성공하거나 TRASH404_1이 되고 500이 나지 않는다.
	 * 한 번에 잡는 잠금도 회원 한 명의 휴지통으로 줄어든다. 기준 시각은 시작할 때 한 번 정하고, 도는 동안 30일이 된 템플릿은 다음 날 지운다.
	 * 한 회원에서 잠금을 얻지 못하면(대기 시간 초과·교착) 그 회원만 건너뛰고 다음 날 다시 지운다. 멈추면 ID가 뒤인 회원이 모두 밀린다.
	 * 그 밖의 예외(DB 장애 등)는 회원마다 되풀이될 뿐이라 그대로 올려 배치를 멈춘다.
	 */
	public int purgeExpired() {
		LocalDateTime cutoff = TrashRetention.purgeCutoff(LocalDateTime.now(clock));
		int total = 0;
		for (Long userId : templateRepository.findUserIdsHavingTrashedUntil(cutoff)) {
			try {
				total += purgeExpiredOf(userId, cutoff);
			} catch (PessimisticLockingFailureException e) {
				log.warn("휴지통 정리 중 잠금 실패, 다음 회원으로 넘어감: userId={}", userId, e);
			}
		}
		return total;
	}

	/**
	 * 탈퇴한 회원이면 잠금이 USER404_1을 던진다. 그 회원의 복구·영구 삭제·비우기도 같은 잠금에서 막혀 겹칠 요청이 없으므로 잠그지 않고 지운다.
	 * 예외가 난 트랜잭션은 롤백 전용이 되므로 트랜잭션이 끝난 뒤 바깥에서 거르고 새 트랜잭션으로 지운다.
	 */
	private int purgeExpiredOf(Long userId, LocalDateTime cutoff) {
		try {
			return Objects.requireNonNull(transactionTemplate.execute(status -> {
				userCommandService.lockUser(userId);
				return templateRepository.deleteTrashedByUserIdUntil(userId, cutoff);
			}));
		} catch (BusinessException e) {
			if (e.getResultCode() != UserErrorCode.USER_NOT_FOUND) {
				throw e;
			}
			return Objects.requireNonNull(
				transactionTemplate.execute(status -> templateRepository.deleteTrashedByUserIdUntil(userId, cutoff)));
		}
	}

}
