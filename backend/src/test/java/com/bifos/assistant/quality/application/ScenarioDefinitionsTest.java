package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Expect;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Press;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class ScenarioDefinitionsTest {

    @Test
    @DisplayName("저장소의 시나리오 파일은 모두 읽히고 첫 시나리오는 할 일 카드를 받아들인다")
    void loadsRepositoryScenarios() {
        ScenarioDefinitions definitions = new ScenarioDefinitions(new DefaultResourceLoader());

        ScenarioDefinition card = definitions.find("follow-up-card").orElseThrow();

        assertThat(card.steps()).extracting(Step::action).containsExactly("send", "press", "send");
        assertThat(card.steps().get(1).press()).isEqualTo(new Press("follow-up", "accept"));
        assertThat(card.stable()).isFalse();
        assertThat(definitions.find("no-such")).isEmpty();
    }


    @Test
    @DisplayName("한 단계에 보내기와 누르기가 함께 있거나, 모르는 단추나 카드 종류면 기동을 멈춘다")
    void rejectsInvalidDefinitions() {
        Step both = new Step("both", "물어", new Press("follow-up", "accept"), null);
        Step unknownButton = new Step("press", null, new Press("follow-up", "approve"), null);
        Step unknownCard = new Step("ask", "물어", null, new Expect("choice", null, null));

        for (Step step : List.of(both, unknownButton, unknownCard)) {
            ScenarioDefinition definition = new ScenarioDefinition("bad", "틀림", 1, false, "chat", null, List.of(step));
            assertThatThrownBy(() -> ScenarioDefinitions.validate("bad.json", definition)).isInstanceOf(IllegalStateException.class);
        }
        ScenarioDefinition misnamed = new ScenarioDefinition("other", "틀림", 1, false, "chat", null, List.of(new Step("ask", "물어", null, null)));
        assertThatThrownBy(() -> ScenarioDefinitions.validate("bad.json", misnamed)).hasMessageContaining("file name");
    }
}
