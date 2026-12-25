package com.bifos.assistant.connector.handoff.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 화면 넘기기를 적은 뒤 profile 의 hook 에 돌려주는 답이다. 해당하지 않는 칸은 넣지 않아, 알릴 것이 없으면 빈 객체다.
 *
 * @param relogged 저장한 로그인으로 다시 로그인했으면 참
 * @param loginCard 대화에 로그인 카드가 떴으면 참
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HandoffRecordView(Boolean relogged, @JsonProperty("login_card") Boolean loginCard) {

    public static HandoffRecordView nothing() {
        return new HandoffRecordView(null, null);
    }


    public static HandoffRecordView reloggedIn() {
        return new HandoffRecordView(true, null);
    }


    public static HandoffRecordView cardShown() {
        return new HandoffRecordView(null, true);
    }
}
