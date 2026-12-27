package com.bifos.assistant.memory.application.port;

import java.time.Instant;

/**
 * 대화의 기억 지우기에서 되돌리기 시간이 끝났는지 묻는 port 다. 지운 기록 뒤에 사용자가 같은 대화에 메시지를 보냈으면 되돌리기가 사라진다
 * (설계 DECISION6). 메시지는 {@code chat} 이 갖고 {@code chat} 은 {@code memory} 보다 위층이라 {@code chat} 이 구현한다.
 *
 * <p>구매 단추를 막은 화면을 사용자가 넘기라고 했다는 까닭으로 넘겨도 되는지도 이 값으로 정한다. 조건을 바꾸면 그 확인도 함께 바뀐다.
 */
public interface LaterUserMessages {

    /** 그 대화에 그 사용자가 보낸 {@code USER} 메시지가 {@code at} 보다 뒤에 있는가. */
    boolean sentAfter(Long userId, Long conversationId, Instant at);
}
