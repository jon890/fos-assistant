package com.bifos.assistant.browser.simpleauth.application.dto;

import java.util.UUID;

/**
 * 비서가 저장한 본인 정보로 바로 보낸 인증 요청을 사이트가 받지 않았다. 비서가 그 실행에서 고쳐 다시 청하므로 듣는 쪽이 카드를 닫는다.
 *
 * @param handoffId 넘기기 공개 번호
 */
public record SimpleAuthRefused(UUID handoffId) {
}
