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

/** Claude 구독 선언의 모델 이름 규칙과 실패 패턴을 Control Plane 이 읽는 대로 쓰는지 본다. */
class ClaudeSubscriptionDeclarationTest {

    private static final Path DECLARATION = Path.of("..", "hermes", "model-providers", "claude-subscription", "provider.json");


    private static ModelProviderDeclaration declaration() throws Exception {
        JsonNode root = JsonMapper.builder().build().readTree(Files.readString(DECLARATION));
        List<ModelProviderDeclaration.Failure> failures = new ArrayList<>();
        for (JsonNode failure : root.get("failures")) {
            failures.add(new ModelProviderDeclaration.Failure(
                ModelProviderDeclaration.FailureKind.valueOf(failure.get("kind").asText()),
                failure.get("pattern").asText(),
                failure.get("notice").asText()));
        }
        return new ModelProviderDeclaration(
            "claude-subscription", "Claude", "Claude 구독", "claude", List.of(), List.of(), true, null, null, failures,
            new ModelProviderDeclaration.ModelCatalog(
                true, null, root.get("modelIdPattern").asText(), root.get("modelNamePrefix").asText()));
    }


    @Test
    @DisplayName("관리자가 추가할 수 있는 이름은 claude- 로 시작하는 소문자 모델 id 뿐이고, 화면 이름은 버전을 보인다")
    void readsModelNames() throws Exception {
        ModelProviderDeclaration declaration = declaration();

        assertThat(List.of("claude-opus-5-5", "claude-haiku-4-5-20251001")).allMatch(declaration::acceptsModelId);
        assertThat(List.of("gpt-5", "Claude-opus-5-5", "claude-opus 5", "claude-", "claude-opus-5-6[1m]"))
            .noneMatch(declaration::acceptsModelId);
        assertThat(declaration.modelLabel("claude-sonnet-5-6")).isEqualTo("Sonnet 5.6");
        assertThat(declaration.modelLabel("claude-haiku-4-5-20251001")).isEqualTo("Haiku 4.5");
    }


    @Test
    @DisplayName("없는 모델과 버전이 낮은 실행 프로그램의 실패 글은 모델 거절로 나누고 관리자에게 알리라고 안내한다")
    void classifiesRejectedModel() throws Exception {
        ModelProviderDeclaration declaration = declaration();

        assertThat(List.of(
            "Provider said: HTTP 404: Incomplete upstream response (first upstream attempt: status 404, upstream said: model: "
                + "claude-sonnet-9-9): API Error: 400 HERMES_MODEL_ADMISSION_CONSUMED",
            "Native API error: API Error: 400 Claude Code 2.1.352 does not support this model"))
                .allSatisfy(text -> assertThat(declaration.classify(text)).hasValueSatisfying(match -> {
                    assertThat(match.kind()).isEqualTo(ModelProviderDeclaration.FailureKind.MODEL_REJECTED);
                    assertThat(match.notice()).isEqualTo("이 모델을 지금 쓸 수 없어요. 관리자에게 알려 주세요.");
                }));
    }


    @Test
    @DisplayName("가격은 버전 붙은 id 에서 긴 맥락 꼬리만 떼어 그 이름으로 찾는다")
    void looksUpPriceByVersionedId() {
        ModelProviderDeclaration.Pricing pricing = new ModelProviderDeclaration.Pricing("anthropic", List.of("[1m]"));

        assertThat(pricing.priceModel("claude-opus-5-5[1m]")).isEqualTo("claude-opus-5-5");
        assertThat(pricing.priceModel("claude-opus-5-5")).isEqualTo("claude-opus-5-5");
    }
}
