package com.bifos.assistant.followup.application.dto;

import java.util.List;

/**
 * 에이전트가 끝내 달라고 한 할 일을 요청자의 줄에서 찾은 결과다. 끝내기와 확인 카드가 함께 쓴다
 * ({@code docs/features/proactive/follow-up-confirm-card/design.md} 의 「도구 결과」).
 *
 * @param matches {@code ONE} 이면 챙기는 줄 하나, {@code ID_REQUIRED} 면 챙기는 줄과 제안 모두, {@code NOT_ACCEPTED} 면 그 제안,
 * {@code NOT_FOUND} 면 비어 있다
 */
public record FollowUpMatch(Status status, List<FollowUpSnapshot> matches) {

    public enum Status {
        /** 그 번호의 챙기는 할 일이 있다. */
        ONE,
        /** 번호가 아니라 고르지 않았다. */
        ID_REQUIRED,
        /** 그 번호는 받아들이지 않은 제안이다. */
        NOT_ACCEPTED,
        /** 그 번호의 할 일이 없거나, 번호가 아니고 챙기는 할 일도 없다. */
        NOT_FOUND
    }
}
