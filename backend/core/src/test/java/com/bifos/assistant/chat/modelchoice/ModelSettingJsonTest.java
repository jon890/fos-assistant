package com.bifos.assistant.chat.modelchoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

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
    @DisplayName("추가한 모델 이름과 강도를 비운 단계는 저장한 그대로 읽히고, 옛 버전 이름도 새 이름으로 바뀌지 않는다")
    void keepsAddedModelsAndEmptyEffort() {
        List<ModelSetting.Stop> claude = new ArrayList<>(ModelSetting.emptyTiers());
        claude.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, "claude-opus-5-5", null));
        ModelSetting setting = ModelSetting.empty().withPersonal(
            "claude-subscription", new ModelSetting.PersonalCategory(true, claude, List.of("claude-opus-5-5", "claude-sonnet-9-9")));

        assertThat(ModelSettingStore.decode(encode(setting))).isEqualTo(setting);
    }


    @Test
    @DisplayName("추가한 이름 칸이 없는 줄은 빈 목록으로 읽고, 새 줄을 이전 서버의 형식으로 읽어도 단계가 남는다")
    void readsAcrossDeployments() {
        List<ModelSetting.Stop> claude = new ArrayList<>(ModelSetting.emptyTiers());
        claude.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, "claude-sonnet-9-9", null));
        ModelSetting setting = ModelSetting.empty().withPersonal(
            "claude-subscription", new ModelSetting.PersonalCategory(true, claude, List.of("claude-sonnet-9-9")));
        String json = encode(setting);

        String before = json.replace(",\"addedModels\":[\"claude-sonnet-9-9\"]", "");
        assertThat(before).isNotEqualTo(json);
        assertThat(ModelSettingStore.decode(before).personal().get("claude-subscription").addedModels()).isEmpty();

        PreviousPersonal previous = JsonMapper.builder().build().readValue(json, Previous.class).personal().get("claude-subscription");
        assertThat(previous.enabled()).isTrue();
        assertThat(previous.tiers().getFirst()).isEqualTo(new PreviousTier("INSTANT", null, "claude-sonnet-9-9", null));
    }


    @Test
    @DisplayName("그룹 기본 범주는 저장한 그대로 읽히고, 그 칸이 없는 줄은 공용 범주로 읽는다")
    void keepsGroupDefaultCategory() {
        ModelSetting setting = ModelSetting.empty().withGroupDefault(new CategoryChoice("claude-subscription", ModelTier.MEDIUM));

        String json = encode(setting);

        assertThat(ModelSettingStore.decode(json)).isEqualTo(setting);
        String before = json.replace("\"defaultCategory\":\"claude-subscription\",", "");
        assertThat(before).isNotEqualTo(json);
        assertThat(ModelSettingStore.decode(before).defaultCategory()).isNull();
        assertThat(ModelSettingStore.decode(before).defaultTier()).isEqualTo(ModelTier.MEDIUM);
    }


    /** 추가한 이름 칸을 모르는 이전 서버의 형식이다. */
    private record Previous(Integer version, Map<String, PreviousPersonal> personal) {
    }

    private record PreviousPersonal(boolean enabled, List<PreviousTier> tiers) {
    }

    private record PreviousTier(String tier, String provider, String model, String reasoningEffort) {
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
