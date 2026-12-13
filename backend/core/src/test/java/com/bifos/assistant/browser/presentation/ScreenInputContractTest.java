package com.bifos.assistant.browser.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.presentation.UserBrowserDtos.ScreenInputRequest;
import com.bifos.assistant.browser.service.ServiceFixtures;
import com.bifos.assistant.shared.error.ApiException;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ScreenInputContractTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("서비스 파서와 같은 견본으로 웹 입력의 키, 종류와 경곗값을 확인한다")
    void checksServiceSamples() {
        JsonNode sample = ServiceFixtures.stream();
        JsonNode keys = JSON.valueToTree(BrowserScreenInput.KEYS);
        assertThat(keys).isEqualTo(sample.path("keys"));
        var kinds = EnumSet.noneOf(BrowserScreenInput.Kind.class);
        for (String key : sample.path("keys").propertyNames()) {
            var input = ScreenInputRequest.parse(JSON.writeValueAsString(Map.of("type", "key", "key", key)));
            assertThat(input.key()).isEqualTo(key);
            kinds.add(input.kind());
        }
        for (JsonNode valid : sample.path("valid")) {
            var input = ScreenInputRequest.parse(valid.toString());
            kinds.add(input.kind());
            assertThat(ScreenInputRequest.parse(JSON.writeValueAsString(input.message()))).isEqualTo(input);
        }
        assertThat(kinds).isEqualTo(EnumSet.allOf(BrowserScreenInput.Kind.class));
        for (JsonNode invalid : sample.path("invalid")) {
            assertThatThrownBy(() -> ScreenInputRequest.parse(invalid.toString())).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> ScreenInputRequest.parse(JSON.writeValueAsString(Map.of("type", "reload", "extra", "x".repeat(8192)))))
            .isInstanceOf(ApiException.class);
    }
}
