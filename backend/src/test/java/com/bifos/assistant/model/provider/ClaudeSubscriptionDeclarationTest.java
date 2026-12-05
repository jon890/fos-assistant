package com.bifos.assistant.model.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Claude 구독 선언이 버전 붙은 모델 id 를 내고, 그 id 로 가격을 찾는 이름이 유지되는지 본다. */
class ClaudeSubscriptionDeclarationTest {

    private static final Path DECLARATION = Path.of("..", "hermes", "model-providers", "claude-subscription", "provider.json");


    @Test
    @DisplayName("모델 id 는 버전이 붙은 이름이고 화면 이름도 버전을 보인다")
    void declaresVersionedModels() throws Exception {
        JsonNode root = JsonMapper.builder().build().readTree(Files.readString(DECLARATION));
        List<String> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (JsonNode model : root.get("models")) {
            ids.add(model.get("id").asText());
            labels.add(model.get("label").asText());
        }

        assertThat(ids).contains("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5");
        assertThat(labels).contains("Opus 5.5", "Sonnet 5.5", "Haiku 5.5");
        assertThat(ids).doesNotContain("opus", "sonnet", "haiku");
    }


    @Test
    @DisplayName("가격은 버전 붙은 id 에서 긴 맥락 꼬리만 떼어 그 이름으로 찾는다")
    void looksUpPriceByVersionedId() {
        ModelProviderDeclaration.Pricing pricing = new ModelProviderDeclaration.Pricing("anthropic", List.of("[1m]"));

        assertThat(pricing.priceModel("claude-opus-5-5[1m]")).isEqualTo("claude-opus-5-5");
        assertThat(pricing.priceModel("claude-opus-5-5")).isEqualTo("claude-opus-5-5");
    }
}
