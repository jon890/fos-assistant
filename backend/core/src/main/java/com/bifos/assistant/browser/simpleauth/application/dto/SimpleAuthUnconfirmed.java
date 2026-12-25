package com.bifos.assistant.browser.simpleauth.application.dto;

import java.util.UUID;

/**
 * 응답을 잃은 간편인증 요청이 갔는지 끝까지 확인하지 못했다. 듣는 쪽이 사람에게 휴대폰을 확인하라고 알린다.
 *
 * @param handoffId 넘기기 공개 번호
 */
public record SimpleAuthUnconfirmed(UUID handoffId) {
}
