package com.sniptext.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;

import com.jayway.jsonpath.JsonPath;
import com.sniptext.domain.auth.entity.ExtensionLinkCode;
import com.sniptext.domain.auth.repository.ExtensionLinkCodeRepository;
import com.sniptext.domain.user.repository.UserRepository;
import com.sniptext.fixture.RefreshTokenFixture;
import com.sniptext.fixture.UserFixture;
import com.sniptext.support.IntegrationTestSupport;
import com.sniptext.support.MutableClock;
import com.sniptext.support.MutableClockConfiguration;

/**
 * S2 명세 23번. 실제로 커밋되는지 보려고 클래스에 @Transactional을 붙이지 않는다.
 * 대신 회원을 직접 지운다 (연결 코드는 외래키 CASCADE로 함께 지워진다).
 */
@Import(MutableClockConfiguration.class)
class AuthExtensionLinkCodeControllerTest extends IntegrationTestSupport {

	private static final String PATH = "/api/v1/auth/extension/link-codes";
	private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 26, 14, 0);

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private ExtensionLinkCodeRepository extensionLinkCodeRepository;

	@Autowired
	private MutableClock clock;

	private Long userId;

	@BeforeEach
	void setUp() {
		clock.setTo(FIXED);
		userId = userRepository.save(UserFixture.user("link@gmail.com")).getId();
	}

	@AfterEach
	void tearDown() {
		userRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("로그인한 회원이 부르면 201 AUTH201_2로 코드와 1분 뒤 만료 시각(+09:00)을 주고 캐시하지 않는다")
	void issue() throws Exception {
		String body = mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(userId)))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.isSuccess").value(true))
			.andExpect(jsonPath("$.code").value("AUTH201_2"))
			.andExpect(jsonPath("$.message").value("확장 연결 코드가 발급되었습니다."))
			.andExpect(jsonPath("$.result.length()").value(2))
			.andExpect(jsonPath("$.result.linkCode").value(startsWith("lc_")))
			.andExpect(jsonPath("$.result.expiresAt").value("2026-12-26T14:01:00+09:00"))
			.andReturn().getResponse().getContentAsString();

		String linkCode = JsonPath.read(body, "$.result.linkCode");
		assertThat(extensionLinkCodeRepository.findAll()).singleElement().satisfies(saved -> {
			assertThat(saved.getUserId()).isEqualTo(userId);
			assertThat(saved.getCodeHash()).isEqualTo(RefreshTokenFixture.hashOf(linkCode));
		});
	}

	@Test
	@DisplayName("접근 토큰이 없으면 COMMON401_1이고 코드를 만들지 않는다 (다른 인증 API와 달리 로그인이 필요하다)")
	void withoutToken() throws Exception {
		mockMvc.perform(post(PATH))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("COMMON401_1"))
			.andExpect(jsonPath("$.result").value(nullValue()));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	@Test
	@DisplayName("위조된 접근 토큰이면 COMMON401_2이고 코드를 만들지 않는다")
	void invalidToken() throws Exception {
		mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer invalid.access.token"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("COMMON401_2"));

		assertThat(extensionLinkCodeRepository.count()).isZero();
	}

	@Test
	@DisplayName("쿼리로 다른 회원 번호를 보내도 로그인한 회원의 코드가 발급된다")
	void ignoresUserIdParameter() throws Exception {
		Long otherId = userRepository.save(UserFixture.user("other@gmail.com")).getId();

		mockMvc.perform(post(PATH).param("userId", otherId.toString())
				.header(HttpHeaders.AUTHORIZATION, bearer(userId)))
			.andExpect(status().isCreated());

		assertThat(extensionLinkCodeRepository.findAll()).extracting(ExtensionLinkCode::getUserId)
			.containsExactly(userId);
	}

	@Test
	@DisplayName("탈퇴한 회원의 접근 토큰이면 USER404_1이다")
	void deletedUser() throws Exception {
		Long deletedId = userRepository.save(UserFixture.deletedUser("gone@gmail.com", FIXED.minusDays(1))).getId();

		mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearer(deletedId)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("USER404_1"));
	}

}
