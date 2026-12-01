package com.bifos.assistant.browser.application.dto;

/**
 * 승인한 화면 묶음 조작의 한 단계다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」,
 * docs/features/profile-browser-sync/design.md 의 「두 번째 PR 문단 나눔과 고르기」).
 *
 * @param ref 읽기 결과의 요소 번호
 * @param action 할 일
 * @param text 넣을 글. 글자 넣기가 아니면 빈 글이다
 * @param option 고를 선택지의 이름. 고르기가 아니면 빈 글이다
 */
public record PageStep(String ref, Action action, String text, String option) {

    /** 단계에서 하는 일이다. */
    public enum Action {
        /** 누르기 */
        CLICK,
        /** 내용을 모두 고른 뒤 글자 넣기 */
        TYPE,
        /** 고르기 칸에서 이름이 같은 선택지 하나 고르기 */
        SELECT
    }


    public static PageStep click(String ref) {
        return new PageStep(ref, Action.CLICK, "", "");
    }


    public static PageStep type(String ref, String text) {
        return new PageStep(ref, Action.TYPE, text, "");
    }


    public static PageStep select(String ref, String option) {
        return new PageStep(ref, Action.SELECT, "", option);
    }


    /** 글자 넣기인가. */
    public boolean typing() {
        return action == Action.TYPE;
    }
}
