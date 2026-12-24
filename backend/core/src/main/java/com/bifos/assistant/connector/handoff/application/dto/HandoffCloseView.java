package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 넘기기 닫기의 응답이다.
 *
 * @param result 닫은 결과
 */
public record HandoffCloseView(HandoffCloseResult result) {

    public static HandoffCloseView of(HandoffCloseResult result) {
        return new HandoffCloseView(result);
    }
}
