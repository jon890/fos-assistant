package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 끝내기 도구가 모델과 실행 기록에 남기는 상태다. */
public enum FollowUpReplyStatus {
    DONE,
    /** 결제 할 일을 닫았다. 결제됐는지는 모른다. */
    CLOSED,
    /** 제목이나 기한을 고쳤다. */
    REVISED,
    /** 열린 제안을 대화에서 시작한 것으로 내렸다. */
    STARTED,
    /** 확인 카드를 띄웠다. */
    CONFIRM,
    /** 누르지 않은 확인 카드가 이미 있다. */
    CONFIRM_EXISTS,
    ALREADY_CLOSED,
    NOT_DIRECTED,
    /** 번호가 아니라 고를 할 일 목록을 돌려주었다. */
    ID_REQUIRED,
    NOT_ACCEPTED,
    NOT_FOUND,
    TOO_MANY,
    UNAVAILABLE;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
