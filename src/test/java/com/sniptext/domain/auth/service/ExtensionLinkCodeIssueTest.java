package com.sniptext.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDateTime;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import com.sniptext.domain.auth.entity.ExtensionLinkCode;
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionLinkCodeResult;
import com.sniptext.domain.user.exception.UserErrorCode;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.global.exception.BusinessException;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

import jakarta.persistence.EntityManager;

/** 확장 연결 코드 발급 (S2 명세 23번) */
@Transactional
@Import(MutableClockConfiguration.class)
class ExtensionLinkCodeIssueTest extends IntegrationTestSupport {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 26, 14, 0);

	@Autowired
	private AuthCommandService authCommandService;

	@Autowired
	private ExtensionLinkCodeRepository extensionLinkCodeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private MutableClock clock;

	private Long userId;

	@BeforeEach
	void setUp() {
		clock.setTo(NOW);
		userId = userRepository.save(UserFixture.user("link@gmail.com")).getId();
	}

	@Test
	@DisplayName("발급하면 1분 뒤 만료되는 코드를 돌려주고, DB에는 원문 대신 해시를 쓰지 않은 상태로 저장한다")
	void issue() {
		AuthExtensionLinkCodeResult result = authCommandService.issueExtensionLinkCode(userId);

		assertThat(result.expiresAt()).isEqualTo(NOW.plusMinutes(1));
		// 비우지 않으면 메모리에 남은 같은 객체를 돌려받아 DB에 저장된 값을 확인하지 못한다
		entityManager.flush();
		entityManager.clear();
		ExtensionLinkCode saved = extensionLinkCodeRepository.findAll().getFirst();
		assertThat(saved.getUserId()).isEqualTo(userId);
		assertThat(saved.getCodeHash()).isEqualTo(RefreshTokenFixture.hashOf(result.linkCode()));
		assertThat(saved.getExpiresAt()).isEqualTo(result.expiresAt());
		assertThat(saved.getUsedAt()).isNull();
	}

	@Test
	@DisplayName("코드는 lc_로 시작하고 뒤는 32바이트 임의값이다")
	void codeFormat() {
		String linkCode = authCommandService.issueExtensionLinkCode(userId).linkCode();

		assertThat(linkCode).startsWith("lc_");
		assertThat(Base64.getUrlDecoder().decode(linkCode.substring(3))).hasSize(32);
	}

	@Test
	@DisplayName("여러 번 발급하면 매번 다른 코드가 나오고 이전 코드는 그대로 남는다")
	void keepsPreviousCodes() {
		AuthExtensionLinkCodeResult first = authCommandService.issueExtensionLinkCode(userId);
		clock.setTo(NOW.plusSeconds(30));
		AuthExtensionLinkCodeResult second = authCommandService.issueExtensionLinkCode(userId);

		assertThat(extensionLinkCodeRepository.findAll())
			.extracting(ExtensionLinkCode::getCodeHash, ExtensionLinkCode::getExpiresAt)
			.containsExactlyInAnyOrder(
				tuple(RefreshTokenFixture.hashOf(first.linkCode()), NOW.plusSeconds(60)),
				tuple(RefreshTokenFixture.hashOf(second.linkCode()), NOW.plusSeconds(90)));
	}

	@Test
	@DisplayName("없거나 탈퇴한 회원이면 USER404_1이고 코드를 저장하지 않는다")
	void inactiveUser() {
		Long deletedUserId = userRepository.save(UserFixture.deletedUser("deleted@gmail.com", NOW.minusDays(1))).getId();

		assertUserNotFound(deletedUserId);
		assertUserNotFound(Long.MAX_VALUE);
		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	private void assertUserNotFound(Long id) {
		assertThatThrownBy(() -> authCommandService.issueExtensionLinkCode(id))
			.isInstanceOf(BusinessException.class)
			.extracting("resultCode")
			.isEqualTo(UserErrorCode.USER_NOT_FOUND);
	}

}
