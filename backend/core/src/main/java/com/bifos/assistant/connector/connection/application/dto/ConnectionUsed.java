package com.bifos.assistant.connector.connection.application.dto;

import java.time.Instant;

/**
 * 연결 번호를 아는 쪽이 그 연결의 도구를 성공해 썼다고 알리는 사건이다. 브리핑의 줄 도구와 원고 저장이 낸다.
 *
 * @param connectionId 연결 번호
 * @param revision 부르기 전에 읽은 연결의 {@code updatedAt}. 그 뒤에 계정을 바꾼 연결에는 적지 않는다
 */
public record ConnectionUsed(Long connectionId, Instant revision) {
}
