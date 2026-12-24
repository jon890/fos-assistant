package com.bifos.assistant.browser.login.domain;

/** 익명으로 받은 문서와 대조해 확인한 이름과 정지 PNG다. 확인하지 못한 항목은 비어 있다. */
public record PublicSiteDisplay(String name, byte[] png) {
}
