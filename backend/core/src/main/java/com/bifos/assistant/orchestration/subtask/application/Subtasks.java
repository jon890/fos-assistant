package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.purge.application.port.ConversationSubtaskPurge;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkFinished;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 하위 작업 줄을 저장하고 상태를 옮긴다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」, 「하위 작업의 상태」).
 *
 * <p>전이는 사용자 잠금({@link UserExecutionLimiter#underUserLock}) 안의 트랜잭션 하나로 하고 잠금을 놓기 전에 커밋한다. 그래야 같은 잠금에서 세는
 * 4자리({@link SubtaskSlots})와 손자의 한도 판정이 바뀐 줄을 본다. 갱신은 지금 상태와 시도를 조건으로 건다(rule-68). 끝 상태로 바꾼 쪽이 뒤 줄 정리와
 * 일의 마무리를 같은 잠금에서 해, 4자리가 차 있어도 일이 끝난다. 마무리한 쪽이 {@link WorkFinished} 를 내고 결과 답은 커밋 뒤에 열린다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class Subtasks implements SubtaskSlots, ConversationSubtaskPurge {

    /** {@code runtime_session_id} 칸의 길이다. */
    private static final int RUNTIME_SESSION_MAX = 128;

    private final DelegatedSubtaskRepository subtasks;
    private final PurchaseRequests purchases;
    private final SubtaskTexts texts;
    private final WorkViews views;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final UserExecutionLimiter limiter;
    private final LiveProperties<DelegationProperties> properties;
    private final TransactionTemplate transactions;
    private final SubtaskWaits waits;
    private final DelegatedAskResumes resumes;
    private final DelegatedAskOpening askOpening;
    private final ApplicationEventPublisher events;
    private final BrowserTurns browserTurns;
    private final Clock clock;


    /** 일 하나를 저장한다. 차례 정하기는 {@link SubtaskScheduler#create} 가 한다. */
    public Long save(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, String workTitle) {
        WorkStepOrder.requireOrdered(steps);
        try {
            return transactions.execute(status -> insert(
                userId, conversationId, originExecutionId, questionMessageId, createKey, steps, workTitle, now()));
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 일이 먼저 저장됐다 userId={}", userId);
            return subtasks.findByCreateKey(keyOf(createKey, 0)).map(DelegatedSubtask::workId).orElseThrow(() -> ex);
        }
    }


    /** 그 요청이 저장하거나 고친 하위 작업 번호다. 새 줄은 만든 키, 고친 줄은 고친 키의 순번 순이다. */
    public List<Long> savedIds(String createKey, Long workId) {
        Map<Integer, Long> byPosition = new TreeMap<>();
        String prefix = createKey + ":";
        for (DelegatedSubtask row : subtasks.findByWorkIdOrderBySeqAsc(workId)) {
            List<String> keys = new ArrayList<>(row.editKeys());
            keys.add(row.createKey());
            for (String key : keys) {
                if (key != null && key.startsWith(prefix) && key.substring(prefix.length()).chars().allMatch(Character::isDigit)) {
                    byPosition.put(Integer.parseInt(key.substring(prefix.length())), row.id());
                }
            }
        }
        return List.copyOf(byPosition.values());
    }


    /** 압축으로 Hermes 가 다른 session 을 돌려주면 이 하위 작업이 다음에 보낼 session 을 바꾼다. 상관 session 은 두고, 다른 쪽이 먼저 바꿨으면 두지 않는다. */
    void replaceRuntimeSession(Long subtaskId, String previous, String next) {
        if (next == null || next.isBlank() || next.equals(previous) || next.length() > RUNTIME_SESSION_MAX) {
            return;
        }
        transactions.executeWithoutResult(status -> subtasks.replaceRuntimeSession(subtaskId, previous, next));
    }


    /** 줄의 이름이다. 암호문이면 풀고 풀지 못하면 대신 보일 글이다. */
    public String name(DelegatedSubtask subtask) {
        return texts.name(subtask);
    }


    @Override
    public boolean full(Long userId, Long subtaskId) {
        if (subtaskId != null && subtaskExecutions.countRunning(subtaskId) == 0
            && subtasks.findById(subtaskId).filter(row -> row.status() == SubtaskStatus.RUNNING).isPresent()) {
            return false;
        }
        return used(userId) >= max();
    }


    /** 이름과 지시가 사용자의 글이라 대화를 정리할 때 그 대화의 줄을 지운다. 실행 기록은 실행 줄이 따로 남긴다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteSubtasks(Long conversationId) {
        subtasks.deleteByConversation(conversationId);
    }


    /** 그 사용자의 하위 작업이 지금 쓰는 자리 수다. 사용자 잠금 안에서 부른다. */
    long used(Long userId) {
        return subtasks.countRunningSlots(userId);
    }


    int max() {
        return properties.current().maxRunningSubtasks();
    }


    /**
     * 하위 작업의 실행 줄이 생긴 직후 부른다. 그 시도가 아직 {@code RUNNING} 이면 지금 실행과 실행 줄의 하위 작업을 한 트랜잭션에서 적는다.
     *
     * @param startedAt 그 시도를 시작할 때 줄에 적힌 {@code updated_at}
     * @return 적었다. 거짓이면 그 사이 줄이 다시 줄 섰거나(새 시도도 같다) 그만뒀거나 적다 실패한 것이라 부르는 쪽이 방금 만든 실행을 멈춘다.
     * 멈추지 않으면 다시 시작한 시도와 두 번 돈다
     */
    boolean attach(Long userId, Long subtaskId, Long executionId, Instant startedAt) {
        // 훑기의 오래된 줄 되살리기와 같은 사용자 잠금에서 한다. 따로 하면 붙인 직후 훑기가 줄을 되돌려 두 시도가 함께 돈다.
        try {
            return Boolean.TRUE.equals(locked(userId, now -> {
                if (subtasks.attachExecution(subtaskId, executionId, startedAt) == 0) {
                    return false;
                }
                subtaskExecutions.assign(executionId, subtaskId);
                resumes.carryAnswers(subtaskId, executionId, startedAt, now);
                return true;
            }));
        } catch (RuntimeException ex) {
            // 붙이지 못한 실행은 부르는 쪽이 제출 전에 멈춰 CANCELLED 로 닫는다. RUNNING 으로 남아 사용자 자리를 쥐지 않는다.
            log.warn("하위 작업에 실행을 붙이지 못했다 subtaskId={} executionId={}", subtaskId, executionId, ex);
            return false;
        }
    }


    /**
     * 실행이 끝난 하위 작업을 옮긴다. 그 하위 작업에 딸린 실행(안에서 맡긴 실행 포함)이 아직 돌면 바꾸지 않는다. 마지막 실행이 끝날 때 다시 불린다.
     *
     * <p>지금 실행이 이번 시도의 것({@code updated_at} 뒤에 시작함)일 때만 그 끝으로 옮긴다. 이번 시도의 실행이 아직 없고
     * {@code staleBefore} 보다 오래 {@code RUNNING} 이면 시작하다 서버가 내려간 것으로 보고 다시 줄 세운다.
     *
     * @param staleBefore 훑기가 준다. null 이면 오래된 줄을 되돌리지 않는다
     * @return Hermes 가 바빠 다시 줄 세웠다. 부르는 쪽은 이때 차례 정하기를 다시 부르지 않는다(설계 DECISION15)
     */
    boolean settleRunning(Long userId, Long subtaskId, Instant staleBefore) {
        return Boolean.TRUE.equals(locked(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.RUNNING || subtaskExecutions.countRunning(subtaskId) > 0) {
                return false;
            }
            AgentExecution current = subtask.currentExecutionId() == null
                ? null
                : executions.findById(subtask.currentExecutionId()).orElse(null);
            boolean thisAttempt = current != null && !current.startedAt().isBefore(subtask.updatedAt());
            if (!thisAttempt) {
                if (staleBefore != null && subtask.updatedAt().isBefore(staleBefore)) {
                    log.warn("시작하고 실행 줄이 생기지 않은 하위 작업을 다시 줄 세운다 subtaskId={}", subtaskId);
                    subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                }
                return false;
            }
            boolean busy = current.status() == ExecutionStatus.FAILED && ErrorCode.HERMES_BUSY.name().equals(current.errorCode());
            boolean grandchildResume = !views.ownRun(current, subtask);
            switch (current.status()) {
                case SUCCEEDED -> {
                    if (subtask.promoted() && !grandchildResume) {
                        replaceRuntimeSession(subtaskId, subtask.runtimeSessionId(), current.runtimeSessionId());
                    }
                    // 사람 손(넘기기, 승인, 맡은 실행의 질문)을 기다리면 멈추고, 실행이 끝나기 전에 사람이 끝낸 기다림이 있으면 그 결과로 바로 다시 실행한다(설계 「멈춤과 조용한 이어 가기」).
                    // 손자 이어 가기가 끝났거나 답을 받고 아직 이어 가지 않은 손자 질문이 있으면 끝내지 않고 다음 시도(남은 손자나 부모)로 다시 줄 선다
                    // (docs/features/agent/delegated-ask/design.md 의 「손자의 질문」).
                    String turnKey = BrowserTurnKeys.subtask(subtaskId);
                    boolean turnBlocked = browserTurns.blocked(userId, turnKey);
                    if (turnBlocked && !grandchildResume) {
                        // 화면을 만지지 못한 실행이다. 기다림을 읽기 전에 적어, 시킨 화면 일을 마친 실행으로 세지 않게 한다
                        subtaskExecutions.markBrowserWait(current.id(), now);
                    }
                    SubtaskWaitState state = resumes.merge(subtask, current.startedAt(), waits.of(subtaskId, current.startedAt()));
                    if (state.blocked()) {
                        subtasks.pause(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    if (turnBlocked) {
                        // 브라우저 차례에 막힌 뒤 통과한 호출이 없다. 막는 글을 결과로 쓰지 않고 차례를 기다린다. 마무리하는 사이 차례가 왔으면 바로 다시 줄 선다
                        if (subtasks.waitBrowser(subtaskId, subtask.updatedAt(), now) == 1 && grandchildResume) {
                            subtaskExecutions.markBrowserWait(current.id(), now);
                        }
                        if (browserTurns.usable(userId, turnKey)) {
                            subtasks.resumeBrowserWait(subtaskId, now);
                        }
                        return false;
                    }
                    if (state.resumable() || grandchildResume || resumes.nextGrandchild(subtask).isPresent()) {
                        subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    // 실행이 답을 돌려줘도 맡은 목표를 이루지 못할 수 있다. 이어 가기 전의 보고는 쓰지 않는다. 상한 안이면 까닭을 주고 다시 한다.
                    if (views.report(subtask).filter(report -> current.id().equals(report.executionId()))
                        .filter(report -> Boolean.FALSE.equals(report.achieved())).isPresent()) {
                        if (retryOrFail(userId, subtask, now)) {
                            return false;
                        }
                    } else {
                        subtasks.succeed(subtaskId, current.id(), now);
                        // 고르기 카드로 이어 가 끝난 일에는 답하지 않은 질문이 남을 수 있다
                        askOpening.resolveClosed(userId, subtaskId);
                    }
                }
                case FAILED -> {
                    if (busy) {
                        // Hermes 의 동시 실행 상한에 닿은 것은 실패가 아니다. 앞에 다시 줄 선다(설계 DECISION15).
                        return subtasks.requeue(subtaskId, subtask.updatedAt(), now) == 1;
                    }
                    // 본인 실행의 실패는 열린 승인과 넘기기만 기다린다. 손자 이어 가기는 부모의 질문도 함께 기다린다.
                    askOpening.resolveClosed(userId, subtaskId);
                    SubtaskWaitState state = waits.of(subtaskId, current.startedAt());
                    if (grandchildResume ? resumes.merge(subtask, current.startedAt(), state).blocked() : state.blocked()) {
                        // 실행이 실패해도 열린 승인이 남는다. 새 승인을 만들지 않고 원래 카드의 결과를 기다린다.
                        subtasks.pause(subtaskId, subtask.updatedAt(), now);
                        return false;
                    } else if (grandchildResume) {
                        // 손자 이어 가기의 실패는 하위 작업의 실패가 아니다. 부모가 다음 시도에서 실패를 입력으로 받는다.
                        subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                        return false;
                    } else if (retryOrFail(userId, subtask, now)) {
                        return false;
                    }
                }
                case CANCELLED -> {
                    subtasks.end(subtaskId, SubtaskStatus.RUNNING, SubtaskStatus.STOPPED, subtask.updatedAt(), now);
                    askOpening.resolveClosed(userId, subtaskId);
                }
                case RUNNING -> {
                    return false;
                }
            }
            settleWorkLocked(subtask.workId(), now);
            return false;
        }));
    }


    /**
     * 실패했거나 목표를 이루지 못한 시도를 상한 안에서 다시 줄 세우고, 아니면 실패로 끝낸다(설계 「실패한 하위 작업 다시 하기」). 다음 시도는 같은 session 에
     * 앞 시도가 못 한 까닭을 받는다({@link WorkViews#failureOf}). 승인 거절과 만료, 구매 고르기나 승인 카드 취소, 가격 변경 거절, 실행한 금융 동작은 다시 하지 않는다(설계 DECISION6). 사이트가 막아 멈췄다고 보고한 시도도 다시 하지 않는다.
     * 사용자 잠금 안에서 부른다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    private boolean retryOrFail(Long userId, DelegatedSubtask subtask, Instant now) {
        int max = properties.current().subtaskMaxRetries();
        if (max > 0 && !views.siteBlocked(subtask) && waits.noRetryReason(subtask.id(), subtask.queuedAt()).isEmpty()
            && subtasks.retry(subtask.id(), subtask.updatedAt(), now, max) == 1) {
            log.info("실패한 하위 작업을 까닭과 함께 다시 줄 세운다 subtaskId={} retry={}", subtask.id(), subtask.retryCount() + 1);
            return true;
        }
        subtasks.end(subtask.id(), SubtaskStatus.RUNNING, SubtaskStatus.FAILED, subtask.updatedAt(), now);
        askOpening.resolveClosed(userId, subtask.id());
        return false;
    }


    /**
     * 멈춘 하위 작업의 기다림이 모두 끝났으면 앞에 다시 줄 세운다. 실행 중이거나 이미 다시 줄 선 줄은 바꾸지 않는다. 그 실행의 끝은 실행 끝의 전이가 판정한다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    boolean resumeIfReady(Long userId, Long subtaskId) {
        return Boolean.TRUE.equals(locked(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            Instant since = subtask == null ? null : resumeSince(subtask);
            if (subtask == null || subtask.status() != SubtaskStatus.PAUSED || resumes.merge(subtask, since, waits.of(subtaskId, since)).blocked()) {
                return false;
            }
            return subtasks.resumePaused(subtaskId, now) == 1;
        }));
    }


    /**
     * 브라우저 차례가 온 하위 작업을 앞에 다시 줄 세운다. 브라우저 대기가 아니면 바꾸지 않는다. 아직 실행 중이면 실행 끝의 전이가 차례를 본다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    boolean resumeBrowserWait(Long userId, Long subtaskId) {
        return Boolean.TRUE.equals(locked(userId, now -> subtasks.resumeBrowserWait(subtaskId, now) == 1));
    }


    /**
     * 다시 실행의 기준 시각이다. 사람 손을 기다렸으면 마지막으로 끝난 실행, 그 밖에는 마지막 성공 실행이 시작한 시각이다. 없으면 null 이다. 사람의 고침으로 줄을 다시 줄 세운 뒤({@code queued_at}
     * 뒤)의 실행만 본다. 그 앞의 실행은 옛 지시의 것이라 새 지시는 처음 시작처럼 보낸다.
     */
    Instant resumeSince(DelegatedSubtask subtask) {
        // 첫 실행이 승인 대기 중 실패했어도 카드의 답을 이어 받아야 한다.
        AgentExecution last = subtask.movedAt() == null || subtask.movedAt().isBefore(subtask.queuedAt()) ? subtaskExecutions.findLastSucceededOwn(subtask.id())
            : subtaskExecutions.findLastEndedOwn(subtask.id());
        return last == null || last.startedAt().isBefore(subtask.queuedAt()) ? null : last.startedAt();
    }


    /**
     * 그 일의 줄을 그만둔다. 끝나지 않은 줄만 바꾸고 일의 마무리를 본다. 넘기기와 승인 정리, 실행 멈춤은 부르는 쪽이 잠금 밖에서 한다.
     *
     * @param whole 일 전체를 그만둔다. 일의 모든 줄에 그만둔 시각을 적는다
     * @param continueDependents 그만둔 줄 뒤에 이어지는 줄이 그 줄을 끝난 앞 작업으로 보고 시작한다({@link SubtaskStatus#forDependents})
     * @return 이 호출이 그만둔 줄과, 그 가운데 실행 중이던 줄의 지금 실행 번호
     */
    public StoppedSubtasks stop(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole, boolean continueDependents) {
        return locked(userId, now -> stopLocked(userId, workId, subtaskIds, whole, continueDependents, now));
    }


    /** 호출자가 locked 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public StoppedSubtasks stopLocked(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole, boolean continueDependents, Instant now) {
        if (waits.lockForStop(userId, subtaskIds)) {
            return StoppedSubtasks.APPROVED_RUNNING;
        }
        Map<Long, DelegatedSubtask> before = subtasks.findByWorkIdOrderBySeqAsc(workId).stream()
            .collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
        if (before.values().stream().anyMatch(row -> row.status() == SubtaskStatus.PLANNED)) {
            // 시작하지 않은 계획은 줄 하나만 그만두지 않고 계획 전체를 접는다(docs/features/agent/plan-preview/design.md 의 「접기」)
            return new StoppedSubtasks(subtasks.foldPlan(workId, now) > 0 ? List.copyOf(before.keySet()) : List.of(), List.of(), false);
        }
        List<Long> stopped = new ArrayList<>();
        List<Long> runningExecutions = new ArrayList<>();
        for (Long id : subtaskIds) {
            DelegatedSubtask row = before.get(id);
            if (row == null || subtasks.stopOpen(id, continueDependents, now) == 0) {
                continue;
            }
            stopped.add(id);
            askOpening.resolveClosed(userId, id);
            if (row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null) {
                runningExecutions.add(row.currentExecutionId());
            }
        }
        if (whole && !stopped.isEmpty()) {
            subtasks.markWorkStopped(workId, now);
        }
        settleWorkLocked(workId, now);
        return new StoppedSubtasks(stopped, runningExecutions, false);
    }


    /** 기한이 지난 계획을 고치기와 같은 사용자 잠금 안에서 접는다(docs/features/agent/plan-preview/design.md 의 「기한」). */
    void expirePlans(Long userId) {
        locked(userId, now -> subtasks.expirePlans(userId, now.minus(WorkPlan.TTL), now));
    }


    /** 시작하지 못한 하위 작업을 앞에 다시 줄 세운다. 사용자 한도나 Hermes 가 바빠 실행을 시작하지 못했을 때다. */
    void requeue(Long userId, Long subtaskId, Instant startedAt) {
        locked(userId, now -> subtasks.requeue(subtaskId, startedAt, now));
    }


    /** 서버 전체 자리를 얻지 못했거나 스레드를 띄우지 못해 시작하려던 줄을 되돌린다. */
    void unstart(Long userId, Long subtaskId) {
        locked(userId, now -> subtasks.unstart(subtaskId, now));
    }


    /** 실행 줄을 만들기 전에 끝난 하위 작업을 끝 상태로 바꾸고 일을 정리한다. 대화가 지워졌으면 그만둠, 에이전트를 쓸 수 없으면 실패다. */
    void endBeforeRun(Long userId, Long subtaskId, SubtaskStatus to, Instant startedAt) {
        endBeforeRun(userId, subtaskId, to, startedAt, ignored -> {
        });
    }


    /**
     * 실행 줄을 만들기 전에 잠깐의 오류로 실패한 시도다. 상한 안이면 다시 줄 세워 다음 훑기가 시작하고, 아니면 실패로 끝낸다(설계 「실패한 하위 작업 다시
     * 하기」). 맡을 에이전트가 없어졌을 때처럼 다시 해도 같은 실패는 {@link #endBeforeRun} 으로 바로 끝낸다.
     *
     * @param onFailed 실패로 끝냈을 때만 부른다
     */
    void failBeforeRun(Long userId, Long subtaskId, Instant startedAt, Consumer<DelegatedSubtask> onFailed) {
        int max = properties.current().subtaskMaxRetries();
        Boolean retried = locked(userId, now -> {
            DelegatedSubtask row = subtasks.findById(subtaskId).orElseThrow();
            return max > 0 && waits.noRetryReason(subtaskId, row.queuedAt()).isEmpty() && subtasks.retry(subtaskId, startedAt, now, max) == 1;
        });
        if (Boolean.TRUE.equals(retried)) {
            log.info("시작하지 못한 하위 작업을 다시 줄 세운다 subtaskId={}", subtaskId);
            return;
        }
        endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt, onFailed);
    }


    void endBeforeRun(Long userId, Long subtaskId, SubtaskStatus to, Instant startedAt, Consumer<DelegatedSubtask> onEnded) {
        locked(userId, now -> {
            if (subtasks.end(subtaskId, SubtaskStatus.RUNNING, to, startedAt, now) == 1) {
                DelegatedSubtask subtask = subtasks.findById(subtaskId).orElseThrow();
                onEnded.accept(subtask);
                // 고르기 카드로 이어 가려던 줄에는 답하지 않은 질문이 남아 있을 수 있다
                askOpening.resolveClosed(userId, subtaskId);
                settleWorkLocked(subtask.workId(), now);
            }
            return null;
        });
    }


    /** 그 일의 뒤 줄을 정리하고 모든 줄이 끝났으면 마무리 표시를 한다. 훑기와 차례 정하기가 놓친 전이를 다시 할 때 부른다. */
    void settleWork(Long userId, Long workId) {
        locked(userId, now -> {
            settleWorkLocked(workId, now);
            return null;
        });
    }


    /**
     * 로그인만 기다리던 현재 시도를 만료로 끝낸다. 관측한 시도와 달라졌으면 아무 것도 바꾸지 않는다.
     * 만료 결과가 필요한 뒤 줄만 못 함으로 끝내고, 모든 줄이 끝난 경우 결과 답을 만들지 않는 마무리 이유를 남긴다.
     */
    public boolean expireLoginWait(Long userId, Long subtaskId, Long executionId, Instant observedAt) {
        return locked(userId, now -> expireLoginWaitLocked(userId, subtaskId, executionId, observedAt, now));
    }


    /** 호출자가 locked 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean expireLoginWaitLocked(Long userId, Long subtaskId, Long executionId, Instant observedAt, Instant now) {
        DelegatedSubtask row = subtasks.findById(subtaskId).orElse(null);
        if (row == null || !userId.equals(row.userId()) || !executionId.equals(row.currentExecutionId())
            || !observedAt.equals(row.updatedAt()) || row.status() != SubtaskStatus.PAUSED) {
            return false;
        }
        var run = executions.findById(executionId).filter(e -> userId.equals(e.userId())).orElse(null);
        if (run == null) {
            return false;
        }
        if (resumes.merge(row, run.startedAt(), waits.of(subtaskId, run.startedAt())).blocked()) {
            return true;
        }
        if (subtasks.expireLoginWait(subtaskId, userId, executionId, observedAt, now) == 0) {
            return false;
        }
        askOpening.resolveClosed(userId, subtaskId);
        settleWorkLocked(row.workId(), now, true);
        return true;
    }


    /**
     * 로그인 만료로 끝난 줄과, 그 만료 때문에 못 하게 된 뒤 줄을 다시 기다리게 한다. 다른 까닭으로 끝난 줄은 그대로 둔다. 끝난 일이면 마무리를 지워, 다시 끝날 때 결과 답이
     * 나가게 한다. 호출자가 {@link #locked} 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 부르고, 커밋한 뒤 차례 정하기를 부른다.
     *
     * @return 되살린 만료 줄 수. 0이면 그사이 일을 그만뒀거나 다른 길로 다시 진행됐다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int reopenLoginExpiredLocked(Long userId, Collection<Long> subtaskIds, Instant now) {
        int reopened = 0;
        for (Long id : subtaskIds) {
            if (subtasks.reopenLoginExpired(id, userId, now) == 0) {
                continue;
            }
            reopened++;
            Long workId = subtasks.findById(id).orElseThrow().workId();
            subtasks.restoreSkippedByLoginExpiry(workId, id, now);
            subtasks.clearWorkFinished(workId);
            // 다른 만료된 줄도 기다리던 뒤 줄은 그 줄을 까닭으로 다시 못 함이 된다
            settleWorkLocked(workId, now);
        }
        return reopened;
    }


    /**
     * 앞 하위 작업이 {@code FAILED} 나 {@code SKIPPED} 인 차례 대기 줄은 {@code SKIPPED}, {@code STOPPED} 인 줄은 {@code STOPPED} 로 바꾼다.
     * 로그인 그만두기로 그 줄만 그만둔 앞 줄은 끝난 앞 작업으로 보아 뒤 줄이 시작한다({@link DelegatedSubtask#statusForDependents()}).
     * 바꾼 줄 뒤의 줄도 같은 규칙을 받도록 더 바꿀 줄이 없을 때까지 되풀이한다. 그 뒤 모든 줄이 끝 상태면 일의 마무리 시각을 적는다.
     *
     * @return 이 호출이 일을 마무리했다
     */
    public boolean settleWorkLocked(Long workId, Instant now) {
        return settleWorkLocked(workId, now, false);
    }


    /** 로그인 만료 전이가 이번 호출에서 일을 마지막으로 끝냈을 때만 결과 답 생략 이유를 남긴다. */
    private boolean settleWorkLocked(Long workId, Instant now, boolean loginExpiryTransition) {
        for (boolean changed = true; changed;) {
            changed = false;
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            Map<Long, SubtaskStatus> statuses = rows.stream()
                .collect(Collectors.toMap(DelegatedSubtask::id, DelegatedSubtask::statusForDependents));
            Map<Long, DelegatedSubtask> byId = rows.stream().collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
            for (DelegatedSubtask row : rows) {
                SubtaskStatus to = row.status() == SubtaskStatus.WAITING ? afterDependencies(row, statuses) : null;
                Long expiryCause = loginExpiryCause(row, byId);
                int ended = to == SubtaskStatus.SKIPPED && expiryCause != null
                    ? subtasks.skipForLoginExpiry(row.id(), row.updatedAt(), expiryCause, now)
                    : to == null ? 0 : subtasks.end(row.id(), SubtaskStatus.WAITING, to, row.updatedAt(), now);
                if (ended == 1) {
                    changed = true;
                }
            }
        }
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || !rows.stream().allMatch(row -> row.status().terminal())) {
            return false;
        }
        boolean startFailure = rows.getFirst().workStoppedAt() == null && rows.stream()
            .noneMatch(row -> SubtaskStatus.answerable(row.status(), row.currentExecutionId()))
            && rows.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED);
        int finished = loginExpiryTransition ? subtasks.markWorkFinishedForLoginExpiry(workId, now) : subtasks.markWorkFinished(workId, now, startFailure);
        if (finished == 0) {
            return false;
        }
        DelegatedSubtask first = rows.getFirst();
        events.publishEvent(new WorkFinished(first.userId(), first.conversationId(), workId));
        return true;
    }


    /** 앞 하위 작업 때문에 시작할 수 없게 된 줄의 끝 상태다. 아직 시작할 수 있으면 null 이다. */
    static SubtaskStatus afterDependencies(DelegatedSubtask row, Map<Long, SubtaskStatus> statuses) {
        List<SubtaskStatus> previous = row.dependsOn().stream().map(statuses::get).toList();
        if (previous.contains(SubtaskStatus.FAILED) || previous.contains(SubtaskStatus.SKIPPED)
            || previous.contains(SubtaskStatus.LOGIN_EXPIRED)) {
            return SubtaskStatus.SKIPPED;
        }
        return previous.contains(SubtaskStatus.STOPPED) ? SubtaskStatus.STOPPED : null;
    }


    private static Long loginExpiryCause(DelegatedSubtask row, Map<Long, DelegatedSubtask> rows) {
        return row.dependsOn().stream()
            .map(rows::get)
            .filter(Objects::nonNull)
            .map(previous -> previous.status() == SubtaskStatus.LOGIN_EXPIRED ? previous.id() : previous.loginExpiredSubtaskId())
            .filter(Objects::nonNull)
            .findFirst().orElse(null);
    }


    /** 사용자 잠금 안에서 트랜잭션 하나로 돌리고 잠금을 놓기 전에 커밋한다. 계획 만들기와 고치기(plan-preview)도 쓴다. */
    public <T> T locked(Long userId, Function<Instant, T> work) {
        return limiter.underUserLock(userId, () -> transactions.execute(status -> work.apply(now())));
    }


    /** 시작하려던 줄을 실행 중으로 바꾼다. 사용자 잠금 안에서 부르고 잠금을 놓기 전에 커밋한다. */
    boolean start(Long subtaskId) {
        Integer started = transactions.execute(status -> subtasks.start(subtaskId, now()));
        return started != null && started == 1;
    }


    private Long insert(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, String workTitle, Instant now) {
        var existing = subtasks.findByCreateKey(keyOf(createKey, 0));
        if (existing.isPresent()) {
            return existing.get().workId();
        }
        return insertRows(null, 0, userId, conversationId, originExecutionId, questionMessageId, createKey, steps, workTitle, now, null)
            .getFirst().id();
    }


    /** 줄을 저장한다. {@code workId} 가 비면 첫 줄 번호가 일 번호다. 순번은 {@code firstSeq} 부터다. {@code planJson} 이 있으면 계획 줄(PLANNED)로 둔다. */
    public List<DelegatedSubtask> insertRows(
        Long workId, int firstSeq, Long userId, Long conversationId, Long originExecutionId, Long questionMessageId,
        String createKey, List<NewSubtask> steps, String workTitle, Instant now, String planJson) {
        Long purchaseQuestion = workId == null && steps.stream().anyMatch(step -> step.purchaseScope() != null)
            ? purchases.register(userId, conversationId, originExecutionId).orElse(null) : null;
        boolean evaluation = workId == null
            ? originExecutionId != null && executions.findById(originExecutionId).map(AgentExecution::quotaScope).orElse(null) == QuotaScope.EVALUATION
            : subtasks.findByWorkIdOrderBySeqAsc(workId).stream().allMatch(DelegatedSubtask::evaluation);
        List<DelegatedSubtask> saved = new ArrayList<>();
        for (int index = 0; index < steps.size(); index++) {
            NewSubtask step = steps.get(index);
            List<Long> dependsOn = new ArrayList<>(step.afterExisting());
            step.after().forEach(after -> dependsOn.add(saved.get(after).id()));
            Long rowWorkId = workId != null ? workId : saved.isEmpty() ? null : saved.getFirst().id();
            DelegatedSubtask fresh = DelegatedSubtask.waiting(
                rowWorkId, firstSeq + index, keyOf(createKey, index), userId, conversationId, originExecutionId, questionMessageId,
                step.agentId(), step.name(), step.task(), dependsOn, RunSession.newSessionId(), workTitle, now)
                .inEvaluation(evaluation);
            if (purchaseQuestion != null && step.purchaseScope() != null) {
                fresh.registerPurchase(purchaseQuestion, step.purchaseScope());
                purchaseQuestion = null;
            }
            DelegatedSubtask row = subtasks.saveAndFlush(planJson == null ? fresh : fresh.planned(planJson, now));
            if (rowWorkId == null) {
                row.joinWork(row.id());
            }
            texts.seal(row);
            saved.add(row);
        }
        subtasks.flush();
        return saved;
    }


    private static String keyOf(String createKey, int seq) {
        return createKey + ":" + seq;
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
