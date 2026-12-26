package com.bifos.assistant.connector.handoff.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 화면 넘기기를 적은 뒤 profile 의 hook 에 돌려주는 답이다. 해당하지 않는 칸은 넣지 않아, 알릴 것이 없으면 빈 객체다.
 *
 * @param loginNeeded 비서가 저장한 로그인으로 로그인한 뒤 같은 도구를 다시 부르면 참
 * @param loginCard 대화에 로그인 카드가 떴으면 참
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HandoffRecordView(@JsonProperty("login_needed") Boolean loginNeeded, @JsonProperty("login_card") Boolean loginCard) {

    public static HandoffRecordView nothing() {
        return new HandoffRecordView(null, null);
    }


    public static HandoffRecordView loginRequired() {
        return new HandoffRecordView(true, null);
    }


    public static HandoffRecordView cardShown() {
        return new HandoffRecordView(null, true);
    }
}
