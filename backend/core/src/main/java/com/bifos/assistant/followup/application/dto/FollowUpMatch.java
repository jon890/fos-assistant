package com.bifos.assistant.followup.application.dto;

import java.util.List;

/**
 * 에이전트가 끝내 달라고 한 할 일을 요청자의 줄에서 찾은 결과다. 끝내기와 확인 카드가 함께 쓴다
 * ({@code docs/features/proactive/follow-up-confirm-card/design.md} 의 「도구 결과」).
 *
 * @param matches {@code ONE} 이면 챙기는 줄 하나, {@code AMBIGUOUS} 면 챙기는 후보들, {@code NOT_ACCEPTED} 면 맞는 제안들,
 * {@code NOT_FOUND} 면 비어 있다
 */
public record FollowUpMatch(Status status, List<FollowUpSnapshot> matches) {

    public enum Status {
        /** 챙기는 할 일 하나가 맞는다. */
        ONE,
        /** 챙기는 할 일 여럿이 맞는다. */
        AMBIGUOUS,
        /** 챙기는 할 일은 맞는 것이 없고 받아들이지 않은 제안이 맞는다. */
        NOT_ACCEPTED,
        /** 챙기는 할 일도 제안도 맞는 것이 없다. */
        NOT_FOUND
    }
}
