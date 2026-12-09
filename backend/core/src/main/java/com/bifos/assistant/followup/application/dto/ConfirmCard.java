package com.bifos.assistant.followup.application.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 할 일 끝내기 확인 카드 한 장이다. 상태는 저장하지 않고 읽는 때의 할 일 줄과 그대로 둠 사건으로 정한다.
 *
 * @param answerExecutionId 카드를 만든 답의 루트 실행 번호. 사건 열쇠에서 꺼내므로 실행 줄을 지워도 있다
 * @param title 읽는 때의 할 일 제목. {@code MISSING} 이면 null
 * @param dueAt 읽는 때의 할 일 기한. 없거나 {@code MISSING} 이면 null
 */
public record ConfirmCard(UUID followUpId, long answerExecutionId, ConfirmCardState state, String title, Instant dueAt) {

    /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ConfirmCard[followUpId=" + followUpId + ", answerExecutionId=" + answerExecutionId + ", state=" + state + "]";
    }
}
