package com.bifos.assistant.browser.simpleauth.application.dto;

/** 꺼내기 전에 값을 풀지 않고 읽는 요약이다. {@code recentAttempts} 는 그 사이트에 최근 1시간 동안 넣은 횟수다. */
public record SavedIdentityTarget(int recentAttempts) {
}
