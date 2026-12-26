package com.bifos.assistant.quality.domain.type;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;

/**
 * 평가 문항 차례의 동작 종류다. 종류마다 누르는 화면 단추와 부르는 서비스는 {@code docs/features/admin/eval-screen-actions/design.md} 의 「차례 동작」 이 갖는다.
 */
public enum EvalActionType {
    /** 할 일 끝내기 확인 카드의 「다 했어요」 나 「아직이에요」 다. */
    @JsonProperty("follow-up-confirm")
    FOLLOW_UP_CONFIRM(false),
    /** 맡긴 일의 질문 카드에서 답을 고른다. 사람의 답을 받는 동작이다. */
    @JsonProperty("ask-answer")
    ASK_ANSWER(true),
    /** 단추가 아니라 준비 동작이다. 그 차례가 띄운 승인 카드를 실행하지 못한 승인으로 닫는다. */
    @JsonProperty("approval-unexecuted")
    APPROVAL_UNEXECUTED(false),
    /** 실행하지 못한 승인의 「닫기」 다. */
    @JsonProperty("approval-close")
    APPROVAL_CLOSE(false),
    /** 실행하지 못한 승인의 「다시 시도」 다. 화면 단추와 같은 서버 동작({@code ApprovalRetries})을 부른다. */
    @JsonProperty("approval-retry")
    APPROVAL_RETRY(false),
    /** 작업 폴더의 「내 파일로 가져오기」 다. */
    @JsonProperty("workspace-import")
    WORKSPACE_IMPORT(false),
    /** 기억 화면 정리 후보의 「보관」 이나 「합치기」 다. */
    @JsonProperty("task-knowledge-review")
    TASK_KNOWLEDGE_REVIEW(false),
    /** 브라우저 띠의 「직접 할게요」 다. 사람이 브라우저를 쥔다. */
    @JsonProperty("browser-takeover")
    BROWSER_TAKEOVER(false),
    /** 브라우저 띠의 「돌려주기」 다. 사람이 쥐어 멈춘 일에 답하는 동작이다. */
    @JsonProperty("browser-give-back")
    BROWSER_GIVE_BACK(true),
    /** 부탁 카드 띠의 「다 했어요」 다. 비서가 사람에게 맡긴 단계에 답하는 동작이다. */
    @JsonProperty("handoff-finish")
    HANDOFF_FINISH(true);


    private final boolean answersPerson;


    EvalActionType(boolean answersPerson) {
        this.answersPerson = answersPerson;
    }


    /** 사람의 답을 기다리며 멈춘 실행에 답하는 동작이다. 그 차례는 질문 카드와 넘기기 카드에서 멈춘 것도 끝남으로 본다. */
    public boolean answersPerson() {
        return answersPerson;
    }


    /** 묶음 파일에 적는 이름이다. */
    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
