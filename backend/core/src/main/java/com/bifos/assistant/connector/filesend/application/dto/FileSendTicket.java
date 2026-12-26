package com.bifos.assistant.connector.filesend.application.dto;

import java.time.Instant;

/**
 * 사용자가 확인 창에서 본 보내기 한 번이다. 파일의 내용은 갖지 않고 보낼 때 주인을 다시 확인해 읽는다.
 *
 * @param address 확인 창에 보인 본인 주소. 보내기 직전에 지금 연결한 계정과 같은지 다시 본다
 */
public record FileSendTicket(long userId, long connectionId, String connectorId, long fileId, String address, Instant expiresAt) {

    /** 주소를 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "FileSendTicket[connectorId=" + connectorId + "]";
    }
}
