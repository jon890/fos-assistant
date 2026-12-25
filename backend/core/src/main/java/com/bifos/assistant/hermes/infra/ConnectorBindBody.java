package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** 바인딩 설치의 {@code bind} 본문이다. guard, 끄기 요청, 값의 자리는 있을 때만 싣는다. */
record ConnectorBindBody(
    String vault,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("values_url") String valuesUrl,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("relay_url") String relayUrl,
    @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, String> values,
    @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode guard,
    @JsonInclude(JsonInclude.Include.NON_NULL) String cycle) {


    private static final String CYCLE_OFF = "off";

    /** @param values 값의 자리. 셋 가운데 하나만 있다({@link BindValues}). 자리를 알리지 않으면 null */
    static ConnectorBindBody of(String vault, JsonNode guard, boolean cycleOff, BindValues values) {
        return new ConnectorBindBody(
            vault,
            values == null ? null : values.valuesUrl(),
            values == null ? null : values.relayUrl(),
            values == null ? null : values.values(),
            guard,
            cycleOff ? CYCLE_OFF : null);
    }


    /** 연결 값을 문자열 표현에 넣지 않는다. */
    @Override
    public String toString() {
        return "ConnectorBindBody[값 생략]";
    }
}
