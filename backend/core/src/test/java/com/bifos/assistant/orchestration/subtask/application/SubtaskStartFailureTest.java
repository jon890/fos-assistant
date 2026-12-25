package com.bifos.assistant.orchestration.subtask.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SubtaskStartFailureTest {

    @ParameterizedTest
    @CsvSource({"NOT_SAVED,원문 저장 실패", "PREPARE,실행을 준비하지 못했다", "NO_ROW,실행 기록을 만들지 못했다"})
    @DisplayName("원문 저장 실패와 준비 중 예외, 실행 기록 생성 실패는 같은 상한을 거치고 마지막 실패 까닭을 남긴다")
    void routesTransientStartFailuresThroughRetry(String branch, String reason) {
        DelegatedSubtaskRepository rows = mock(DelegatedSubtaskRepository.class);
        Subtasks store = mock(Subtasks.class);
        AgentDelegationService delegations = mock(AgentDelegationService.class);
        DelegationRuns runs = mock(DelegationRuns.class);
        ChildExecutionRunner children = mock(ChildExecutionRunner.class);
        AgentService agents = mock(AgentService.class);
        ConversationRepository conversations = mock(ConversationRepository.class);
        AppUserRepository users = mock(AppUserRepository.class);
        AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
        WorkPlans plans = mock(WorkPlans.class);
        SentTextAttachments sentTexts = mock(SentTextAttachments.class);
        AttachmentService attachments = mock(AttachmentService.class);
        WorkViews views = mock(WorkViews.class);
        SubtaskTexts texts = mock(SubtaskTexts.class);
        SubtaskRunner runner = new SubtaskRunner(rows, store, delegations, mock(DelegationRunner.class), children, agents, conversations, mock(ChatMessageRepository.class), mock(), users, executions,
            mock(SubtaskExecutionRepository.class), mock(ExecutionOutputs.class), mock(ExecutionQuestions.class), texts,
            plans, sentTexts, attachments, views, mock(SubtaskWaits.class), mock(BrowserTurns.class), mock(DelegatedAsks.class), null, mock(UnattendedOrigins.class));
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(texts.task(row)).thenReturn("맡긴 일");
        Instant now = Instant.now();
        when(row.id()).thenReturn(1L);
        when(row.updatedAt()).thenReturn(now);
        when(row.status()).thenReturn(SubtaskStatus.RUNNING);
        when(row.conversationId()).thenReturn(2L);
        when(row.originExecutionId()).thenReturn(3L);
        when(row.agentId()).thenReturn(4L);
        when(rows.findById(1L)).thenReturn(Optional.of(row));
        when(conversations.findByIdAndUserIdAndDeletedAtIsNull(2L, 5L)).thenReturn(Optional.of(mock(Conversation.class)));
        when(users.findById(5L)).thenReturn(Optional.of(mock(AppUser.class)));
        when(executions.findById(3L)).thenReturn(Optional.of(mock(AgentExecution.class)));
        Agent agent = mock(Agent.class);
        when(agent.code()).thenReturn("worker");
        when(agents.findById(4L)).thenReturn(Optional.of(agent));
        when(children.startableAgent(any(), eq("worker"))).thenReturn(agent);
        when(delegations.runs()).thenReturn(runs);
        if ("NOT_SAVED".equals(branch)) {
            WorkPlan plan = mock(WorkPlan.class);
            when(row.plannedAt()).thenReturn(now);
            when(plans.read(row)).thenReturn(Optional.of(plan));
            when(plan.withUserMessage()).thenReturn(true);
            when(sentTexts.handOver(eq(5L), eq(2L), eq(3L), eq("worker"), any()))
                .thenReturn(SentTextHandover.rejected("NOT_SAVED", reason, "다시 한다"));
        } else if ("PREPARE".equals(branch)) {
            when(attachments.delegatedDocuments(any(), any(), any())).thenThrow(new IllegalStateException());
        }
        // 실행을 넘긴 대역이 실행 줄을 만들지 않으면 실행 기록 생성 실패 경로로 간다.
        doAnswer(call -> {
            call.<Consumer<DelegatedSubtask>>getArgument(3).accept(row);
            return null;
        }).when(store).failBeforeRun(eq(5L), eq(1L), eq(now), any());

        runner.runSubtask(5L, 1L);

        verify(views).recordStartFailure(row, reason);
    }
}
