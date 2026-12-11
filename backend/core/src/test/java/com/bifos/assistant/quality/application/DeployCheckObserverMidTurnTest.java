package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.quality.application.dto.MidTurnJudgment;
import com.bifos.assistant.quality.browserguide.application.BrowserGuideReads;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ConversationRootExecutions;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 대화의 답 중 글 판단 기록을 실행 줄과 사건에서 읽는지 본다. DB 없이 대역으로 본다. */
class DeployCheckObserverMidTurnTest {

    private static final Long CONVERSATION = 31L;

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConversationRootExecutions roots = mock(ConversationRootExecutions.class);
    private final ExecutionEventRepository events = mock(ExecutionEventRepository.class);
    private final DeployCheckObserver observer = new DeployCheckObserver(executions, roots, events, mock(ChatService.class),
        mock(ResultDeliveryReads.class), mock(ArtifactVaultFinder.class), mock(ConnectorActionRepository.class), mock(ExecutionContextSourceRepository.class),
        mock(WorkViews.class), mock(PlaybookExecutionReads.class), mock(BrowserGuideReads.class));


    @Test
    @DisplayName("turn 루트 아래 에이전트 없는 판단 줄의 INTENT_JUDGED 사건만 읽어 의도와 실패 코드를 내고, 읽지 못한 기록은 판단 실패로 센다")
    void readsJudgeVerdictsUnderRoots() {
        AgentExecution root = execution(10L, 3L);
        AgentExecution delegated = execution(11L, 4L);
        AgentExecution judged = execution(12L, null);
        AgentExecution failed = execution(13L, null);
        AgentExecution broken = execution(14L, null);
        when(roots.findByConversationIdAndParentExecutionIdIsNullOrderByIdAsc(CONVERSATION)).thenReturn(List.of(root));
        when(executions.findByRootExecutionIdIn(anyCollection())).thenReturn(List.of(root, delegated, judged, failed, broken));
        List<ExecutionEvent> found = List.of(
            event(12L, ExecutionEventType.INTENT_JUDGED, "{\"pendingId\":3,\"intent\":\"stop\",\"failure\":null,\"elapsedMs\":800}"),
            event(13L, ExecutionEventType.INTENT_JUDGED, "{\"intent\":null,\"failure\":\"PROFILE_NOT_READY\"}"),
            event(14L, ExecutionEventType.INTENT_JUDGED, "깨진 기록"),
            event(14L, ExecutionEventType.TOOL_COMPLETED, "{}"));
        when(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(12L, 13L, 14L))).thenReturn(found);

        assertThat(observer.midTurnJudgments(CONVERSATION)).containsExactly(
            new MidTurnJudgment("stop", null), new MidTurnJudgment(null, "PROFILE_NOT_READY"), new MidTurnJudgment(null, "UNREADABLE"));
    }


    @Test
    @DisplayName("판단 줄이 없으면 사건을 읽지 않고 빈 목록이다")
    void emptyWithoutJudgeRows() {
        AgentExecution root = execution(10L, 3L);
        AgentExecution delegated = execution(11L, 4L);
        when(roots.findByConversationIdAndParentExecutionIdIsNullOrderByIdAsc(CONVERSATION)).thenReturn(List.of(root));
        when(executions.findByRootExecutionIdIn(anyCollection())).thenReturn(List.of(root, delegated));

        assertThat(observer.midTurnJudgments(CONVERSATION)).isEmpty();
    }


    private static AgentExecution execution(Long id, Long agentId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.agentId()).thenReturn(agentId);
        return execution;
    }


    private static ExecutionEvent event(Long executionId, ExecutionEventType type, String detail) {
        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.executionId()).thenReturn(executionId);
        when(event.eventType()).thenReturn(type);
        when(event.detail()).thenReturn(detail);
        return event;
    }
}
