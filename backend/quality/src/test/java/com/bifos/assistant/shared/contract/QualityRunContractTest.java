package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.ScenarioAction;
import com.bifos.assistant.quality.infra.ScenarioDefinitions;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class QualityRunContractTest {

    @Test
    @DisplayName("시나리오 정의가 쓰는 단계 행동의 값이 모두 계약에 있다")
    void matchesScenarioActions() {
        var definitions = new ScenarioDefinitions(new DefaultResourceLoader());
        var actions = definitions.all().stream()
            .flatMap(definition -> definition.steps().stream())
            .map(Step::action)
            .map(ScenarioAction::key)
            .distinct()
            .toList();
        Schema<?> step = ReadOnlyContract.schemas().get("StepView");
        Schema<?> action = step.getProperties().get("action");

        assertThat(action.getEnum().stream().map(Object::toString).toList())
            .containsExactlyInAnyOrderElementsOf(actions);
    }


    @Test
    @DisplayName("품질 실행을 시작한 계기의 계약 값과 Java enum 값이 같다")
    void matchesQualityRunTriggers() {
        Schema<?> trigger = ReadOnlyContract.schemas().get("QualityRunTrigger");

        assertThat(trigger.getEnum().stream().map(Object::toString).toList())
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(QualityRunTrigger.values()).map(Enum::name).toList());
    }
}
