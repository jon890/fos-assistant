package com.bifos.assistant.hermes.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HermesConnectorBodiesTest {

    @Test
    @DisplayName("인자 글이 JSON object 면 읽고, object 가 아니거나 읽지 못하면 null 이다")
    void argumentsReadsOnlyObjects() {
        assertThat(HermesConnectorBodies.arguments("{\"q\":1}").get("q").asInt()).isEqualTo(1);
        assertThat(HermesConnectorBodies.arguments("[1]")).isNull();
        assertThat(HermesConnectorBodies.arguments("{")).isNull();
    }


    @Test
    @DisplayName("설치 본문은 값의 자리 셋 가운데 하나만 싣고, 중계 주소면 relay_url 이다")
    void bindCarriesOneValuePlace() {
        assertThat(json(ConnectorBindBody.of("c1", null, false, BindValues.relay("https://cp.example.test/r"))))
            .isEqualTo("{\"vault\":\"c1\",\"relay_url\":\"https://cp.example.test/r\"}");
        assertThat(json(ConnectorBindBody.of("c1", null, false, new BindValues("https://cp.example.test/v", null))))
            .isEqualTo("{\"vault\":\"c1\",\"values_url\":\"https://cp.example.test/v\"}");
        assertThat(json(ConnectorBindBody.of("c1", null, true, null))).isEqualTo("{\"vault\":\"c1\",\"cycle\":\"off\"}");
    }


    @Test
    @DisplayName("연결 값과 토큰이 실리는 본문은 문자열 표현에 값을 넣지 않는다")
    void bodiesHideValuesFromToString() {
        Map<String, String> values = Map.of("KEY", "value-example");

        assertThat(ConnectorBindBody.of("c1", null, false, new BindValues(null, values)).toString()).doesNotContain("value-example");
        assertThat(ConnectorCallBody.call("check", values, null).toString()).doesNotContain("value-example");
        assertThat(new ProfileEnvBody("kid", "KEY", "value-example").toString()).doesNotContain("value-example");
    }


    private static String json(ConnectorBindBody body) {
        return JsonMapper.builder().build().writeValueAsString(body);
    }
}
