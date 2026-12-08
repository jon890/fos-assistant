package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.SequenceCounter;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대화 turn 이 막힌 도구 사건을 화면에 막힘 표시로 흘리는지 본다. */
class ChatRunEventsBlockedToolTest {

    @SuppressWarnings("unchecked")
    private final ChatRunEvents events = new ChatRunEvents(
        mock(AgentConnectorBindings.class),
        mock(ExecutionConnectorCalls.class),
        mock(ConnectorToolNames.class),
        mock(AgentRuntimes.class),
        new BrowserToolSites(),
        mock(LostRunRelease.class),
        (LiveProperties<HermesProperties>)mock(LiveProperties.class),
        mock(ExecutionRecorder.class),
        mock(ExecutionEventRecorder.class),
        mock(LiveRunEvents.class),
        mock(ExecutionEventRepository.class),
        mock(TurnCancellation.class),
        mock(UserExecutionLimiter.class),
        mock(BackgroundTasks.class),
        DeployIntakeTestSupport.receiving(),
        mock(TurnResponseTimes.class));


    @Test
    @DisplayName("막힌 도구의 끝 사건은 실패 표시와 함께 code 가 blocked 인 도구 사건으로 흘리고 시작 사건에는 붙이지 않는다")
    void forwardsBlockedCompletionWithCode() {
        PendingTurn pending = new PendingTurn(null, null, null, null, mock(AgentExecution.class), new SequenceCounter(),
            new StringBuilder(), null, null);
        List<ChatEvent> sent = new ArrayList<>();

        events.forward(pending, RunEvent.blockedTool(RunEventKind.TOOL_STARTED, "mcp_naver_shopping_prepare_checkout", "call-1", "연결 상태가 맞지 않아 막았다"),
            sent::add);
        events.forward(pending, RunEvent.blockedTool(RunEventKind.TOOL_COMPLETED, "mcp_naver_shopping_prepare_checkout", "call-1", "연결 상태가 맞지 않아 막았다"),
            sent::add);

        assertThat(sent).extracting(ChatEvent::phase).containsExactly(ChatEvent.STARTED, ChatEvent.COMPLETED);
        assertThat(sent.get(0).code()).isNull();
        assertThat(sent.get(1).code()).isEqualTo(ChatEvent.BLOCKED);
        assertThat(sent.get(1).failed()).isTrue();
    }
}
