package com.bifos.assistant.browser.application.dto;

/**
 * 승인한 화면 묶음 조작의 한 단계다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」, docs/features/browser/profile-browser-sync/design.md
 * 의 「두 번째 PR 문단 나눔과 고르기」).
 *
 * @param ref 읽기 결과의 요소 번호
 * @param action 할 동작
 * @param text 넣을 글. 글자 넣기가 아니면 빈 글이다. {@code \n} 은 칸 종류마다 다르게 넣는다
 * @param option 고를 선택지의 이름. 고르기가 아니면 빈 글이다
 */
public record PageStep(String ref, Action action, String text, String option) {

    /** 단계의 동작이다. */
    public enum Action {
        CLICK,
        TYPE,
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
