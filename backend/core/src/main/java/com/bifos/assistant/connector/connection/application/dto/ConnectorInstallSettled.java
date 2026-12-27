package com.bifos.assistant.connector.connection.application.dto;

/**
 * 플러그인을 에이전트에 붙이는 시도 하나의 결과를 저장했다. 결과 트랜잭션을 커밋한 뒤에 낸다. 성공인지는 담지 않는다. 받는 쪽이 바인딩을 다시 읽는다.
 *
 * @param ownerId 연결 주인
 */
public record ConnectorInstallSettled(Long ownerId) {
}
