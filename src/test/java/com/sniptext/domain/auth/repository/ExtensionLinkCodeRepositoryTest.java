package com.sniptext.domain.auth.repository;

import static com.sniptext.fixture.RefreshTokenFixture.hash;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import com.sniptext.domain.auth.entity.ExtensionLinkCode;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.ExtensionLinkCodeFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.support.IntegrationTestSupport;

import jakarta.persistence.EntityManager;

@Transactional
class ExtensionLinkCodeRepositoryTest extends IntegrationTestSupport {

	@Autowired
	private ExtensionLinkCodeRepository extensionLinkCodeRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private EntityManager entityManager;

	private Long userId;

	@BeforeEach
	void setUp() {
		userId = userRepository.save(UserFixture.user("link@gmail.com")).getId();
	}

	@Test
	@DisplayName("저장한 연결 코드를 DB에서 다시 읽으면 값이 같고 발급 시각이 채워져 있다")
	void saveAndRead() {
		Long id = extensionLinkCodeRepository.saveAndFlush(ExtensionLinkCodeFixture.linkCode(userId, hash(1))).getId();
		entityManager.clear();

		ExtensionLinkCode found = extensionLinkCodeRepository.findById(id).orElseThrow();

		assertThat(found.getUserId()).isEqualTo(userId);
		assertThat(found.getCodeHash()).isEqualTo(hash(1));
		assertThat(found.getExpiresAt()).isEqualTo(ExtensionLinkCodeFixture.EXPIRES_AT);
		assertThat(found.getUsedAt()).isNull();
		assertThat(found.getCreatedAt()).isNotNull();
	}

	@Test
	@DisplayName("같은 해시를 두 번 저장하면 DB 유니크 위반이다")
	void uniqueCodeHash() {
		extensionLinkCodeRepository.saveAndFlush(ExtensionLinkCodeFixture.linkCode(userId, hash(1)));

		assertThatThrownBy(
			() -> extensionLinkCodeRepository.saveAndFlush(ExtensionLinkCodeFixture.linkCode(userId, hash(1))))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	@DisplayName("사용 처리는 만료 1마이크로초 전까지 한 번만 되고, 처음 사용 시각이 유지된다")
	void useIfAvailable() {
		Long id = extensionLinkCodeRepository.save(ExtensionLinkCodeFixture.linkCode(userId, hash(1))).getId();
		LocalDateTime lastMoment = ExtensionLinkCodeFixture.EXPIRES_AT.minusNanos(1_000);

		assertThat(extensionLinkCodeRepository.useIfAvailable(id, ExtensionLinkCodeFixture.EXPIRES_AT)).isZero();
		assertThat(extensionLinkCodeRepository.useIfAvailable(id, lastMoment.minusSeconds(1))).isEqualTo(1);
		assertThat(extensionLinkCodeRepository.useIfAvailable(id, lastMoment)).isZero();

		assertThat(extensionLinkCodeRepository.findById(id).orElseThrow().getUsedAt())
			.isEqualTo(lastMoment.minusSeconds(1));
	}

	@Test
	@DisplayName("안 쓴 코드 삭제는 그 회원의 안 쓴 코드만 지우고, 이미 쓴 코드와 다른 회원의 코드는 남긴다")
	void deleteUnusedByUserId() {
		Long otherUserId = userRepository.save(UserFixture.user("other@gmail.com")).getId();
		Long usedId = extensionLinkCodeRepository.save(ExtensionLinkCodeFixture.linkCode(userId, hash(3))).getId();
		extensionLinkCodeRepository.useIfAvailable(usedId, ExtensionLinkCodeFixture.EXPIRES_AT.minusSeconds(30));
		extensionLinkCodeRepository.save(ExtensionLinkCodeFixture.linkCode(userId, hash(1)));
		extensionLinkCodeRepository.save(ExtensionLinkCodeFixture.linkCode(userId, hash(2)));
		extensionLinkCodeRepository.save(ExtensionLinkCodeFixture.linkCode(otherUserId, hash(4)));

		int deleted = extensionLinkCodeRepository.deleteUnusedByUserId(userId);

		assertThat(deleted).isEqualTo(2);
		assertThat(extensionLinkCodeRepository.findAll()).extracting(ExtensionLinkCode::getCodeHash)
			.containsExactlyInAnyOrder(hash(3), hash(4));
	}

}
