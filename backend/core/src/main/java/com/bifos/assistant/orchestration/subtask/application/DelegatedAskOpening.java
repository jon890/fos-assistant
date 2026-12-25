package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRow;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 맡은 실행의 질문을 올리고, 올린 질문의 알림을 만들고 닫는다.
 * 질문을 올릴 자격과 알림 정책이 바뀌면 여기를 고친다. 답을 적을 때의 알림 정리는 {@link DelegatedAskReplies} 가 답과 함께 한다.
 */
@Service
@RequiredArgsConstructor
public class DelegatedAskOpening {

    private final DelegatedAskRepository asks;
    private final DelegatedAsks stored;
    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConversationRepository conversations;
    private final AgentService agents;
    private final NotificationService notifications;
    private final UserExecutionLimiter limiter;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 멈춤 표시를 볼 때만 꺼낸다. 위임 서비스가 실행 기록을 거쳐 하위 작업 저장과 이 서비스에 닿아 생성자로 받으면 순환한다. */
    private final ObjectProvider<AgentDelegationService> delegations;
    private final CheckNotificationPolicy notificationPolicy;
    private final AskedWorkPromotion promotion;
    private final DeferredAskNotices deferredNotices;


    /** 같은 사용자 잠금의 한 트랜잭션에서 질문 자격을 확인하고 질문과 알림을 적는다. */
    public AskOutcome ask(Long userId, Long executionId, AskContent content) {
        return limiter.underUserLock(userId, () -> transactions.execute(status -> {
            AgentExecution execution = executions.findById(executionId).orElseThrow();
            Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
            if (!userId.equals(execution.userId()) || subtaskId == null && execution.delegationKey() == null) {
                return AskOutcome.NOT_DELEGATED;
            }
            if (!asks.findByIds(List.of(executionId)).isEmpty()) {
                return AskOutcome.ALREADY_ASKED;
            }
            DelegatedSubtask subtask = subtaskId == null ? null : subtasks.findById(subtaskId).orElse(null);
            DelegationRuns runs = delegations.getObject().runs();
            if (subtaskId != null && (subtask == null || subtask.status().terminal())
                || execution.status() != ExecutionStatus.RUNNING || runs.stopping(execution)) {
                return AskOutcome.STOPPING;
            }
            boolean childRunning = executions.findByParentExecutionIdInAndDelegationKeyIsNotNullOrderByIdAsc(List.of(executionId))
                .stream()
                .anyMatch(child -> child.status() == ExecutionStatus.RUNNING);
            if (childRunning) {
                return AskOutcome.CHILDREN_RUNNING;
            }
            if (subtaskId != null) {
                return open(executionId, content) ? AskOutcome.OPENED : AskOutcome.ALREADY_ASKED;
            }
            return promotion.open(execution, runs, () -> open(executionId, content));
        }));
    }


    /**
     * 그 실행에 질문을 올리고 알림을 만든다. 질문 저장과 알림 줄이 함께 되거나 함께 안 되도록 부르는 쪽의 트랜잭션에 참여한다.
     *
     * @return 올렸다. 이미 질문을 올린 실행이면 거짓
     * @throws IllegalArgumentException 카드로 그릴 수 없는 질문이다. {@link AskContent#problems} 가 까닭이다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean open(Long executionId, AskContent content) {
        List<String> problems = content.problems();
        if (!problems.isEmpty() || content.hasAnswers() || !content.savesShown()) {
            throw new IllegalArgumentException("ask is not drawable: " + problems);
        }
        AgentExecution execution = executions.findById(executionId).orElseThrow();
        Instant now = now();
        if (!stored.writeQuestion(execution.userId(), executionId, content, now)) {
            return false;
        }
        resolveReplaced(execution);
        notifyAsked(execution, content, now);
        return true;
    }


    /** 새 질문이 대신한 앞 질문의 알림을 읽음으로 바꾼다. */
    private void resolveReplaced(AgentExecution execution) {
        Long subtaskId = subtaskExecutions.findSubtaskId(execution.id());
        if (subtaskId == null) {
            return;
        }
        List<DelegatedAskRow> rows = asks.findBySubtask(subtaskId);
        rows.stream().filter(row -> DelegatedAsks.replaced(row, rows)).forEach(row -> deferredNotices.resolve(execution.userId(), row));
    }


    /**
     * 닫힌 질문의 알림을 읽음으로 바꾼다. 하위 작업이 끝 상태이면 답하지 않은 모든 질문, 고쳐 맡겨 다시 줄 섰으면 그 앞의 질문이다. 하위 작업을 옮긴 트랜잭션
     * 안에서 부르거나, 그만두기와 고치기의 정리가 트랜잭션 밖에서 부른다. 여러 번 불러도 같다.
     */
    @Transactional
    public void resolveClosed(Long userId, Long subtaskId) {
        DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
        if (subtask == null) {
            return;
        }
        asks.findBySubtask(subtaskId).stream()
            .filter(row -> row.getAnsweredAt() == null && (subtask.status().terminal() || DelegatedAsks.closedQuestion(row, subtask.queuedAt())))
            .forEach(row -> deferredNotices.resolve(userId, row));
    }


    private void notifyAsked(AgentExecution execution, AskContent content, Instant now) {
        if (execution.conversationId() == null || notificationPolicy.deferDelegatedQuestion(execution, now)) {
            return;
        }
        conversations.findById(execution.conversationId()).ifPresent(conversation -> {
            String title = agents.findById(execution.agentId()).map(Agent::name).orElse("맡은 에이전트");
            NoticeBody body = NoticeBody.model(content.questions().getFirst().title());
            NotificationTarget target = new NotificationTarget(NotificationTargetType.CONVERSATION, conversation.publicId());
            UUID source = DeferredAskNotices.individualSource(execution.id());
            if (notificationPolicy.sendsAfterQuiet(execution)) {
                // 저장한 바로 뒤에 조용한 시간이 시작돼도 이 질문의 푸시는 사라지지 않는다
                notifications.notifyAfterQuiet(execution.userId(), NotificationKind.DELEGATED_QUESTION, title, body, target, source);
            } else {
                notifications.notifyOnce(execution.userId(), NotificationKind.DELEGATED_QUESTION, title, body, target, source);
            }
            asks.markNotified(execution.id(), now);
        });
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
