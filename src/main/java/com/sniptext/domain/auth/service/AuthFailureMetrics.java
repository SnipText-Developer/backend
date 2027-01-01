package com.sniptext.domain.auth.service;

import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.sniptext.domain.auth.entity.ClientType;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * 인증 실패 횟수를 이유별로 센다 (Grafana에서는 auth_failure_total). 재발급 실패는 응답이 모두 AUTH401_5라 지표로만 원인을 구분할 수 있다.
 * 태그에는 정해진 값만 쓴다. 회원 ID·이메일·토큰을 넣으면 개인정보가 나가고, 값마다 시계열이 늘어 무료 한도를 넘는다.
 */
@Component
class AuthFailureMetrics {

	static final String NAME = "auth.failure";

	private final MeterRegistry meterRegistry;

	/** 아직 안 난 실패도 0으로 보내지게 미리 등록한다. 첫 실패 때 등록하면 1부터 시작해 늘어난 것으로 보이지 않는다. */
	AuthFailureMetrics(MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
		for (Failure failure : Failure.values()) {
			failure.clientTypes.forEach(clientType -> counter(failure, clientType));
		}
	}

	void record(Failure failure, ClientType clientType) {
		counter(failure, clientType).increment();
	}

	// 이름과 태그가 같으면 이미 등록된 카운터를 돌려준다
	private Counter counter(Failure failure, ClientType clientType) {
		return Counter.builder(NAME)
			.description("이유별 인증 실패 횟수")
			.tag("action", failure.action)
			.tag("client", clientType.name().toLowerCase(Locale.ROOT))
			.tag("reason", failure.reason)
			.register(meterRegistry);
	}

	/** 세는 실패의 종류. 이름을 바꾸면 Grafana 그래프가 끊기므로 태그 값은 상수 이름과 따로 적는다. */
	enum Failure {

		/** 잘못된·만료된 인가 코드, 허용하지 않은 redirectUri, ID 토큰 검증 실패 */
		LOGIN_GOOGLE_REJECTED("login", "google_rejected", ClientType.WEB),
		/** 구글 장애·시간 초과, 우리 구글 설정 오류 (구체적인 이유는 로그에 남는다) */
		LOGIN_GOOGLE_UNAVAILABLE("login", "google_unavailable", ClientType.WEB),
		LOGIN_USER_NOT_FOUND("login", "user_not_found", ClientType.WEB),

		SIGNUP_TOKEN_INVALID("signup", "token_invalid", ClientType.WEB),
		SIGNUP_ALREADY_SIGNED_UP("signup", "already_signed_up", ClientType.WEB),

		/** 쿠키 없이 온 요청. 로그인하지 않은 방문자일 수 있다. 확장은 빈 값이면 요청 검증(400)에서 끝난다 */
		REISSUE_TOKEN_MISSING("reissue", "token_missing", ClientType.WEB),
		/** 모르는 토큰, 만료된 토큰, 웹·확장을 바꿔 보낸 토큰. 만료된 토큰은 04:00 배치가 지워 모르는 토큰과 구분되지 않는다 */
		REISSUE_TOKEN_INVALID("reissue", "token_invalid", ClientType.WEB, ClientType.EXTENSION),
		/** 로그인이 살아 있는데 이미 교체된 토큰이 옴. 탈취나 동시 재발급이고, 이때 그 로그인이 끊긴다 */
		REISSUE_TOKEN_REUSED("reissue", "token_reused", ClientType.WEB, ClientType.EXTENSION),
		/** 로그아웃 등으로 이미 끝난 로그인의 토큰이 옴. 새로 끊기는 로그인은 없다 */
		REISSUE_TOKEN_REVOKED("reissue", "token_revoked", ClientType.WEB, ClientType.EXTENSION),
		REISSUE_USER_NOT_FOUND("reissue", "user_not_found", ClientType.WEB, ClientType.EXTENSION),

		/** 웹의 재발급 토큰이 없거나 유효하지 않음 */
		LINK_CODE_TOKEN_INVALID("extension_link_code", "token_invalid", ClientType.WEB),
		LINK_CODE_USER_NOT_FOUND("extension_link_code", "user_not_found", ClientType.WEB),

		/** 연결 코드가 없음·만료(1분)·이미 사용됨 */
		EXTENSION_TOKEN_CODE_INVALID("extension_token", "code_invalid", ClientType.EXTENSION),
		EXTENSION_TOKEN_USER_NOT_FOUND("extension_token", "user_not_found", ClientType.EXTENSION);

		private final String action;
		private final String reason;
		private final Set<ClientType> clientTypes;

		Failure(String action, String reason, ClientType... clientTypes) {
			this.action = action;
			this.reason = reason;
			this.clientTypes = Set.of(clientTypes);
		}

	}

}
