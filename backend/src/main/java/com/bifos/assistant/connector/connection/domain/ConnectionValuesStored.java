package com.bifos.assistant.connector.connection.domain;

import java.time.Instant;

/**
 * 연결 값을 확인을 통과해 저장했다. 붙여 넣기 등록과 단추 연결의 돌아오기가 낸다. 「연결 다시 확인」 은 내지 않는다. 대화의 연결 카드가 카드가 뜬 뒤 실제로
 * 저장했는지 판정할 때 쓴다({@code docs/features/browser/in-chat-login/design.md} 의 「PR5 연결 칸을 대화에서 받기」).
 */
public record ConnectionValuesStored(Long userId, String connectorId, Instant at) {
}
