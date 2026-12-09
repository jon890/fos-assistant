package com.bifos.assistant.browser.lock.application.dto;

/**
 * 승인한 실행이 브라우저 차례를 기다리는 모양이다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). 승인 줄 응답의
 * {@code browserQueue} 다.
 *
 * @param state {@code QUEUED} 는 줄에서 기다린다. {@code GAVE_UP} 은 너무 오래 기다려 실행하지 않았다
 * @param ahead 앞에 선 수. {@code GAVE_UP} 이면 0
 */
public record BrowserQueueView(String state, int ahead) {

    public static final String QUEUED = "QUEUED";
    public static final String GAVE_UP = "GAVE_UP";


    public static BrowserQueueView queued(int ahead) {
        return new BrowserQueueView(QUEUED, ahead);
    }


    public static BrowserQueueView gaveUp() {
        return new BrowserQueueView(GAVE_UP, 0);
    }
}
