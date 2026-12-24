package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 넘기기 닫기의 응답이다.
 *
 * @param result 닫은 결과
 * @param siteName {@link HandoffCloseResult#CONTINUE} 일 때 이어 가는 글 앞에 붙일 등록 도메인이나 플러그인 이름. 그 밖에는 null 이다
 */
public record HandoffCloseView(HandoffCloseResult result, String siteName) {

    public static HandoffCloseView of(HandoffCloseResult result) {
        return new HandoffCloseView(result, null);
    }
}
