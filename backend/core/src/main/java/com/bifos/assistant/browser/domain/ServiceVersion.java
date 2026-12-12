package com.bifos.assistant.browser.domain;

/**
 * 브라우저 서비스가 준비 확인에 알린 이미지의 commit 이다.
 *
 * @param reachable 서비스가 서명이 확인된 응답으로 답했는가
 * @param commit 응답의 {@code commit} 칸. 닿지 못했거나 칸이 없거나 40자리 소문자 16진수가 아니면 비어 있다
 */
public record ServiceVersion(boolean reachable, String commit) {

    /** 닿지 못했거나 서명을 확인하지 못했다. */
    public static final ServiceVersion UNREACHABLE = new ServiceVersion(false, null);
}
