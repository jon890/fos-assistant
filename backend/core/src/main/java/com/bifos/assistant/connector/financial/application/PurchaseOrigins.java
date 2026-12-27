package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 구매 권한을 쓸 때마다 저장된 실행에서 사람의 질문까지 거슬러 올라간다. */
@Component
@RequiredArgsConstructor
public class PurchaseOrigins {
    private final AgentExecutionRepository executions;
    private final AppUserRepository users;
    private final AgentRepository agents;
    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final DelegatedSubtaskRepository tasks;
    private final ProactiveCheckGuard checks;
    private final WorkPlans plans;
    private final PurchaseRequests purchaseRequests;


    public boolean allows(Long userId, Long executionId, Long conversationId) {
        return allows(userId, executionId, conversationId, null);
    }


    /** 이전 방식으로 접수한 사람 대화의 구매 계획에서 시작한 현재 시도만 고른다. 마지막 선택 방식은 그 카드의 권한을 쓴다. */
    public boolean startedPlan(Long executionId) {
        return executions.findById(executionId).filter(run -> !purchaseRequests.usesChoice(run))
            .map(AgentExecution::subtaskId).flatMap(tasks::findById)
            .filter(task -> executionId.equals(task.currentExecutionId()) && task.plannedAt() != null && started(task))
            .flatMap(plans::read).filter(WorkPlan::allowsLegacyPurchasePreparation).isPresent();
    }


    /** 구매로 등록한 질문에서 갈라진 실행이거나 구매를 맡은 하위 작업의 실행인가. 뿌리를 찾지 못하면 결제 경계를 지키려고 그렇다고 본다. */
    public boolean registered(AgentExecution run) {
        var root = executions.findById(run.treeRootId());
        return root.isEmpty() || root.get().purchaseRegistered()
            || run.subtaskId() != null && tasks.findById(run.subtaskId()).filter(this::purchase).isPresent();
    }


    /** 구매를 맡은 하위 작업의 결과를 받은 답의 실행인가. */
    public boolean received(AgentExecution run) {
        return tasks.findReceivedBy(run.treeRootId()).stream().anyMatch(this::purchase);
    }


    /** 같은 대화에서 그 사이에 움직인 구매가 있는가. */
    public boolean workedBetween(AgentExecution run, Instant from, Instant until) {
        return run.conversationId() != null && from.isBefore(until)
            && tasks.findUpdatedBetween(run.userId(), run.conversationId(), from, until).stream().anyMatch(this::purchase);
    }


    /** 외부 화면을 먼저 읽어 등록하지 못한 구매 계획도 구매로 본다. */
    private boolean purchase(DelegatedSubtask task) {
        return task.purchaseScope() != null
            || task.plannedAt() != null && plans.read(task).filter(WorkPlan::allowsLegacyPurchasePreparation).isPresent();
    }


    /** 판매처를 고른 뒤 다시 시작한 같은 작업에서만 앞 시도의 카드를 이어 쓴다. */
    public boolean allowsOffer(Long userId, Long executionId, Long conversationId, Long callerId) {
        if (!allows(userId, callerId, conversationId)) {
            return false;
        }
        Long task = executions.findById(callerId).map(AgentExecution::subtaskId).orElse(null);
        return allows(userId, executionId, conversationId, task);
    }


    private boolean allows(Long userId, Long executionId, Long conversationId, Long resumedTask) {
        if (userId == null || executionId == null || conversationId == null
            || users.findById(userId).filter(user -> !user.evaluation()).isEmpty()) {
            return false;
        }
        var conversation = conversations.findByIdAndUserIdAndDeletedAtIsNull(conversationId, userId);
        if (conversation.isEmpty() || conversation.get().purpose().isCheck()) {
            return false;
        }
        var visited = new HashSet<Long>();
        Long root = null;
        Long current = executionId;
        while (current != null && visited.add(current)) {
            AgentExecution run = executions.findById(current).orElse(null);
            if (run == null || !userId.equals(run.userId()) || !conversationId.equals(run.conversationId())
                || run.agentId() == null || run.unattended() || run.status() == ExecutionStatus.CANCELLED
                || checks.isCheckTree(run) || root != null && !root.equals(run.treeRootId())
                || agents.findById(run.agentId()).filter(agent -> agent.enabled() && agent.deletedAt() == null
                    && userId.equals(agent.ownerUserId()) && agent.hermesProfile().equals(run.profileName())).isEmpty()) {
                return false;
            }
            root = run.treeRootId();
            if (run.subtaskId() != null && !currentTask(run, resumedTask)) {
                return false;
            }
            current = run.parentExecutionId();
            if (current == null) {
                // 부모 없는 위임은 첫 실행에만 질문을 직접 연결한다. 이후 시도는 같은 작업에 저장한 질문을 쓴다.
                Long question = run.questionMessageId();
                if (question == null && run.subtaskId() != null) {
                    question = tasks.findById(run.subtaskId()).orElseThrow().questionMessageId();
                }
                return run.id().equals(root) && question != null
                    && (run.subtaskId() != null || Objects.equals(run.agentId(), conversation.get().agentId()))
                    && messages.findById(question).filter(message -> message.role() == MessageRole.USER
                        && userId.equals(message.senderUserId()) && conversationId.equals(message.conversationId())).isPresent();
            }
        }
        return false;
    }


    private boolean currentTask(AgentExecution run, Long resumedTask) {
        var task = tasks.findById(run.subtaskId()).orElse(null);
        if (task == null || !run.userId().equals(task.userId()) || !run.conversationId().equals(task.conversationId())
            || task.currentExecutionId() == null || task.workStoppedAt() != null || task.workFinishedAt() != null
            || task.status() != SubtaskStatus.RUNNING && task.status() != SubtaskStatus.PAUSED) {
            return false;
        }
        if (!run.id().equals(task.currentExecutionId()) && !(run.subtaskId().equals(resumedTask) && run.status() == ExecutionStatus.SUCCEEDED
            && run.agentId().equals(task.agentId()) && Objects.equals(task.originExecutionId(), run.parentExecutionId()))) {
            // 같은 하위 작업에서 다시 맡긴 실행은 부모를 따라 현재 실행까지 이어져야 한다.
            return run.parentExecutionId() != null && executions.findById(run.parentExecutionId())
                .filter(parent -> run.subtaskId().equals(parent.subtaskId())).isPresent();
        }
        if (!run.agentId().equals(task.agentId()) || !Objects.equals(task.originExecutionId(), run.parentExecutionId())) {
            return false;
        }
        return task.plannedAt() == null || started(task);
    }


    private static boolean started(DelegatedSubtask task) {
        return task.startRequestedAt() != null
            && task.queuedAt() != null && !task.startRequestedAt().isBefore(task.plannedAt()) && !task.queuedAt().isBefore(task.startRequestedAt());
    }
}
