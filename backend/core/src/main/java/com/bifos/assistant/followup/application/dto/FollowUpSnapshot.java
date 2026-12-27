package com.bifos.assistant.followup.application.dto;

import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * 서비스가 돌려주는 할 일 한 줄이다.
 *
 * @param conversationId 연결한 대화의 번호. 연결하지 않았으면 null
 * @param conversationPublicId 연결한 대화의 공개 식별자. 대화가 없거나 지워졌으면 null 이다. 눌러도 갈 곳이 없기 때문이다
 * @param proposed 에이전트가 제안한 줄인가
 * @param proposedByExecutionId 제안했거나 사용자가 시켜 바로 만든 실행의 번호. 사람이 화면에서 더했으면 null
 * @param paymentResumable 결제 할 일이고 그 결제를 "지금 하기" 로 이어 갈 수 있는가(docs/features/connectors/payment-handoff/design.md)
 * @param paymentWorkEnded 할 일로 내린 결제를 맡은 일이 끝나 "지금 하기" 로 이어 갈 수 없는가
 * @param paymentWorkWaiting 할 일로 내린 결제가 다른 확인이나 플러그인 준비, 다른 결제 화면을 기다려 "지금 하기" 로 바로 시작할 수 없는가
 * @param startText 챙기는 할 일이나 제안에 저장한 시작 글. 없거나 풀지 못하면 null 이다(docs/features/connectors/card-statement/design.md)
 * @param proposal 비서가 스스로 낸 제안의 카드 글. 시작 글이 없으면 null 이다(docs/features/proactive/attention/spec.md)
 */
public record FollowUpSnapshot(
    UUID publicId,
    Long conversationId,
    UUID conversationPublicId,
    String title,
    Instant dueAt,
    boolean waiting,
    FollowUpStatus status,
    boolean proposed,
    Long proposedByExecutionId,
    Instant createdAt,
    Instant updatedAt,
    Instant acceptedAt,
    Instant closedAt,
    boolean paymentResumable,
    boolean paymentWorkEnded,
    boolean paymentWorkWaiting,
    String startText,
    StartDetail.Proposal proposal) {

    /** 제목을 빼고 번호와 상태만 낸다. 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "FollowUpSnapshot[publicId=" + publicId + ", status=" + status + "]";
    }
}
