package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 칸이 없는 플러그인의 연결 카드에서 "연결하기" 를 누른 결과다.
 *
 * @param result {@code CONNECTED} 면 확인이 통과해 연결을 저장했다. {@code LOGIN} 이면 확인 도구가 로그인 화면에서 멈춰 카드를 로그인 카드로 바꿨다
 */
public record ConnectionStartView(String result) {

    public static final String CONNECTED = "CONNECTED";
    public static final String LOGIN = "LOGIN";
}
