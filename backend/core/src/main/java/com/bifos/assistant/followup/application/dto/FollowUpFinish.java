package com.bifos.assistant.followup.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 에이전트가 할 일 하나를 끝내려 한 결과다(서비스 개념 스펙 REQ12).
 *
 * @param matches {@code DONE} 이나 {@code CLOSED} 면 닫은 줄 하나, {@code REQUESTED} 면 답과 함께 닫을 줄 하나, {@code ID_REQUIRED} 면 고를 챙기는 줄과 제안, 그 밖에는 비어 있다
 * @param payment {@code CLOSED} 일 때 그 구매와 남은 다른 구매의 사실. 읽지 못했으면 null
 */
public record FollowUpFinish(Status status, List<FollowUpSnapshot> matches, @Nullable ClosedPayment payment) {

    public FollowUpFinish(Status status, List<FollowUpSnapshot> matches) {
        this(status, matches, null);
    }


    /** 사용자가 직접 끝낸 말인지, 시작한 일만 마칠 수 있는 답인지 구분한다. */
    public enum Source {
        USER_STATEMENT,
        STARTED_WORK_ONLY,
        DIRECT
    }

    public enum Status {
        /** 하나를 찾아 끝냈다. */
        DONE,
        /** 답이 저장될 때 끝내기로 했다. */
        REQUESTED,
        /** 결제 할 일을 하지 않기로 닫았다. 결제됐는지는 모른다. */
        CLOSED,
        /** 번호가 아니라 바꾸지 않았다. */
        ID_REQUIRED,
        /** 그 번호는 받아들이지 않은 제안이다. 바꾸지 않았다. */
        NOT_ACCEPTED,
        /** 고친 할 일이 열려 있지만 이 실행이 시작 글로 이어졌는지 확인하지 못했다. */
        CONFIRMATION_REQUIRED,
        /** 챙기는 할 일 가운데 그 번호가 없다. */
        NOT_FOUND
    }
}
