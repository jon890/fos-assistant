package com.bifos.assistant.browser.application.dto;

/**
 * 승인한 화면 묶음 조작의 한 단계다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」).
 *
 * @param ref 읽기 결과의 요소 번호
 * @param type 참이면 글자 넣기, 거짓이면 누르기
 * @param text 넣을 글. 누르기면 빈 글이다
 */
public record PageStep(String ref, boolean type, String text) {

    public static PageStep click(String ref) {
        return new PageStep(ref, false, "");
    }


    public static PageStep type(String ref, String text) {
        return new PageStep(ref, true, text);
    }
}
