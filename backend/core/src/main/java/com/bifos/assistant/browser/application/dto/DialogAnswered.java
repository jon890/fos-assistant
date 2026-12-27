package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;

/**
 * 창에 답한 결과다. 글은 사이트가 쓴 것이라 화면 글처럼 믿지 않는 자료이고 로그에 남기지 않는다.
 *
 * @param answered 답을 보낸 창의 종류와 글. 보내지 않았으면 null 이다
 * @param accept 고른 답. 확인이면 참이다
 * @param dialogs 답하기 전에 화면을 다시 읽으며 만난 창. 답하지 않은 까닭을 알릴 때 쓴다
 */
public record DialogAnswered(DialogAnswerStatus status, PageDialog answered, boolean accept, PageDialogs dialogs) {

    public static DialogAnswered refused(DialogAnswerStatus status, boolean accept) {
        return new DialogAnswered(status, null, accept, PageDialogs.NONE);
    }


    public DialogAnswered with(PageDialogs met) {
        return new DialogAnswered(status, answered, accept, met);
    }
}
