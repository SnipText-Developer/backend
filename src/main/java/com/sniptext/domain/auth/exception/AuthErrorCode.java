package com.sniptext.domain.auth.exception;

import org.springframework.http.HttpStatus;

import com.sniptext.global.response.ResultCode;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ResultCode {

	/** provider 값 오류 (S1은 GOOGLE만). 요청 객체의 검증 어노테이션이 코드로 쓴다 */
	UNSUPPORTED_PROVIDER(HttpStatus.BAD_REQUEST, "AUTH400_1", "지원하지 않는 로그인 방식이에요."),
	/** 필수 약관 미동의. 요청 객체의 검증 어노테이션이 코드로 쓴다 */
	TERMS_NOT_AGREED(HttpStatus.BAD_REQUEST, "AUTH400_3", "약관에 동의해주세요."),
	/** 인가 코드가 잘못됨·만료·이미 사용됨, 허용 목록에 없는 redirectUri, ID 토큰 검증 실패, 이메일 미인증 계정 */
	GOOGLE_LOGIN_REJECTED(HttpStatus.UNAUTHORIZED, "AUTH401_3", "구글 로그인 정보를 확인할 수 없어요. 다시 시도해주세요."),
	/** 가입용 토큰 만료(30분) 또는 위조 */
	SIGNUP_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "AUTH401_4", "가입 시간이 지났어요. 다시 로그인해주세요."),
	/** 재발급 토큰 없음·만료·폐기, 이미 쓴 토큰 재사용 감지(계보 전체 폐기), 웹·확장을 바꿔 보낸 토큰, 확장 연결 코드 발급 때 웹의 유효한 재발급 토큰이 아님 */
	REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "AUTH401_5", "다시 로그인해주세요."),
	/** 확장 연결 코드가 없음·만료(1분)·이미 사용됨 */
	EXTENSION_LINK_CODE_INVALID(HttpStatus.UNAUTHORIZED, "AUTH401_6", "연결 시간이 지났어요. 다시 로그인해주세요."),
	/** 같은 구글 계정으로 가입 완료 요청이 두 번 들어옴, 또는 같은 이메일로 가입된 회원이 이미 있음 */
	ALREADY_SIGNED_UP(HttpStatus.CONFLICT, "AUTH409_1", "이미 가입된 계정이에요."),
	/** 구글 장애·연결 실패·시간 초과 */
	GOOGLE_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "AUTH502_1", "일시적인 오류로 로그인하지 못했어요. 다시 시도해주세요.");

	private final HttpStatus httpStatus;
	private final String code;
	private final String message;

}
