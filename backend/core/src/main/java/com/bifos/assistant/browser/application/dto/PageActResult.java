package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;

/**
 * 화면 묶음 조작의 결과와 한 단계 수다. 만난 창과 덮은 요소 말고는 화면 글, 요소 이름, 넣은 글을 담지 않는다.
 *
 * @param done 끝낸 단계 수
 * @param tabId 조작이 본 창의 번호. 화면을 읽지 못하고 끝났으면 null 이다
 * @param dialogs 조작하는 동안 만난 창. 글은 사이트가 쓴 것이다
 * @param cover 대상을 덮은 요소. {@link PageActStatus#COVERED} 에만 있고 글은 사이트가 쓴 것이다
 * @param block 화면이 달라진 것이 아니라 서버가 첫 단계를 보내지 않은 까닭. 아니면 null 이다
 * @param moved 파일을 넣은 뒤 화면이 양식을 보냈거나 옮겨 갔는가. {@link PageActStatus#DONE} 에만 있다
 * @param loading 이번 조작이 띄운 화면이 아직 다 뜨지 않았거나 할 일이 남았는가
 */
public record PageActResult(PageActStatus status, int done, String tabId, String openedTabId, PageDialogs dialogs, Cover cover, PageActBlock block, boolean moved,
    boolean loading) {

    public PageActResult(PageActStatus status, int done, String tabId, String openedTabId, PageDialogs dialogs, Cover cover, PageActBlock block) {
        this(status, done, tabId, openedTabId, dialogs, cover, block, false, false);
    }


    public PageActResult(PageActStatus status, int done, String tabId, String openedTabId, PageDialogs dialogs, Cover cover) {
        this(status, done, tabId, openedTabId, dialogs, cover, null);
    }


    /** 서버가 첫 단계를 보내지 않았다. */
    public static PageActResult blocked(String tabId, PageActBlock block) {
        return new PageActResult(PageActStatus.SCREEN_CHANGED, 0, tabId, null, PageDialogs.NONE, null, block);
    }


    public PageActResult(PageActStatus status, int done, String tabId, String openedTabId) {
        this(status, done, tabId, openedTabId, PageDialogs.NONE);
    }


    public PageActResult(PageActStatus status, int done, String tabId, String openedTabId, PageDialogs dialogs) {
        this(status, done, tabId, openedTabId, dialogs, null);
    }


    /** @param openedTabId 덮이기 전 단계가 연 창. 맡긴 구매의 허락이 그 창을 따라간다 */
    public static PageActResult covered(int done, String tabId, String openedTabId, Cover cover) {
        return new PageActResult(PageActStatus.COVERED, done, tabId, openedTabId, PageDialogs.NONE, cover);
    }


    public PageActResult with(PageDialogs met) {
        return new PageActResult(status, done, tabId, openedTabId, met, cover, block, moved, loading);
    }


    public PageActResult loading(boolean left) {
        return new PageActResult(status, done, tabId, openedTabId, dialogs, cover, block, moved, left);
    }


    /** 사이트의 확인 창이 남아 멈췄는가. 사람이 가져갔거나 사람에게 넘긴 결과는 그 까닭이 먼저라 아니다. */
    public boolean stoppedByDialog() {
        return dialogs.open() != null && status != PageActStatus.HANDED_OFF && !taken();
    }


    /** 비서에게 알릴 창이다. 사람이 가져간 화면의 남은 창은 그 사람이 답하므로 닫은 글만 알린다. */
    public PageDialogs toldDialogs() {
        return taken() ? dialogs.closedOnly() : dialogs;
    }


    private boolean taken() {
        return status == PageActStatus.TAKEN_BEFORE || status == PageActStatus.TAKEN_OVER;
    }


    public PageActResult(PageActStatus status, int done, String tabId) {
        this(status, done, tabId, null);
    }


    public PageActResult(PageActStatus status, int done) {
        this(status, done, null);
    }
}
