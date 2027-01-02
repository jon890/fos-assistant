package com.bifos.assistant.browser.login.application.dto;

/** 카드가 처음 값을 내기 직전의 저장 줄이다. 같은 계정이라도 그 뒤 기록이 바뀌면 앞 카드로 브리핑을 재개하지 않는다. */
public record CardLoginRevision(Long id, Long version) {
}
