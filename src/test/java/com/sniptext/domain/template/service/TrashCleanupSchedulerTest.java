package com.sniptext.domain.template.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

import com.sniptext.domain.template.repository.TemplateRepository;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.TemplateFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.global.config.TimeConfig;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

/**
 * 00:10 휴지통 정리 배치. 테스트에서는 스케줄이 꺼져 있어(SNIPTEXT_SCHEDULING_ENABLED=false) 메서드를 직접 부른다.
 * 잠금은 스케줄과 따로 걸리므로 다른 서버가 잠금을 쥐고 있을 때 건너뛰는지도 여기서 본다.
 */
@Import(MutableClockConfiguration.class)
class TrashCleanupSchedulerTest extends IntegrationTestSupport {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 0, 10);

	@Autowired
	private TrashCleanupScheduler scheduler;

	@Autowired
	private TemplateRepository templateRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private LockProvider lockProvider;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MutableClock clock;

	private Long expiredId;

	private Long recentId;

	@BeforeEach
	void setUp() {
		releaseLock();
		clock.setTo(NOW);
		Long userId = userRepository.save(UserFixture.user("trash-scheduler@sniptext.com")).getId();
		expiredId = templateRepository.save(TemplateFixture.trashedTemplate(userId, "/견적", NOW.minusDays(31))).getId();
		recentId = templateRepository.save(TemplateFixture.trashedTemplate(userId, "/회의", NOW.minusDays(29))).getId();
	}

	@AfterEach
	void tearDown() {
		releaseLock();
		userRepository.deleteAllInBatch();
	}

	/**
	 * lockAtLeastFor(1분) 때문에 앞 테스트의 잠금이 다음 테스트의 실행을 막지 않게 푼다.
	 * 행을 지우면 안 된다. 셰드락은 한 번 만든 잠금 행을 기억하고 다음부터는 고치기만 해서, 행이 없으면 잠금을 못 잡는다.
	 */
	private void releaseLock() {
		jdbcTemplate.update("UPDATE shedlock SET lock_until = locked_at WHERE name = ?", TrashCleanupScheduler.LOCK_NAME);
	}

	@Test
	@DisplayName("매일 00:10 한국 시간으로 실행되도록 걸려 있다")
	void scheduledAtTenPastMidnightKst() throws NoSuchMethodException {
		Scheduled scheduled = TrashCleanupScheduler.class.getMethod("purgeExpiredTrash").getAnnotation(Scheduled.class);

		assertThat(scheduled.cron()).isEqualTo("0 10 0 * * *");
		assertThat(scheduled.zone()).isEqualTo(TimeConfig.KST_ZONE_ID);
	}

	@Test
	@DisplayName("실행하면 보관 기간이 지난 휴지통 템플릿만 지운다")
	void purgesExpiredTrash() {
		scheduler.purgeExpiredTrash();

		assertThat(templateRepository.existsById(expiredId)).isFalse();
		assertThat(templateRepository.existsById(recentId)).isTrue();
	}

	@Test
	@DisplayName("다른 서버가 같은 잠금을 쥐고 있으면 지우지 않고 건너뛴다")
	void skipsWhileLockedElsewhere() {
		SimpleLock heldByOtherServer = lockProvider.lock(new LockConfiguration(
			Instant.now(), TrashCleanupScheduler.LOCK_NAME, Duration.ofMinutes(1), Duration.ZERO)).orElseThrow();
		try {
			scheduler.purgeExpiredTrash();

			assertThat(templateRepository.existsById(expiredId)).isTrue();
		} finally {
			heldByOtherServer.unlock();
		}
	}

}
