package com.bifos.assistant.browser.application.dto;

/** 화면 묶음 조작의 결과다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
public enum PageActStatus {
    /** 모든 단계를 했다. */
    DONE,
    /** 모든 단계를 하고 사람만 할 단추 앞에서 멈췄다. 넘기기 카드를 띄운다. */
    HANDED_OFF,
    /** 실행 직전 화면이 승인 때와 달라 아무것도 하지 않았다. */
    SCREEN_CHANGED,
    /** 앞 화면이 보낸 이동이 아직 응답을 기다려 아무것도 하지 않았다. 앞의 제출일 수 있어 끊지 않았다. */
    PAGE_WAITING,
    /** 일반 단일 클릭의 대상을 클릭 전에 확인하지 못했다. */
    PAGE_CHANGED,
    /** 팝업 같은 다른 요소가 대상을 덮어 그 단계부터 누르지 못했다. 앞 단계는 했을 수 있다. */
    COVERED,
    /** 몇 단계를 한 뒤 화면이 바뀌어 남은 단계를 멈췄다. */
    STOPPED,
    /** 편집기에 문단을 나눠 넣는 사이 그 글이 비어 남은 조각을 넣지 않았다. 편집기가 문단 나눔을 보내기로 다뤘을 수 있다. */
    EDITOR_CLEARED,
    /** 첫 단계를 시작하기 전에 사람이 카드로 브라우저를 넘겨받아 아무것도 하지 않았다. */
    TAKEN_BEFORE,
    /** 조작하는 도중 사람이 카드로 브라우저를 넘겨받아 멈췄다. 끝낸 단계 수 다음의 단계도 됐을 수 있다. */
    TAKEN_OVER,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED,
    /** 지금 목록에 없는 탭이다. 다른 작업이 쥐었거나 넘기기 카드가 지키는 탭도 여기 든다. */
    UNKNOWN_TAB,
    /** 공개 웹 주소가 아니다. 붙지 않는다. */
    NON_PUBLIC_ADDRESS,
    /** 파일 칸이 그 형식을 받지 않아 파일을 넣지 않았다. */
    FILE_TYPE_REFUSED,
    /** 파일을 하나만 받는 칸이라 여러 개를 넣지 않았다. */
    FILE_COUNT_REFUSED,
    /** 그 요소를 눌렀지만 파일을 고르는 창이 열리지 않아 파일을 넣지 않았다. */
    NO_FILE_CHOOSER,
    /** 올릴 파일을 브라우저로 보내지 못해 화면에서 아무것도 하지 않았다. */
    FILE_NOT_SENT,
    /** 다음 단계의 작업 기록을 남기지 못해 그 단계부터 하지 않았다(ADR-20261203 / work-log). */
    NOT_LOGGED
}
