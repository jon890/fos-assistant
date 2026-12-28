package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.lock.application.dto.BrowserBusyWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.util.ExternalData;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * 브라우저를 쓰지 못한 답에 싣는, 지금 브라우저를 쓰는 일이다(docs/features/browser/browser-lock/design.md 의 「쥔 일을 답에 담기(REQ12, REQ13)」). 요청자 자신의 일만 싣는다.
 *
 * @param kind 일의 종류. 이름을 찾지 못하면 없다
 * @param name 하위 작업 이름, 대화 제목, 카드의 사이트와 단계. 바깥 글이 섞일 수 있어 감싼 채다
 * @param state 그 일이 하는 중인지 사용자를 기다리는지
 * @param link 그 일의 대화로 가는 주소. 사용자를 기다리는 카드도 그 대화에 있다. 열 수 있는 대화가 없으면 없다
 * @param moreCards 이 카드 말고 함께 끝내야 할 카드의 수. 없으면 비운다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BrowserHolder(
    @Nullable Kind kind, @Nullable String name, State state, @Nullable String link, @JsonProperty("more_cards") @Nullable Integer moreCards) {

    /** 브라우저를 쓰는 일의 종류다. */
    public enum Kind {
        /** 비서가 사용자에게 화면을 넘긴 카드(로그인, 본인 인증, 결제 등) */
        @JsonProperty("card")
        CARD,
        /** 맡긴 일의 하위 작업 */
        @JsonProperty("subtask")
        SUBTASK,
        /** 대화의 답이나 예약 작업 */
        @JsonProperty("conversation")
        CONVERSATION,
        /** 사용자가 승인해 도는 실행 */
        @JsonProperty("approved_action")
        APPROVED_ACTION
    }

    /** 그 일의 지금 상태다. */
    public enum State {
        /** 비서나 승인한 실행이 하는 중이다. 끝나면 풀린다 */
        @JsonProperty("working")
        WORKING,
        /** 카드, 질문, 승인을 두고 사용자를 기다린다. 사용자가 끝내거나 그만두면 풀린다 */
        @JsonProperty("awaiting_user")
        AWAITING_USER
    }


    public static BrowserHolder of(BrowserBusyWork busy) {
        State state = busy.awaitingUser() ? State.AWAITING_USER : State.WORKING;
        BrowserWork work = busy.work();
        if (work == null) {
            return new BrowserHolder(null, null, state, null, null);
        }
        return new BrowserHolder(kindOf(busy), ExternalData.wrap(work.label()), state, work.conversationId() == null ? null : "/chat/" + work.conversationId(),
            busy.more() > 0 ? busy.more() : null);
    }


    private static Kind kindOf(BrowserBusyWork busy) {
        if (busy.key() == null) {
            return Kind.CARD;
        }
        if (BrowserTurnKeys.approval(busy.key())) {
            return Kind.APPROVED_ACTION;
        }
        return BrowserTurnKeys.subtaskId(busy.key()).isPresent() ? Kind.SUBTASK : Kind.CONVERSATION;
    }
}
