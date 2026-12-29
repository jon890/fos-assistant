package com.bifos.assistant.followup.application.dto;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * 끝났거나 하지 않기로 닫은 할 일 한 줄이다. 완료한 일이 읽는다(docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」).
 *
 * @param conversationId 연결한 대화의 번호. 연결하지 않았으면 null
 * @param proposedByExecutionId 제안했거나 사용자가 시켜 바로 만든 실행의 번호. 사람이 화면에서 더했으면 null
 * @param status {@code DONE} 이나 {@code DROPPED}
 */
public record ClosedFollowUp(
    UUID publicId, Long conversationId, Long proposedByExecutionId, String title, Instant dueAt, FollowUpStatus status, Instant closedAt) {

    /** 제목을 빼고 번호와 상태만 낸다. 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ClosedFollowUp[publicId=" + publicId + ", status=" + status + "]";
    }
}
