package com.sniptext.domain.auth.entity;

/** 재발급 토큰을 받은 곳. 웹 로그아웃은 둘 다, 확장 로그아웃은 그 확장만 폐기한다 (S1 명세 4번, S2 명세 26번). */
public enum ClientType {

	WEB,

	EXTENSION

}
