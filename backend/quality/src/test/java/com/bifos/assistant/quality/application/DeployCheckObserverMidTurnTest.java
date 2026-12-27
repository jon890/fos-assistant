package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.browserguide.application.BrowserGuideReads;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.ConversationRootExecutions;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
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
        mock(WorkViews.class), mock(PlaybookExecutionReads.class), mock(BrowserGuideReads.class),
        mock(LoginJudgeExecutions.class));


    @Test
    @DisplayName("turn 루트 아래 판단 사건에서 의도와 실패 코드를 읽고, 깨진 기록은 판단 실패로 센다")
    void readsJudgeVerdictsUnderRoots() {
        AgentExecution root = execution(10L);
        AgentExecution delegated = execution(11L);
        AgentExecution judged = execution(12L);
        AgentExecution failed = execution(13L);
        AgentExecution broken = execution(14L);
        when(roots.findByConversationIdAndParentExecutionIdIsNullOrderByIdAsc(CONVERSATION)).thenReturn(List.of(root));
        when(executions.findByRootExecutionIdIn(anyCollection())).thenReturn(List.of(root, delegated, judged, failed, broken));
        List<ExecutionEvent> found = List.of(
            event("{\"pendingId\":3,\"intent\":\"stop\",\"failure\":null,\"elapsedMs\":800}"),
            event("{\"intent\":null,\"failure\":\"PROFILE_NOT_READY\"}"),
            event("깨진 기록"));
        when(events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(11L, 12L, 13L, 14L), ExecutionEventType.INTENT_JUDGED)).thenReturn(found);

        assertThat(observer.midTurnJudgments(CONVERSATION)).containsExactly(
            new MidTurnJudgment("stop", null), new MidTurnJudgment(null, "PROFILE_NOT_READY"), new MidTurnJudgment(null, "UNREADABLE"));
    }


    @Test
    @DisplayName("자식 실행이 없으면 사건을 읽지 않고 빈 목록이다")
    void emptyWithoutDescendants() {
        AgentExecution root = execution(10L);
        when(roots.findByConversationIdAndParentExecutionIdIsNullOrderByIdAsc(CONVERSATION)).thenReturn(List.of(root));
        when(executions.findByRootExecutionIdIn(anyCollection())).thenReturn(List.of(root));

        assertThat(observer.midTurnJudgments(CONVERSATION)).isEmpty();
        verifyNoInteractions(events);
    }


    private static AgentExecution execution(Long id) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        return execution;
    }


    private static ExecutionEvent event(String detail) {
        return ExecutionEvent.builder().eventType(ExecutionEventType.INTENT_JUDGED).detail(detail).build();
    }
}
