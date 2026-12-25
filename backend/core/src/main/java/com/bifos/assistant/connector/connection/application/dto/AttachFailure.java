package com.bifos.assistant.connector.connection.application.dto;

/**
 * 연결을 저절로 붙이다 이어서 실패한 횟수와 마지막 까닭(오류 코드 이름)이다.
 *
 * @param anyAgent 어느 에이전트에든 붙어 있으면 끝난 실패인가. 독립 기능과 하나에만 붙는 플러그인이 참이고, 나머지는 기본 비서에 붙어야 끝난다
 */
public record AttachFailure(int count, String reason, boolean anyAgent) {
}
