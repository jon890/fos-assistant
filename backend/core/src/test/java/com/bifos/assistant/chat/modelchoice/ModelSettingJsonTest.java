package com.bifos.assistant.chat.modelchoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 모델 설정 JSON 의 버전 1 읽기와 버전 2 쓰기, 새 칸이 없을 때 버전 1 로 되돌려 쓰기를 본다. */
class ModelSettingJsonTest {

    private static final String V1 = "{\"version\":1,\"tiers\":["
        + "{\"tier\":\"INSTANT\",\"provider\":\"openai-codex\",\"model\":\"fast\",\"reasoningEffort\":\"low\"},"
        + "{\"tier\":\"MEDIUM\",\"provider\":null,\"model\":\"legacy\",\"reasoningEffort\":\"medium\"},"
        + "{\"tier\":\"HIGH\",\"provider\":null,\"model\":null,\"reasoningEffort\":null},"
        + "{\"tier\":\"EXTRA_HIGH\",\"provider\":null,\"model\":null,\"reasoningEffort\":null},"
        + "{\"tier\":\"PRO\",\"provider\":null,\"model\":null,\"reasoningEffort\":null}],"
        + "\"defaultTier\":\"MEDIUM\",\"hidden\":[{\"provider\":\"openrouter\",\"model\":null}]}";


    @Test
    @DisplayName("버전 1 은 공용 범주 하나로 읽고 칸과 빈 칸, provider 를 비운 옛 정의를 바꾸지 않는다")
    void readsVersionOneAsSharedCategory() {
        ModelSetting setting = ModelSettingStore.decode(V1);

        assertThat(setting.sharedName()).isNull();
        assertThat(setting.personal()).isEmpty();
        assertThat(setting.stop(ModelTier.INSTANT)).isEqualTo(
            new ModelSetting.Stop(ModelTier.INSTANT, "openai-codex", "fast", "low"));
        assertThat(setting.stop(ModelTier.MEDIUM).provider()).isNull();
        assertThat(setting.stop(ModelTier.HIGH).isEmpty()).isTrue();
        assertThat(setting.defaultTier()).isEqualTo(ModelTier.MEDIUM);
        assertThat(setting.hidden().entries()).containsExactly(new HiddenModels.Entry("openrouter", null));
    }


    @Test
    @DisplayName("이름도 개인 구독 범주도 없는 버전 1 줄을 다시 쓰면 버전 2 로 쓰고 다시 읽으면 같다")
    void rewritesVersionOneAsVersionTwo() {
        ModelSetting setting = ModelSettingStore.decode(V1);

        String json = encode(setting);

        assertThat(json).contains("\"version\":2");
        assertThat(ModelSettingStore.decode(json)).isEqualTo(setting);
    }


    @Test
    @DisplayName("이름이나 개인 구독 범주가 있으면 버전 2 로 쓰고 다시 읽으면 같다")
    void writesVersionTwoWithNewFields() {
        List<ModelSetting.Stop> claude = new ArrayList<>(ModelSetting.emptyTiers());
        claude.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, "claude-haiku-5-5", "low"));
        ModelSetting setting = ModelSettingStore.decode(V1)
            .withSharedName("OpenAI")
            .withPersonal("claude-subscription", new ModelSetting.PersonalCategory(true, claude));

        String json = encode(setting);

        assertThat(json).contains("\"version\":2").contains("\"name\":\"OpenAI\"");
        assertThat(ModelSettingStore.decode(json)).isEqualTo(setting);
        ModelSetting onlyPersonal = setting.withSharedName(null);
        assertThat(ModelSettingStore.decode(encode(onlyPersonal))).isEqualTo(onlyPersonal);
        assertThat(encode(onlyPersonal)).contains("\"version\":2");
    }


    @Test
    @DisplayName("Claude 구독 범주에 저장된 옛 별칭은 버전 붙은 id 로 읽고 다른 범주와 공용 칸은 바꾸지 않는다")
    void readsLegacyClaudeAliasesAsVersionedIds() {
        String tiers = "[{\"tier\":\"INSTANT\",\"provider\":null,\"model\":\"haiku\",\"reasoningEffort\":\"low\"},"
            + "{\"tier\":\"MEDIUM\",\"provider\":null,\"model\":\"sonnet\",\"reasoningEffort\":\"high\"},"
            + "{\"tier\":\"HIGH\",\"provider\":null,\"model\":\"opus\",\"reasoningEffort\":\"max\"},"
            + "{\"tier\":\"EXTRA_HIGH\",\"provider\":null,\"model\":null,\"reasoningEffort\":null},"
            + "{\"tier\":\"PRO\",\"provider\":null,\"model\":null,\"reasoningEffort\":null}]";
        String json = "{\"version\":2,\"defaultTier\":null,\"hidden\":[],\"shared\":{\"name\":null,\"tiers\":" + tiers
            + "},\"personal\":{\"claude-subscription\":{\"enabled\":true,\"tiers\":" + tiers
            + "},\"other\":{\"enabled\":true,\"tiers\":" + tiers + "}}}";

        ModelSetting setting = ModelSettingStore.decode(json);

        assertThat(setting.personal().get("claude-subscription").tiers())
            .extracting(ModelSetting.Stop::model)
            .containsExactly("claude-haiku-5-5", "claude-sonnet-5-6", "claude-opus-5-6", null, null);
        assertThat(setting.personal().get("other").tiers().getFirst().model()).isEqualTo("haiku");
        assertThat(setting.stop(ModelTier.HIGH).model()).isEqualTo("opus");
    }


    @Test
    @DisplayName("모르는 버전은 설정이 없는 것으로 보지 않고 오류다")
    void rejectsUnknownVersion() {
        assertThatThrownBy(() -> ModelSettingStore.decode(V1.replace("\"version\":1", "\"version\":3")))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ModelSettingStore.decode("{\"version\":2,\"defaultTier\":null,\"hidden\":[]}"))
            .isInstanceOf(IllegalStateException.class);
    }


    private static String encode(ModelSetting setting) {
        return ReflectionTestUtils.invokeMethod(ModelSettingStore.class, "encode", setting);
    }
}
