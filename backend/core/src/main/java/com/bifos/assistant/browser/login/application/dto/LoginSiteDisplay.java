package com.bifos.assistant.browser.login.application.dto;

/** 로그인 카드와 목록에서 쓸 공개 표시다. 그림이 없으면 data URI가 비어 있다. */
public record LoginSiteDisplay(String name, String faviconDataUri) {
}
