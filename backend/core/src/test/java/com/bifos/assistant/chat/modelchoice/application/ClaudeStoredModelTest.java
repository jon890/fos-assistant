package com.bifos.assistant.chat.modelchoice.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 저장된 Claude 구독 단계표의 옛 모델 값이 지금 선언에 있는 id 로 읽히는지 본다. */
class ClaudeStoredModelTest {

    private static final Path DECLARATION = Path.of("..", "hermes", "model-providers", "claude-subscription", "provider.json");


    @Test
    @DisplayName("전에 저장할 수 있던 Claude 별칭과 앞 버전 id 는 모두 지금 선언의 모델 id 로 읽혀 대화가 막히지 않는다")
    void readsEveryFormerModelAsDeclaredModel() throws Exception {
        List<String> declared = new ArrayList<>();
        for (JsonNode model : JsonMapper.builder().build().readTree(Files.readString(DECLARATION)).get("models")) {
            declared.add(model.get("id").asText());
        }

        for (String stored : List.of(
            "opus", "sonnet", "haiku", "claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-2")) {
            assertThat(readModel(stored)).as("저장값 %s", stored).isIn(declared);
        }
        assertThat(readModel("claude-opus-5-5")).isEqualTo("claude-opus-5-6");
        assertThat(readModel("claude-sonnet-5-5")).isEqualTo("claude-sonnet-5-6");
    }


    private static String readModel(String stored) {
        String tiers = "[{\"tier\":\"INSTANT\",\"model\":\"" + stored + "\"},{\"tier\":\"MEDIUM\"},{\"tier\":\"HIGH\"},"
            + "{\"tier\":\"EXTRA_HIGH\"},{\"tier\":\"PRO\"}]";
        String json = "{\"version\":2,\"hidden\":[],\"shared\":{\"tiers\":" + tiers
            + "},\"personal\":{\"claude-subscription\":{\"enabled\":true,\"tiers\":" + tiers + "}}}";
        return ModelSettingStore.decode(json).personal().get("claude-subscription").tiers().getFirst().model();
    }
}
