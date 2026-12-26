package com.sniptext.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.sniptext.domain.auth.controller.dto.AuthExtensionLinkCodeResponse;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionLinkCodeIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLoginCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLogoutCommand;
import com.sniptext.domain.auth.service.dto.command.AuthReissueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthSignUpCommand;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionLinkCodeResult;
import com.sniptext.domain.auth.service.dto.result.AuthLoginResult;
import com.sniptext.domain.auth.service.dto.result.AuthReissueResult;
import com.sniptext.domain.auth.service.dto.result.AuthSignUpResult;

class AuthDtoToStringTest {

	@Test
	@DisplayName("입력 객체의 toString에 인가 코드와 코드 검증값이 나오지 않는다")
	void loginCommand() {
		String text = new AuthLoginCommand("secret-code", "secret-verifier", "https://sniptext.io/cb").toString();

		assertThat(text).doesNotContain("secret-code", "secret-verifier");
	}

	@Test
	@DisplayName("가입 입력·결과 객체의 toString에 토큰이 나오지 않는다")
	void signUp() {
		assertThat(new AuthSignUpCommand("secret-signup").toString()).doesNotContain("secret-signup");
		assertThat(new AuthSignUpResult("secret-access", "secret-refresh", 1L, "스닙이").toString())
			.doesNotContain("secret-access", "secret-refresh");
	}

	@Test
	@DisplayName("재발급 입력·결과 객체의 toString에 토큰이 나오지 않는다")
	void reissue() {
		assertThat(new AuthReissueCommand("secret-refresh").toString()).doesNotContain("secret-refresh");
		assertThat(new AuthReissueResult("secret-access", "secret-refresh").toString())
			.doesNotContain("secret-access", "secret-refresh");
	}

	@Test
	@DisplayName("로그아웃 입력 객체의 toString에 토큰이 나오지 않는다")
	void logout() {
		assertThat(new AuthLogoutCommand("secret-refresh").toString()).doesNotContain("secret-refresh");
	}

	@Test
	@DisplayName("확장 연결 코드 입력·결과·응답 객체의 toString에 토큰과 코드가 나오지 않는다")
	void extensionLinkCode() {
		AuthExtensionLinkCodeResult result = new AuthExtensionLinkCodeResult("secret-link-code",
			LocalDateTime.of(2026, 12, 26, 14, 1));

		assertThat(new AuthExtensionLinkCodeIssueCommand(1L, "secret-refresh").toString()).doesNotContain("secret-refresh");
		assertThat(result.toString()).doesNotContain("secret-link-code");
		assertThat(AuthExtensionLinkCodeResponse.from(result).toString()).doesNotContain("secret-link-code");
	}

	@Test
	@DisplayName("결과 객체의 toString에 토큰과 이메일이 나오지 않는다")
	void loginResult() {
		assertThat(AuthLoginResult.loggedIn("secret-access", "secret-refresh", 1L, "스닙이").toString())
			.doesNotContain("secret-access", "secret-refresh");
		assertThat(AuthLoginResult.signUpRequired("secret-signup", "user@gmail.com", "홍길동", null).toString())
			.doesNotContain("secret-signup", "user@gmail.com");
	}

}
