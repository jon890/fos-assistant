package com.bifos.assistant.followup.presentation;

import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 할 일 경로의 요청과 응답 모양이다. 계약은 {@code docs/features/proactive/attention/flow.md} 의 「API(할 일)」 가 갖는다.
 *
 * <p>시각과 UUID 는 글로 받아 컨트롤러가 읽는다. 본문의 Jackson 변환 오류는 400 이 아니라 500 으로 끝나기 때문이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FollowUpDtos {

    /**
     * @param dueAt 시간대가 붙은 ISO-8601 시각. 없으면 기한이 없다
     * @param waiting null 이면 거짓이다
     * @param conversationId 연결할 대화의 공개 식별자. 없으면 연결하지 않는다
     */
    public record CreateFollowUpRequest(String title, String dueAt, Boolean waiting, String conversationId) {

        /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "CreateFollowUpRequest[dueAt=" + dueAt + ", waiting=" + waiting + ", conversationId="
                + conversationId + "]";
        }
    }

    /**
     * @param conversationId 연결한 대화의 공개 식별자. 연결하지 않았거나 대화를 지웠으면 null
     * @param proposed 에이전트가 제안했는가
     */
    public record FollowUpView(
        UUID id,
        String title,
        String status,
        Instant dueAt,
        boolean waiting,
        UUID conversationId,
        boolean proposed,
        Instant createdAt,
        Instant acceptedAt,
        Instant closedAt) {

        public static FollowUpView from(FollowUpSnapshot snapshot) {
            return new FollowUpView(
                snapshot.publicId(),
                snapshot.title(),
                snapshot.status().name(),
                snapshot.dueAt(),
                snapshot.waiting(),
                snapshot.conversationPublicId(),
                snapshot.proposed(),
                snapshot.createdAt(),
                snapshot.acceptedAt(),
                snapshot.closedAt());
        }


        /** 제목을 빼고 번호와 상태만 낸다. 제목을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "FollowUpView[id=" + id + ", status=" + status + "]";
        }
    }

    /**
     * 기본 대화가 보일 할 일 한 줄이다.
     *
     * @param answerExecutionId 이 줄을 낸 기본 대화의 답의 실행 번호. 없으면 옆 패널 「할 일」 절에만 보인다
     */
    public record RoomFollowUpView(FollowUpView followUp, Long answerExecutionId) {
    }

    /**
     * 할 일 끝내기 확인 카드 한 장이다. 계약은 {@code contracts/control-plane/common.yaml} 의 {@code FollowUpConfirmView} 다.
     *
     * @param state {@code ASK}, {@code KEPT}, {@code DONE}, {@code DROPPED}, {@code MISSING}
     * @param title {@code MISSING} 이면 null
     */
    public record FollowUpConfirmView(UUID followUpId, long answerExecutionId, String state, String title, Instant dueAt) {

        public static FollowUpConfirmView from(ConfirmCard card) {
            return new FollowUpConfirmView(card.followUpId(), card.answerExecutionId(), card.state().name(), card.title(), card.dueAt());
        }


        /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "FollowUpConfirmView[followUpId=" + followUpId + ", answerExecutionId=" + answerExecutionId + ", state=" + state + "]";
        }
    }
}
