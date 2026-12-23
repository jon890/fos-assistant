package com.bifos.assistant.mcp.application.dto;

import java.util.UUID;

/**
 * 로그인이나 연결 카드를 청한 결과다.
 *
 * @param status {@code BrowserLoginRequests} 나 {@code ServiceConnectRequests} 의 결과 값
 * @param cardId 대화에 있는 카드의 공개 번호. 줄을 적지 않았으면 null
 */
public record LoginCardResult(String status, UUID cardId) {

    /** 카드 번호가 없거나 부르는 쪽에 알리지 않는 결과다. */
    public static LoginCardResult of(String status) {
        return new LoginCardResult(status, null);
    }


    public boolean is(String expected) {
        return expected.equals(status);
    }
}
