package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;

/**
 * 화면 묶음 조작의 결과와 한 단계 수다. 화면 글, 요소 이름, 넣은 글은 담지 않는다.
 *
 * @param done 끝낸 단계 수
 * @param tabId 조작이 본 창의 번호. 화면을 읽지 못하고 끝났으면 null 이다
 * @param dialogs 조작하는 동안 만난 창. 글은 사이트가 쓴 것이다
 */
public record PageActResult(PageActStatus status, int done, String tabId, String openedTabId, PageDialogs dialogs) {

    public PageActResult(PageActStatus status, int done, String tabId, String openedTabId) {
        this(status, done, tabId, openedTabId, PageDialogs.NONE);
    }


    public PageActResult with(PageDialogs met) {
        return new PageActResult(status, done, tabId, openedTabId, met);
    }


    public PageActResult(PageActStatus status, int done, String tabId) {
        this(status, done, tabId, null);
    }


    public PageActResult(PageActStatus status, int done) {
        this(status, done, null);
    }
}
