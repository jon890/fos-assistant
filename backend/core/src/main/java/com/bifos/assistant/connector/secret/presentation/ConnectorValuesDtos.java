package com.bifos.assistant.connector.secret.presentation;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 값 받기 경로의 본문 모양이다. 계약은 {@code hermes/plugins/dashboard-profile-api/README.md} 의 「값 받기 요청」 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorValuesDtos {

    /** 답 본문이다. 값을 주거나 까닭 낱말 하나로 거절한다. */
    public sealed interface ValuesResponse permits RedeemedValues, RefusedValues {
    }

    /** 연결 값이다. 통로 주소는 단추 연결이 아니면 null 로 둔다. 실행기가 그 칸을 읽는다. 값은 문자열 표현에 넣지 않는다. */
    @JsonPropertyOrder({"values", "oauth_token_url"})
    public record RedeemedValues(Map<String, String> values, @JsonProperty("oauth_token_url") String oauthTokenUrl) implements ValuesResponse {

        @Override
        public String toString() {
            return "RedeemedValues[]";
        }
    }

    /** 거절의 까닭 낱말이다. */
    public record RefusedValues(String error) implements ValuesResponse {
    }

    /** 요청 본문이다. 표식은 문자열 표현에 넣지 않는다. */
    public record ValuesRequest(String ticket, String connection, String connector) {

        @Override
        public String toString() {
            return "ValuesRequest[connection=" + connection + "]";
        }
    }
}
