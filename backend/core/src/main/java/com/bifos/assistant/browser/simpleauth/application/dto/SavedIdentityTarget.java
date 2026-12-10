package com.bifos.assistant.browser.simpleauth.application.dto;

/** 꺼내기 전에 값을 풀지 않고 읽는 줄 요약이다. */
public record SavedIdentityTarget(String loginHost, int recentAttempts) {
}
