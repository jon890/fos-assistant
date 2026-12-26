package com.bifos.assistant.followup.application.dto;

import java.util.UUID;

/**
 * 사용자가 대화에서 부탁해 비서가 내린 제안 하나다. 그 답 아래 한 줄로 보인다.
 *
 * @param answerExecutionId 제안을 내린 답의 루트 실행 번호
 * @param title 읽는 때의 할 일 제목
 */
public record ChatStart(UUID followUpId, long answerExecutionId, String title) {

    /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ChatStart[followUpId=" + followUpId + ", answerExecutionId=" + answerExecutionId + "]";
    }
}
