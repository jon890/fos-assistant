package com.bifos.assistant.browser.domain;

/**
 * 켜진 브라우저를 쓰려는 쪽이다. 쓰려는 쪽마다 브라우저 서비스에 쓰는 동작의 목록이 달라 버전 맞추기가 따로 판정한다
 * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」).
 */
public enum BrowserUse {

    /** 비서 도구, 플러그인의 중계 요청, 승인한 실행, 서비스 연결 도구다. */
    AUTOMATION,
    /** 사람의 원격 화면 열기다. */
    HUMAN_SCREEN,
    /** 새로 켤 때는 사람과 자동 양쪽의 동작을 확인한다. */
    STARTUP
}
