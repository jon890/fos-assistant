package com.bifos.assistant.hermes.infra;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.NonNull;

/**
 * 후보 값으로 도구를 부르거나 도구 목록을 읽는 본문이다.
 *
 * @param tool 부를 도구. 도구 목록을 읽을 때는 null 이고 칸을 싣지 않는다
 * @param oauthTokenUrl 단추 연결의 토큰 통로 주소. 없으면 null 이고 칸을 싣지 않는다
 */
record ConnectorCallBody(
    @JsonInclude(JsonInclude.Include.NON_NULL) String tool,
    @NonNull Map<String, String> values,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("oauth_token_url") String oauthTokenUrl) {

    static ConnectorCallBody call(@NonNull String tool, Map<String, String> values, String oauthTokenUrl) {
        return new ConnectorCallBody(tool, values, oauthTokenUrl);
    }


    static ConnectorCallBody list(Map<String, String> values) {
        return new ConnectorCallBody(null, values, null);
    }


    /** 연결 값을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ConnectorCallBody[tool=" + tool + "]";
    }
}
