package com.bifos.assistant.runtime.application.dto;

/** 브라우저 차례를 기다리는 까닭과 화면을 보존 중인 작업의 대화 번호다. */
public record BrowserWaitDetail(String kind, Long conversationId) {
}
