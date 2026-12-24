package com.bifos.assistant.connector.connection.application.dto;

/**
 * 연결 번호를 아는 쪽이 그 연결의 도구를 성공해 썼다고 알리는 사건이다. 브리핑의 줄 도구와 원고 저장이 낸다.
 *
 * @param connectionId 연결 번호
 */
public record ConnectionUsed(Long connectionId) {
}
