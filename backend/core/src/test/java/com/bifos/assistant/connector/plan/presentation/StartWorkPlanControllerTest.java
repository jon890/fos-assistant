package com.bifos.assistant.connector.plan.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.plan.application.StartWorkPlans;
import com.bifos.assistant.connector.plan.application.dto.StartWorkPlanRequest;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StartWorkPlanControllerTest {

    @Test
    @DisplayName("계획이 바뀌어 시작하지 못하고 보일 카드도 없으면 까닭 두 칸만 답하고 card 칸은 넣지 않는다")
    void omitsAbsentCard() {
        StartWorkPlans plans = mock(StartWorkPlans.class);
        when(plans.start(any(), any(), any(), any(), any())).thenThrow(new ApiException(ErrorCode.PLAN_CHANGED, "plan changed"));
        when(plans.card(any(), any(), any())).thenReturn(Optional.empty());
        var controller = new StartWorkPlanController(mock(ConversationAccess.class), mock(CurrentUserProvider.class), plans);

        var refused = controller.start(UUID.randomUUID(), 3L, new StartWorkPlanRequest(Instant.EPOCH, null));

        assertThat(refused.getStatusCode()).isEqualTo(ErrorCode.PLAN_CHANGED.status());
        assertThat(JsonMapper.builder().build().writeValueAsString(refused.getBody())).isEqualTo("{\"code\":\"PLAN_CHANGED\",\"message\":\"plan changed\"}");
    }
}
