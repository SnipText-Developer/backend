package com.sniptext.domain.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import com.sniptext.domain.template.repository.TemplateRepository;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.domain.user.service.UserCommandService;
import com.sniptext.fixture.TemplateFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

/**
 * 휴지통 정리 (00:10 배치가 부르는 서비스). 회원마다 트랜잭션이 따로 커밋되는지 보려고 클래스에 @Transactional을 붙이지 않고,
 * 회원을 직접 지운다 (템플릿은 외래키 CASCADE로 함께 지워진다).
 */
@Import(MutableClockConfiguration.class)
class TrashCleanupTest extends IntegrationTestSupport {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 0, 10);
	private static final LocalDateTime CUTOFF = NOW.minusDays(30);

	@Autowired
	private TrashCommandService trashCommandService;

	@Autowired
	private TemplateRepository templateRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MutableClock clock;

	/** 한 회원의 잠금만 실패시키는 데 쓴다. 나머지는 실제 동작이다 */
	@MockitoSpyBean
	private UserCommandService userCommandService;

	private Long userId;

	@BeforeEach
	void setUp() {
		clock.setTo(NOW);
		userId = userRepository.save(UserFixture.user("trash-cleanup@sniptext.com")).getId();
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("휴지통에 들어간 지 딱 30일이 된 템플릿까지 지우고, 그보다 덜 지난 템플릿은 남긴다")
	void retentionBoundary() {
		Long older = saveTrashed(userId, "/오래", CUTOFF.minusDays(1));
		Long exactly = saveTrashed(userId, "/딱삼십일", CUTOFF);
		Long younger = saveTrashed(userId, "/아직", CUTOFF.plusNanos(1_000));

		int deleted = trashCommandService.purgeExpired();

		assertThat(deleted).isEqualTo(2);
		assertThat(templateRepository.existsById(older)).isFalse();
		assertThat(templateRepository.existsById(exactly)).isFalse();
		assertThat(templateRepository.existsById(younger)).isTrue();
	}

	@Test
	@DisplayName("여러 회원의 휴지통을 함께 지우고, 활성 템플릿은 지우지 않는다")
	void keepsActiveTemplates() {
		Long otherUserId = userRepository.save(UserFixture.user("trash-cleanup-other@sniptext.com")).getId();
		Long mine = saveTrashed(userId, "/견적", CUTOFF.minusDays(1));
		Long others = saveTrashed(otherUserId, "/견적", CUTOFF.minusDays(1));
		Long active = templateRepository.save(TemplateFixture.template(otherUserId, "/회의")).getId();

		int deleted = trashCommandService.purgeExpired();

		assertThat(deleted).isEqualTo(2);
		assertThat(templateRepository.existsById(mine)).isFalse();
		assertThat(templateRepository.existsById(others)).isFalse();
		assertThat(templateRepository.existsById(active)).isTrue();
	}

	/** 엔티티를 읽지 않고 지우므로 본문 복호화를 거치지 않는다 */
	@Test
	@DisplayName("본문을 복호화할 수 없는 행도 지운다")
	void undecryptableContent() {
		Long broken = saveTrashed(userId, "/견적", CUTOFF.minusDays(1));
		jdbcTemplate.update("UPDATE templates SET content = 'not-encrypted' WHERE id = ?", broken);

		assertThat(trashCommandService.purgeExpired()).isEqualTo(1);
		assertThat(templateRepository.existsById(broken)).isFalse();
	}

	/** 탈퇴한 회원은 회원 잠금이 USER404_1이다. 그래도 보관 기간이 지난 본문은 지워야 한다 */
	@Test
	@DisplayName("탈퇴한 회원의 휴지통도 지우고, 뒤에 있는 다른 회원 것도 이어서 지운다")
	void withdrawnUser() {
		Long withdrawnId = userRepository.save(
			UserFixture.deletedUser("trash-cleanup-withdrawn@sniptext.com", NOW.minusDays(40))).getId();
		Long laterUserId = userRepository.save(UserFixture.user("trash-cleanup-later@sniptext.com")).getId();
		Long withdrawns = saveTrashed(withdrawnId, "/견적", CUTOFF.minusDays(1));
		Long laters = saveTrashed(laterUserId, "/견적", CUTOFF.minusDays(1));

		assertThat(trashCommandService.purgeExpired()).isEqualTo(2);
		assertThat(templateRepository.existsById(withdrawns)).isFalse();
		assertThat(templateRepository.existsById(laters)).isFalse();
	}

	/** 멈추면 ID가 뒤인 회원이 모두 다음 날로 밀린다. 실패한 회원은 다음 날 다시 시도한다 */
	@Test
	@DisplayName("한 회원에서 실패하면 그 회원 것은 남기고 뒤에 있는 회원 것은 이어서 지운다")
	void continuesAfterFailure() {
		Long laterUserId = userRepository.save(UserFixture.user("trash-cleanup-later@sniptext.com")).getId();
		Long failed = saveTrashed(userId, "/견적", CUTOFF.minusDays(1));
		Long laters = saveTrashed(laterUserId, "/견적", CUTOFF.minusDays(1));
		// 프록시로 걸면 스텁을 거는 호출이 트랜잭션 검사(MANDATORY)에 먼저 걸린다
		UserCommandService spy = AopTestUtils.getUltimateTargetObject(userCommandService);
		willThrow(new CannotAcquireLockException("lock wait timeout")).given(spy).lockUser(userId);

		assertThat(trashCommandService.purgeExpired()).isEqualTo(1);
		assertThat(templateRepository.existsById(failed)).isTrue();
		assertThat(templateRepository.existsById(laters)).isFalse();
	}

	@Test
	@DisplayName("지울 템플릿이 없으면 0을 돌려준다")
	void nothingToDelete() {
		Long younger = saveTrashed(userId, "/견적", CUTOFF.plusDays(1));

		assertThat(trashCommandService.purgeExpired()).isZero();
		assertThat(templateRepository.existsById(younger)).isTrue();
	}

	private Long saveTrashed(Long ownerId, String shortcut, LocalDateTime deletedAt) {
		return templateRepository.save(TemplateFixture.trashedTemplate(ownerId, shortcut, deletedAt)).getId();
	}

}
