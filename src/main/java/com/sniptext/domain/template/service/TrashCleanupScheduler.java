package com.sniptext.domain.template.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.sniptext.global.config.TimeConfig;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * 매일 00:10(KST) 휴지통에 들어간 지 30일이 지난 템플릿을 영구 삭제한다. 지우는 규칙은 {@link TrashCommandService#purgeExpired()}에 있다.
 * <p>
 * 서버가 여러 대이거나 배포 중 새·옛 컨테이너가 겹쳐도 셰드락으로 한 번만 돈다.
 * lockAtLeastFor는 서버끼리 시계가 조금 어긋나도, 먼저 끝난 서버가 잠금을 풀자마자 늦게 깬 서버가 다시 돌지 않게 1분 잡아 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TrashCleanupScheduler {

	static final String LOCK_NAME = "trash-cleanup";

	private final TrashCommandService trashCommandService;

	@Scheduled(cron = "0 10 0 * * *", zone = TimeConfig.KST_ZONE_ID)
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
	public void purgeExpiredTrash() {
		int deleted = trashCommandService.purgeExpired();
		log.info("휴지통 정리 완료: deleted={}", deleted);
	}

}
