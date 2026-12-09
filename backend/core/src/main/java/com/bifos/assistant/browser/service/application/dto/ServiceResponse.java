package com.bifos.assistant.browser.service.application.dto;

/**
 * 서비스가 돌려준 응답이다. 서명은 아직 확인하지 않았다.
 *
 * @param status HTTP 상태 코드
 * @param signature 응답의 서명 머리. 없으면 null
 * @param body 본문
 */
public record ServiceResponse(int status, String signature, byte[] body) {
}
