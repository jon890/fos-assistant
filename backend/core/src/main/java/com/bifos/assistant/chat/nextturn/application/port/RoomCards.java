package com.bifos.assistant.chat.nextturn.application.port;

import java.time.Instant;

/**
 * 기본 대화에 서버가 이어 갈 카드가 열려 있는지 답하는 port 다. 사용자가 그 카드를 마치면 서버가 새 메시지 없이 같은 session 에서 하던 일을 잇는다(multi-task-card
 * 설계 REQ10, DECISION17). 그래서 어제 대화를 미리 넘기는 {@code RoomSummaryAhead} 가 그 방을 건너뛴다.
 *
 * <p>{@code chat} 은 카드를 저장하는 곳을 모른다. 카드를 갖는 기능마다 하나씩 구현하고, 하나라도 참이면 넘기지 않는다.
 */
public interface RoomCards {

    /**
     * 그 대화에 사용자의 답이나 서버의 이어 가기를 기다리는 카드가 있는가.
     *
     * @param since 지금 session 이 시작한 시각. 그 앞에 만든 카드는 이미 요약으로 넘긴 session 의 것이라 세지 않는다
     */
    boolean anyOpen(Long userId, Long conversationId, Instant since);
}
