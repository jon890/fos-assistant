package com.bifos.assistant.browser.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.contract.ContractFiles;
import com.bifos.assistant.shared.error.ErrorCode;
import io.swagger.v3.oas.models.Operation;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 브라우저 중계 WebSocket 연산의 계약이 handshake 판정과 같은지 본다. 연결 동작 자체는 {@link BrowserGatewaySocketIntegrationTest} 가 본다. */
class BrowserGatewayContractTest {

    private static final String WS_PATH = "/internal/browser-gateway/{token}/devtools/{kind}/{id}";


    private static Operation operation() {
        Operation operation = ContractFiles.operations(ContractFiles.load()).get("GET " + WS_PATH);
        assertThat(operation).as("계약의 WebSocket 연산").isNotNull();
        return operation;
    }


    @Test
    @DisplayName("계약의 WebSocket 연산에 x-websocket 과 사람 사용 중 종료 코드가 있다")
    void declaresWebSocket() {
        Operation operation = operation();

        assertThat(operation.getExtensions()).containsEntry("x-websocket", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> closeCodes = (Map<String, Object>)operation.getExtensions().get("x-websocket-close-codes");
        assertThat(closeCodes).containsKey("4423");
    }


    @Test
    @DisplayName("계약의 거절 상태는 handshake 와 Spring 기본 handshake 가 낼 수 있는 상태에서 사람 사용 중을 뺀 목록과 같다")
    void rejectionStatusesMatchHandshake() {
        Set<String> expected = new TreeSet<>(Set.of("400", "403", "404", "426"));
        Arrays.stream(ErrorCode.values())
            .map(BrowserGatewayStatus::of)
            .filter(status -> status != HttpStatus.LOCKED)
            .forEach(status -> expected.add(String.valueOf(status.value())));
        Set<String> contract = operation().getResponses().keySet().stream()
            .filter(code -> !"101".equals(code))
            .collect(Collectors.toCollection(TreeSet::new));

        assertThat(contract).isEqualTo(expected);
    }


    @Test
    @DisplayName("계약의 WebSocket 연산에 101 과 426 의 버전 머리가 있다")
    void declaresUpgradeAndVersionHeader() {
        var responses = operation().getResponses();

        assertThat(responses).containsKey("101");
        assertThat(responses.get("426").getHeaders()).containsKey("Sec-WebSocket-Version");
    }


    @Test
    @DisplayName("계약의 WebSocket 주소는 handshake 의 경로 규칙을 통과하고 다른 주소는 통과하지 못한다")
    void pathMatchesHandshakeRule() {
        String id = "0a1b2c3d-1111";
        assertThat(BrowserGatewayHandshake.PATH.matcher(WS_PATH.replace("{token}", "tok").replace("{kind}", "page").replace("{id}", id)).matches())
            .isTrue();
        assertThat(BrowserGatewayHandshake.PATH.matcher(WS_PATH.replace("{token}", "tok").replace("{kind}", "other").replace("{id}", id)).matches())
            .isFalse();
        assertThat(BrowserGatewayHandshake.PATH.matcher(WS_PATH.replace("{token}", "tok").replace("{kind}", "page").replace("{id}", id) + "/x").matches())
            .isFalse();
    }
}
