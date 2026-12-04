package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 차례 정하기({@link SubtaskScheduler})가 고른 하위 작업의 한 번 시도를 가상 스레드에서 끝까지 돌린다(docs/features/agent/multi-task-card/design.md
 * 의 「차례 정하기」). 실행 줄이 생기면 그 끝은 {@link SubtaskScheduler#onDelegationFinished} 가 옮긴다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubtaskRunner {

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final AgentDelegationService delegations;
    private final ChildExecutionRunner children;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;


    /**
     * 하위 작업 하나를 끝까지 돌린다. 서버 전체 자리는 차례 정하기가 얻었고, 실행을 넘기면 실행 스레드가 돌려준다. 실행 줄이 생기면 그 끝은
     * {@link SubtaskScheduler#onDelegationFinished} 가 옮긴다.
     */
    void runSubtask(Long userId, Long subtaskId) {
        boolean handedOff = false;
        Instant startedAt = null;
        try {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.RUNNING) {
                return;
            }
            // 이 시도를 시작한 시각이다. 훑기가 새 시도를 시작했으면 아래 전이가 그 시도를 바꾸지 않는다.
            startedAt = subtask.updatedAt();
            Optional<Conversation> conversation = conversations.findByIdAndUserIdAndDeletedAtIsNull(subtask.conversationId(), userId);
            Optional<AppUser> owner = users.findById(userId);
            if (conversation.isEmpty() || owner.isEmpty()) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.STOPPED, startedAt);
                return;
            }
            CurrentUser user = new CurrentUser(
                owner.get().id(), owner.get().email(), owner.get().displayName(), owner.get().groupId(), owner.get().role());
            AgentExecution origin = subtask.originExecutionId() == null
                ? null
                : executions.findById(subtask.originExecutionId()).orElse(null);
            Agent agent = startableAgent(user, subtask.agentId());
            if (origin == null || agent == null) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
                return;
            }
            // 입력은 데이터베이스를 읽어 실패할 수 있다. 다 만든 뒤에만 서버 전체 자리를 실행 스레드에 넘긴다.
            String input = store.inputOf(subtask);
            Handoff handoff = new Handoff();
            handedOff = true;
            delegations.runs().run(
                user, conversation.get(), origin, agent, input, keyOf(subtask), false,
                new RunSession(subtask.runtimeSessionId(), subtask.correlationSessionId()),
                execution -> {
                    if (!store.attach(userId, subtaskId, execution.id(), subtask.updatedAt())) {
                        log.warn("하위 작업에 붙지 못한 실행을 제출 전에 멈춘다 subtaskId={} executionId={}", subtaskId, execution.id());
                        delegations.runs().markStopping(execution);
                    }
                },
                handoff);
            if (!handoff.rowCreated()) {
                afterNoRow(userId, subtaskId, startedAt, handoff.failure());
            }
        } catch (RuntimeException ex) {
            log.warn("하위 작업을 시작하지 못했다 subtaskId={}", subtaskId, ex);
            if (!handedOff && startedAt != null) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
            }
        } finally {
            if (!handedOff) {
                delegations.runs().release();
            }
        }
    }


    /** 실행 줄을 만들기 전에 끝났다. 사용자 한도에 닿았거나 같은 키가 먼저 있으면 다시 줄 서고, 그 밖은 실패다. */
    private void afterNoRow(Long userId, Long subtaskId, Instant startedAt, RuntimeException failure) {
        if (DelegationRuns.isUserBusy(failure) || failure instanceof DataIntegrityViolationException) {
            store.requeue(userId, subtaskId, startedAt);
        } else {
            store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
        }
    }


    /** 맡은 에이전트를 요청자가 지금도 쓸 수 있으면 그 에이전트다. 지워졌거나 꺼졌으면 null 이다. */
    private Agent startableAgent(CurrentUser user, Long agentId) {
        try {
            return agents.findById(agentId).map(agent -> children.startableAgent(user, agent.code())).orElse(null);
        } catch (ApiException ex) {
            log.info("하위 작업의 에이전트를 쓸 수 없다 agentId={} code={}", agentId, ex.code());
            return null;
        }
    }



    /**
     * 이번 시도의 위임 키다. {@code DelegationKey} 가 64자리 16진수만 받아 {@code subtask:<번호>:<시작 시각>} 의 SHA-256 을 쓴다. 시작 시각은
     * 줄을 {@code RUNNING} 으로 바꾼 {@code updated_at} 이라 시도마다 다르다.
     */
    static DelegationKey keyOf(DelegatedSubtask subtask) {
        Instant startedAt = subtask.updatedAt();
        long micros = startedAt.getEpochSecond() * 1_000_000L + startedAt.getNano() / 1_000L;
        return new DelegationKey(Sha256.hex("subtask:" + subtask.id() + ":" + micros));
    }
}
