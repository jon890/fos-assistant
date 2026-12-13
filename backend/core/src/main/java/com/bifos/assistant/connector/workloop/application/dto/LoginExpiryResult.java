package com.bifos.assistant.connector.workloop.application.dto;

/** 로그인 카드의 현재 실행과 기다림을 확인한 결과다. */
public enum LoginExpiryResult {
    EXPIRED,
    NO_SUBTASK,
    STALE_ACTIVE,
    INVALID_TERMINAL
}
