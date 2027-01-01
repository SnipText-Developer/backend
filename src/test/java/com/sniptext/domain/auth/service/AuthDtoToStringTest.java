package com.sniptext.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.sniptext.domain.auth.controller.dto.AuthExtensionLinkCodeResponse;
import com.sniptext.domain.auth.controller.dto.AuthExtensionLogoutRequest;
import com.sniptext.domain.auth.controller.dto.AuthExtensionReissueRequest;
import com.sniptext.domain.auth.controller.dto.AuthExtensionReissueResponse;
import com.sniptext.domain.auth.controller.dto.AuthExtensionTokenRequest;
import com.sniptext.domain.auth.controller.dto.AuthExtensionTokenResponse;
import com.sniptext.domain.auth.entity.ClientType;
import com.sniptext.domain.auth.entity.SocialProvider;
import com.sniptext.domain.auth.service.dto.command.AuthExtensionLinkCodeIssueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLoginCommand;
import com.sniptext.domain.auth.service.dto.command.AuthLogoutCommand;
import com.sniptext.domain.auth.service.dto.command.AuthReissueCommand;
import com.sniptext.domain.auth.service.dto.command.AuthSignUpCommand;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionLinkCodeResult;
import com.sniptext.domain.auth.service.dto.result.AuthExtensionTokenResult;
import com.sniptext.domain.auth.service.dto.result.AuthLoginResult;
import com.sniptext.domain.auth.service.dto.result.AuthReissueResult;
import com.sniptext.domain.auth.service.dto.result.AuthSignUpResult;
import com.sniptext.domain.user.service.dto.result.UserDetailResult;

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
	@DisplayName("재발급 요청·입력·결과·응답 객체의 toString에 토큰이 나오지 않는다")
	void reissue() {
		LocalDateTime expiresAt = LocalDateTime.of(2026, 12, 31, 18, 0);
		AuthReissueResult result = new AuthReissueResult("secret-access", expiresAt, "secret-refresh", expiresAt);

		assertThat(new AuthReissueCommand("secret-refresh", ClientType.WEB).toString()).doesNotContain("secret-refresh");
		assertThat(new AuthExtensionReissueRequest("secret-refresh").toString()).doesNotContain("secret-refresh");
		assertThat(result.toString()).doesNotContain("secret-access", "secret-refresh");
		assertThat(AuthExtensionReissueResponse.from(result).toString())
			.doesNotContain("secret-access", "secret-refresh");
	}

	@Test
	@DisplayName("로그아웃 요청·입력 객체의 toString에 토큰이 나오지 않는다")
	void logout() {
		assertThat(new AuthLogoutCommand("secret-refresh").toString()).doesNotContain("secret-refresh");
		assertThat(new AuthExtensionLogoutRequest("secret-refresh").toString()).doesNotContain("secret-refresh");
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
	@DisplayName("확장 토큰 요청·입력·결과·응답 객체의 toString에 코드와 토큰, 이메일이 나오지 않는다")
	void extensionToken() {
		AuthExtensionTokenRequest request = new AuthExtensionTokenRequest("secret-link-code");
		LocalDateTime expiresAt = LocalDateTime.of(2026, 12, 26, 14, 30);
		AuthExtensionTokenResult result = new AuthExtensionTokenResult("secret-access", expiresAt, "secret-refresh",
			expiresAt, new UserDetailResult(1L, "스닙이", "user@gmail.com", null, SocialProvider.GOOGLE));
		AuthExtensionTokenResponse response = AuthExtensionTokenResponse.from(result);

		assertThat(request.toString()).doesNotContain("secret-link-code");
		assertThat(request.toCommand().toString()).doesNotContain("secret-link-code");
		assertThat(result.toString()).doesNotContain("secret-access", "secret-refresh", "user@gmail.com");
		assertThat(response.toString()).doesNotContain("secret-access", "secret-refresh", "user@gmail.com");
		assertThat(response.user().toString()).doesNotContain("user@gmail.com");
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
