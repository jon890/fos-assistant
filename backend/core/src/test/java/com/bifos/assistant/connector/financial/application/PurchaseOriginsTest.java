package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.plan.application.WorkPlans;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PurchaseOriginsTest {
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AgentRepository agents = mock(AgentRepository.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final DelegatedSubtaskRepository tasks = mock(DelegatedSubtaskRepository.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final WorkPlans plans = mock(WorkPlans.class);
    private final PurchaseRequests requests = mock(PurchaseRequests.class);
    private final PurchaseOrigins origins = new PurchaseOrigins(executions, users, agents, conversations, messages, tasks, checks, plans, requests);
    private final AppUser user = mock(AppUser.class);
    private AgentExecution root;


    @BeforeEach
    void setUp() {
        root = run(1L);
        when(root.questionMessageId()).thenReturn(5L);
        when(messages.findById(5L)).thenReturn(Optional.of(ChatMessage.fromUser(3L, 2L, "주문", Instant.EPOCH)));
        when(users.findById(2L)).thenReturn(Optional.of(user));
        var agent = mock(Agent.class);
        when(agent.ownerUserId()).thenReturn(2L);
        when(agent.enabled()).thenReturn(true);
        when(agent.hermesProfile()).thenReturn("test");
        when(agents.findById(4L)).thenReturn(Optional.of(agent));
        when(conversations.findByIdAndUserIdAndDeletedAtIsNull(3L, 2L)).thenReturn(Optional.of(Conversation.startedBy(2L, "대화", 4L, Instant.EPOCH)));
    }


    private AgentExecution run(Long id) {
        var run = mock(AgentExecution.class);
        when(run.id()).thenReturn(id);
        when(run.parentExecutionId()).thenReturn(null);
        when(run.subtaskId()).thenReturn(null);
        when(run.treeRootId()).thenReturn(1L);
        when(run.userId()).thenReturn(2L);
        when(run.conversationId()).thenReturn(3L);
        when(run.agentId()).thenReturn(4L);
        when(run.profileName()).thenReturn("test");
        when(executions.findById(id)).thenReturn(Optional.of(run));
        return run;
    }


    @Test
    @DisplayName("예약과 먼저 살펴보기, 매일 깨우기, 평가 사용자는 사람의 질문이 있어도 구매하지 못한다")
    void refusesBackgroundAndEvaluation() {
        assertThat(origins.allows(2L, 1L, 3L)).isTrue();
        when(root.unattended()).thenReturn(true);
        assertThat(origins.allows(2L, 1L, 3L)).isFalse();
        when(root.unattended()).thenReturn(false);
        when(checks.isCheckTree(root)).thenReturn(true);
        assertThat(origins.allows(2L, 1L, 3L)).isFalse();
        when(checks.isCheckTree(root)).thenReturn(false);
        when(user.evaluation()).thenReturn(true);
        assertThat(origins.allows(2L, 1L, 3L)).isFalse();
    }


    @Test
    @DisplayName("부모가 없거나 순환하거나 다른 대화의 질문을 연결한 실행은 거절한다")
    void requiresWholeChain() {
        var child = run(6L);
        when(child.parentExecutionId()).thenReturn(8L, 6L, 1L);
        assertThat(origins.allows(2L, 6L, 3L)).isFalse();
        assertThat(origins.allows(2L, 6L, 3L)).isFalse();
        when(messages.findById(5L)).thenReturn(Optional.of(ChatMessage.fromUser(9L, 2L, "주문", Instant.EPOCH)));
        assertThat(origins.allows(2L, 6L, 3L)).isFalse();
    }


    @Test
    @DisplayName("구매로 표시해 시작한 계획의 현재 하위 작업만 구매를 준비하고, 구매 표시가 없는 계획은 사람이 시작했어도 거절한다")
    void requiresActivePlanAndCurrentAttempt() {
        var child = run(6L);
        when(child.parentExecutionId()).thenReturn(1L);
        when(child.subtaskId()).thenReturn(7L);
        var task = mock(DelegatedSubtask.class);
        when(tasks.findById(7L)).thenReturn(Optional.of(task));
        when(task.userId()).thenReturn(2L);
        when(task.conversationId()).thenReturn(3L);
        when(task.agentId()).thenReturn(4L);
        when(task.currentExecutionId()).thenReturn(6L);
        when(task.originExecutionId()).thenReturn(1L);
        when(task.status()).thenReturn(SubtaskStatus.RUNNING);
        assertThat(origins.startedPlan(6L)).isFalse();
        when(task.plannedAt()).thenReturn(Instant.EPOCH);
        when(task.queuedAt()).thenReturn(Instant.EPOCH.plusSeconds(2));
        assertThat(origins.allows(2L, 6L, 3L)).isFalse();
        when(task.startRequestedAt()).thenReturn(Instant.EPOCH.plusSeconds(1));
        assertThat(origins.allows(2L, 6L, 3L)).isTrue();
        assertThat(origins.startedPlan(6L)).isFalse();
        WorkPlan draft = WorkPlan.of(List.of(), List.of(), List.of(), false);
        when(plans.read(task)).thenReturn(Optional.of(draft.withStart(null, null, false)));
        assertThat(origins.startedPlan(6L)).isFalse();
        when(plans.read(task)).thenReturn(Optional.of(draft.withStart(null, null, true)));
        assertThat(origins.startedPlan(6L)).as("일반 계획의 조건 입력은 구매 준비 동의가 아니다").isFalse();
        when(plans.read(task)).thenReturn(Optional.of(draft.withPurchasePreparation().withStart(null, null, true)));
        assertThat(origins.startedPlan(6L)).isTrue();
        when(plans.read(task)).thenReturn(Optional.of(draft.withPurchasePreparation().withStart(null, null, false)));
        assertThat(origins.startedPlan(6L)).as("서버가 바로 시작한 이전 방식의 구매 계획도 주문서까지 준비한다").isTrue();
        when(requests.usesChoice(child)).thenReturn(true);
        assertThat(origins.startedPlan(6L)).as("마지막 선택으로 접수한 구매에는 이전 계획의 권한을 주지 않는다").isFalse();
        when(requests.usesChoice(child)).thenReturn(false);
        when(plans.read(task)).thenReturn(Optional.of(new WorkPlan(WorkPlan.VERSION, List.of(), List.of(), List.of(), false, null, false, null, null, null)));
        assertThat(origins.startedPlan(6L)).as("기존 데이터의 시작 요청은 사람이 눌러 생겼다").isTrue();
        when(task.currentExecutionId()).thenReturn(8L);
        assertThat(origins.startedPlan(6L)).isFalse();
        assertThat(origins.allows(2L, 6L, 3L)).isFalse();
    }
}
