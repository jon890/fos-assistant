package com.bifos.assistant.connector.workloop.application.dto;

/** 사이트를 바꿀지 묻는 카드의 상태다. 상수 이름이 API 응답의 {@code state} 다. */
public enum SiteChangeState {
    OPEN,
    ANSWERED,
    EXPIRED,
    /** 답을 받기 전에 상황이 바뀌었다. */
    SUPERSEDED
}
