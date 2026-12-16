package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import java.util.Map;
import java.util.Set;

/** 일 카드와 같은 기준으로 대화에 속한 하위 작업 줄의 상태를 읽는다. */
public interface DelegationSubtaskStates {

    Map<Long, State> read(Long userId, Long conversationId, Set<Long> subtaskIds);


    record State(DelegationLineStatus status, Long executionId) {
    }
}
