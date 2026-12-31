package com.bifos.assistant.orchestration.delegation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.orchestration.delegation.domain.RunningDelegation;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DelegationPromotionInputTest {

    @Test
    @DisplayName("질문으로 일을 만드는 동안 도는 실행이 끝나도 한 번 얻은 지시와 단계, 안내는 남는다")
    void promotionInputIsOneSnapshot() {
        DelegationRuns runs = new DelegationRuns(mock(TurnCancellation.class), mock(AgentRuntimes.class), mock(AgentService.class));
        var guidance = new DelegationGuidance("합성 보조 안내");
        var running = new RunningDelegation(new RuntimeTarget(RuntimeKind.HERMES, "http://agent-runtime.test", "worker"), "합성 지시",
            ModelTier.HIGH, guidance);
        runs.register(7L, running);
        var captured = runs.promotionInputOf(7L);
        runs.unregister(7L, running);
        assertThat(captured.task()).isEqualTo("합성 지시");
        assertThat(captured.tier()).isEqualTo(ModelTier.HIGH);
        assertThat(captured.guidance()).isEqualTo(guidance);
        var absent = runs.promotionInputOf(7L);
        assertThat(absent.task()).isEmpty();
        assertThat(absent.tier()).isNull();
        assertThat(absent.guidance()).isNull();
    }
}
