package com.bifos.assistant.connector.secret.presentation;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 값 받기 경로의 본문 모양이다. 계약은 {@code hermes/plugins/dashboard-profile-api/README.md} 의 「값 받기 요청」 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorValuesDtos {

    /** 요청 본문이다. 표식은 문자열 표현에 넣지 않는다. */
    public record ValuesRequest(String ticket, String connection, String connector) {

        @Override
        public String toString() {
            return "ValuesRequest[connection=" + connection + "]";
        }
    }
}
