package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 깨우기가 꺼져 자동 turn 을 열 수 없는 일이 기다리지 않고 실행 없는 실패 묶음으로 남는지 본다(multi-task-card 설계 「일 하나의 결과 답」, 스펙 DECISION19).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.user-execution.max-running=5")
class WorkResultAbandonTest extends SubtaskTestSupport {

    @Autowired
    ResultDeliveryRepository deliveries;


    @Test
    @DisplayName("깨우기가 꺼진 대화의 끝난 일은 AUTO_TURN_DISABLED 실패 묶음으로 남고 결과 답이 열리지 않는다")
    void abandonsWhenWakeDisabled() {
        AgentExecution origin = originTurn();
        Long work = create(origin, step(held("[꺼진 깨우기]")));

        release("[꺼진 깨우기]");

        eventually(() -> deliveries.findByConversationId(origin.conversationId()).size() == 1, "실패 묶음이 남는다");
        List<ResultDelivery> found = deliveries.findByConversationId(origin.conversationId());
        assertThat(found.getFirst().workId()).isEqualTo(work);
        assertThat(found.getFirst().status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(found.getFirst().lastAttemptErrorCode()).isEqualTo("AUTO_TURN_DISABLED");
        assertThat(stub().received()).noneMatch(command -> command.input().contains(RESULT_ANSWER));
    }
}
