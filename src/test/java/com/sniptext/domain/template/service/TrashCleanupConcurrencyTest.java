package com.sniptext.domain.template.service;

import static com.sniptext.domain.template.service.ConcurrentRunner.runAtOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.sniptext.domain.template.repository.TemplateRepository;
import com.sniptext.domain.template.service.dto.command.TrashRestoreCommand;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.TemplateFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.global.exception.BusinessException;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

/**
 * 휴지통 정리 배치가 같은 템플릿의 복구와 겹쳐도 500(교착) 없이 한쪽만 성공하는지 실제 트랜잭션으로 확인한다.
 * 클래스에 @Transactional을 붙이지 않는 이유와 1초 기준은 TrashPurgeConcurrencyTest와 같다.
 */
@Import(MutableClockConfiguration.class)
class TrashCleanupConcurrencyTest extends IntegrationTestSupport {

	private static final String SUCCESS = "SUCCESS";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 0, 10);
	private static final LocalDateTime EXPIRED = NOW.minusDays(31);

	@Autowired
	private TrashCommandService trashCommandService;

	/** 복구를 템플릿 잠금 조회 뒤·저장 전에 멈춰 세우는 데만 쓴다. 나머지는 실제 동작이다 */
	@MockitoSpyBean
	private TemplateCommandService templateCommandService;

	@Autowired
	private TemplateRepository templateRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@Autowired
	private MutableClock clock;

	private Long userId;

	@BeforeEach
	void setUp() {
		clock.setTo(NOW);
		userId = userRepository.save(UserFixture.user("cleanup-concurrency@sniptext.com")).getId();
	}

	// 회원을 지우면 외래키(ON DELETE CASCADE)로 템플릿도 지워진다
	@AfterEach
	void tearDown() {
		userRepository.deleteById(userId);
	}

	@Test
	@DisplayName("복구와 정리 배치가 동시에 오면 500 없이 끝나고, DB는 먼저 잠근 쪽의 결과와 같다")
	void restoreAndCleanupAtOnce() throws Exception {
		Long trashedId = saveExpired("/견적");

		List<String> results = runAtOnce(() -> restore(trashedId), this::cleanup);

		if (SUCCESS.equals(results.get(0))) {
			assertThat(results.get(1)).isEqualTo("0");
			assertThat(templateRepository.findById(trashedId).orElseThrow().isInTrash()).isFalse();
		} else {
			assertThat(results).containsExactly("TRASH404_1", "1");
			assertThat(templateRepository.existsById(trashedId)).isFalse();
		}
	}

	@Test
	@DisplayName("복구가 먼저 행을 잡고 있으면 정리 배치는 기다렸다가 복구한 템플릿은 남기고 나머지만 지운다")
	void restoreBeforeCleanup() throws Exception {
		Long restoringId = saveExpired("/견적");
		Long otherExpiredId = saveExpired("/회의");
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		willAnswer(invocation -> {
			locked.countDown();
			await(release);
			return invocation.callRealMethod();
		}).given(templateCommandService).assignShortcut(eq(userId), any());
		CompletableFuture<String> restore = CompletableFuture.supplyAsync(() -> restore(restoringId));
		await(locked);

		CompletableFuture<String> cleanup = CompletableFuture.supplyAsync(this::cleanup);
		assertThatThrownBy(() -> cleanup.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
		release.countDown();

		assertThat(restore.get(10, TimeUnit.SECONDS)).isEqualTo(SUCCESS);
		assertThat(cleanup.get(10, TimeUnit.SECONDS)).isEqualTo("1");
		assertThat(templateRepository.findById(restoringId).orElseThrow().isInTrash()).isFalse();
		assertThat(templateRepository.existsById(otherExpiredId)).isFalse();
	}

	@Test
	@DisplayName("정리 배치가 먼저 지우고 있으면 복구는 기다렸다가 TRASH404_1이고 행은 지워진다")
	void cleanupBeforeRestore() throws Exception {
		Long trashedId = saveExpired("/견적");
		CountDownLatch deleted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		// 바깥 트랜잭션에 합류시켜, 배치가 회원·템플릿을 잠근 채 커밋 직전에 멈춘 상태를 만든다
		CompletableFuture<String> cleanup = CompletableFuture.supplyAsync(() -> transactionTemplate.execute(status -> {
			String result = cleanup();
			deleted.countDown();
			await(release);
			return result;
		}));
		await(deleted);

		CompletableFuture<String> restore = CompletableFuture.supplyAsync(() -> restore(trashedId));
		assertThatThrownBy(() -> restore.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
		release.countDown();

		assertThat(cleanup.get(10, TimeUnit.SECONDS)).isEqualTo("1");
		assertThat(restore.get(10, TimeUnit.SECONDS)).isEqualTo("TRASH404_1");
		assertThat(templateRepository.existsById(trashedId)).isFalse();
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("기다리는 신호가 오지 않았다");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	private Long saveExpired(String shortcut) {
		return templateRepository.save(TemplateFixture.trashedTemplate(userId, shortcut, EXPIRED)).getId();
	}

	private String restore(Long templateId) {
		try {
			trashCommandService.restore(new TrashRestoreCommand(userId, templateId));
			return SUCCESS;
		} catch (BusinessException e) {
			return e.getResultCode().getCode();
		}
	}

	/** 지운 개수를 문자열로 돌려준다 */
	private String cleanup() {
		return String.valueOf(trashCommandService.purgeExpired());
	}

}
