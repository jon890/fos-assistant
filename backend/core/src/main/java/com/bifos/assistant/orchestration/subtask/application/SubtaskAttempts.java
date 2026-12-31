package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.application.port.UnconfirmedPayments;
import com.bifos.assistant.orchestration.subtask.application.port.UnconfirmedPayments.Settlement;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Component;

/**
 * 하위 작업 하나의 시도를 시작하고, 실행에 붙이고, 그 끝에 따라 멈추거나 다시 줄 세우거나 끝낸다(docs/features/agent/multi-task-card/design.md 의 「하위 작업의 상태」).
 *
 * <p>전이는 {@link Subtasks#locked} 안에서 하고, 끝 상태로 바꾸면 같은 잠금에서 {@link Subtasks#settleWorkLocked} 로 일의 마무리를 본다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class SubtaskAttempts {

    /** {@code runtime_session_id} 칸의 길이다. */
    private static final int RUNTIME_SESSION_MAX = 128;

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final WorkViews views;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final LiveProperties<DelegationProperties> properties;
    private final TransactionTemplate transactions;
    private final SubtaskWaits waits;
    /** 결제 쪽이 하위 작업의 차례를 부르므로 늦게 찾는다. */
    private final ObjectProvider<UnconfirmedPayments> payments;
    private final DelegatedAskResumes resumes;
    private final DelegatedAskOpening askOpening;
    private final BrowserTurns browserTurns;
    private final Clock clock;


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
            return Boolean.TRUE.equals(store.locked(userId, now -> {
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
        return Boolean.TRUE.equals(store.lockedWithPayments(userId, now -> {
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
                    Settlement settlement = payments.getObject().settlement(subtaskId, subtask.queuedAt());
                    if (settlement == Settlement.UNKNOWN) {
                        fail(userId, subtask, now);
                        break;
                    }
                    if (grandchildResume || hasResumeInput(subtask, state)) {
                        subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    // 결제 재준비가 남아 있으면 보고만으로 완료하거나 일반 재시도로 다시 구매하지 않는다.
                    if (settlement == Settlement.REOPENING) {
                        subtasks.pause(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    // 실행이 답을 돌려줘도 맡은 목표를 이루지 못할 수 있다. 이어 가기 전의 보고는 쓰지 않는다. 상한 안이면 까닭을 주고 다시 한다.
                    // 이미 제출하고 확인만 못 했다는 보고는 다시 하면 두 번 제출되므로 끝낸다(docs/features/agent/verify-before-done/design.md 의 「하위 작업의 보고와 끝 상태」).
                    if (views.report(subtask).filter(report -> current.id().equals(report.executionId()))
                        .filter(SubtaskReport::undone).isPresent()) {
                        if (retryOrFail(userId, subtask, current, now)) {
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
                    if (!grandchildResume && pausedWithPayment(subtask, Objects.requireNonNullElse(current.errorCode(), ErrorCode.HERMES_RUN_FAILED.name()), now)) {
                        return false;
                    }
                    SubtaskWaitState state = waits.of(subtaskId, current.startedAt());
                    if (grandchildResume ? resumes.merge(subtask, current.startedAt(), state).blocked() : state.blocked()) {
                        // 실행이 실패해도 열린 승인이 남는다. 새 승인을 만들지 않고 원래 카드의 결과를 기다린다.
                        subtasks.pause(subtaskId, subtask.updatedAt(), now);
                        return false;
                    } else if (grandchildResume) {
                        // 손자 이어 가기의 실패는 하위 작업의 실패가 아니다. 부모가 다음 시도에서 실패를 입력으로 받는다.
                        subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                        return false;
                    } else if (retryOrFail(userId, subtask, current, now)) {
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
            store.settleWorkLocked(subtask.workId(), now);
            return false;
        }));
    }


    /**
     * 결제 할 일의 "지금 하기" 로 이어 가던 시도가 실패했으면 결제를 할 일로 돌리고 하위 작업을 멈춘다. 사람이 넘기기나 승인을 쥐고 있으면 결제는 두고 멈추기만 해, 그것을 마치면 이어 가게 한다. 끝내면 할 일에서 다시 눌러도 이어 갈 하위 작업이 없다. 저절로 다시 하지도
     * 않는다(docs/features/connectors/payment-handoff/design.md 의 「실패와 일관성」).
     */
    private boolean pausedWithPayment(DelegatedSubtask subtask, String errorCode, Instant now) {
        return waits.settleResumedPayment(subtask.userId(), subtask.id(), errorCode) && subtasks.pause(subtask.id(), subtask.updatedAt(), now) == 1;
    }


    /** 실행 줄이 생기기 전에 실패한 시도도 같게 본다. 그 사이 새 시도가 시작했거나 그만둔 줄은 두고 본다. */
    private boolean pausedBeforeRun(Long subtaskId, Instant startedAt, Instant now) {
        return subtasks.findById(subtaskId).filter(row -> row.status() == SubtaskStatus.RUNNING && row.updatedAt().equals(startedAt))
            .filter(row -> pausedWithPayment(row, null, now)).isPresent();
    }


    /**
     * 실패했거나 목표를 이루지 못한 시도를 상한 안에서 다시 줄 세우고, 아니면 실패로 끝낸다(설계 「실패한 하위 작업 다시 하기」). 다음 시도는 같은 session 에
     * 앞 시도가 못 한 까닭을 받는다({@link WorkViews#failureOf}). 승인 거절과 만료, 구매 고르기나 승인 카드 취소, 가격 변경 거절, 실행한 금융 동작은 다시 하지 않는다(설계 DECISION6). 사이트가 막아 멈췄다고 보고한 시도, 제출했지만 확인하지 못했다고 보고한 뒤 오류로 끝난 시도, 결제 결과를 모르는 시도, 하루 한도를 다 써 시작하지 못한 시도도 다시 하지 않는다.
     * 사용자 잠금 안에서 부른다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    private boolean retryOrFail(Long userId, DelegatedSubtask subtask, AgentExecution attempt, Instant now) {
        int max = properties.current().subtaskMaxRetries();
        boolean quotaExhausted = ErrorCode.SHARED_QUOTA_EXHAUSTED.name().equals(attempt.errorCode());
        if (max > 0 && !quotaExhausted && !views.siteBlocked(subtask) && !views.unverified(subtask) && repeatable(subtask)
            && subtasks.retry(subtask.id(), subtask.updatedAt(), now, max) == 1) {
            log.info("실패한 하위 작업을 까닭과 함께 다시 줄 세운다 subtaskId={} retry={}", subtask.id(), subtask.retryCount() + 1);
            return true;
        }
        fail(userId, subtask, now);
        return false;
    }


    /** 이번 지시에서 거절한 동작, 이미 한 금융 동작, 결과를 모르는 결제가 없어 다시 해도 되는가. */
    private boolean repeatable(DelegatedSubtask subtask) {
        return waits.noRetryReason(subtask.id(), subtask.queuedAt()).isEmpty()
            && payments.getObject().settlement(subtask.id(), subtask.queuedAt()) == Settlement.CLEAR;
    }


    private void fail(Long userId, DelegatedSubtask subtask, Instant now) {
        subtasks.end(subtask.id(), SubtaskStatus.RUNNING, SubtaskStatus.FAILED, subtask.updatedAt(), now);
        askOpening.resolveClosed(userId, subtask.id());
    }


    /**
     * 멈춘 하위 작업의 기다림이 모두 끝났으면 앞에 다시 줄 세운다. 실행 중이거나 이미 다시 줄 선 줄은 바꾸지 않는다. 그 실행의 끝은 실행 끝의 전이가 판정한다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    boolean resumeIfReady(Long userId, Long subtaskId) {
        return Boolean.TRUE.equals(store.lockedWithPayments(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.PAUSED) {
                return false;
            }
            Instant since = resumeSince(subtask);
            SubtaskWaitState state = resumes.merge(subtask, since, waits.of(subtaskId, since));
            if (state.blocked()) {
                return false;
            }
            Settlement settlement = payments.getObject().settlement(subtaskId, subtask.queuedAt());
            if (settlement == Settlement.UNKNOWN) {
                if (subtasks.end(subtaskId, SubtaskStatus.PAUSED, SubtaskStatus.FAILED, subtask.updatedAt(), now) == 1) {
                    askOpening.resolveClosed(userId, subtaskId);
                    store.settleWorkLocked(subtask.workId(), now);
                }
                return false;
            }
            if (settlement == Settlement.REOPENING && !hasResumeInput(subtask, state)) {
                return false;
            }
            return subtasks.resumePaused(subtaskId, now) == 1;
        }));
    }


    /** 손자의 답은 부모 입력에 섞이지 않으므로 실행이 끝날 때와 멈춘 뒤 모두 아직 이어 가지 않은 손자도 확인한다. */
    private boolean hasResumeInput(DelegatedSubtask subtask, SubtaskWaitState state) {
        return state.resumable() || resumes.nextGrandchild(subtask).isPresent();
    }


    /**
     * 할 일로 내려간 그 결제를 이어 가라고 하면 하위 작업이 시작하는가. 멈춘 줄은 {@link #resumeIfReady} 와 같은 기준으로 본다. 도는 줄도 끝나면 같은 기다림에
     * 막히므로 함께 본다. 줄 선 줄은 그 차례에 이어 가고, 끝난 줄은 이어 가지 않는다.
     */
    boolean startsWithPayment(Long subtaskId, Long paymentRootId) {
        DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
        if (subtask == null || subtask.status() != SubtaskStatus.PAUSED && subtask.status() != SubtaskStatus.RUNNING) {
            return subtask != null && !subtask.status().terminal();
        }
        Instant since = resumeSince(subtask);
        return !resumes.merge(subtask, since, waits.ofResumedPayment(subtaskId, since, paymentRootId)).blocked();
    }


    /**
     * 브라우저 차례가 온 하위 작업을 앞에 다시 줄 세운다. 브라우저 대기가 아니면 바꾸지 않는다. 아직 실행 중이면 실행 끝의 전이가 차례를 본다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    boolean resumeBrowserWait(Long userId, Long subtaskId) {
        return Boolean.TRUE.equals(store.locked(userId, now -> subtasks.resumeBrowserWait(subtaskId, now) == 1));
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


    /** 시작하지 못한 하위 작업을 앞에 다시 줄 세운다. 사용자 한도나 Hermes 가 바빠 실행을 시작하지 못했을 때다. */
    void requeue(Long userId, Long subtaskId, Instant startedAt) {
        store.locked(userId, now -> subtasks.requeue(subtaskId, startedAt, now));
    }


    /** 서버 전체 자리를 얻지 못했거나 스레드를 띄우지 못해 시작하려던 줄을 되돌린다. */
    void unstart(Long userId, Long subtaskId) {
        store.locked(userId, now -> subtasks.unstart(subtaskId, now));
    }


    /** 실행 줄을 만들기 전에 끝난 하위 작업을 끝 상태로 바꾸고 일을 정리한다. 대화가 지워졌으면 그만둠, 에이전트를 쓸 수 없으면 실패다. */
    void endBeforeRun(Long userId, Long subtaskId, SubtaskStatus to, Instant startedAt) {
        endBeforeRun(userId, subtaskId, to, startedAt, ignored -> {
        });
    }


    void endBeforeRun(Long userId, Long subtaskId, SubtaskStatus to, Instant startedAt, Consumer<DelegatedSubtask> onEnded) {
        store.lockedWithPayments(userId, now -> {
            if (to == SubtaskStatus.FAILED && pausedBeforeRun(subtaskId, startedAt, now)) {
                return null;
            }
            if (subtasks.end(subtaskId, SubtaskStatus.RUNNING, to, startedAt, now) == 1) {
                DelegatedSubtask subtask = subtasks.findById(subtaskId).orElseThrow();
                onEnded.accept(subtask);
                // 고르기 카드로 이어 가려던 줄에는 답하지 않은 질문이 남아 있을 수 있다
                askOpening.resolveClosed(userId, subtaskId);
                store.settleWorkLocked(subtask.workId(), now);
            }
            return null;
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
        Boolean kept = store.lockedWithPayments(userId, now -> {
            if (pausedBeforeRun(subtaskId, startedAt, now)) {
                return true;
            }
            DelegatedSubtask row = subtasks.findById(subtaskId).orElseThrow();
            return max > 0 && repeatable(row) && subtasks.retry(subtaskId, startedAt, now, max) == 1;
        });
        if (Boolean.TRUE.equals(kept)) {
            log.info("시작하지 못한 하위 작업을 다시 줄 세우거나 멈춘다 subtaskId={}", subtaskId);
            return;
        }
        endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt, onFailed);
    }


    /** 시작하려던 줄을 실행 중으로 바꾼다. 사용자 잠금 안에서 부르고 잠금을 놓기 전에 커밋한다. */
    boolean start(Long subtaskId) {
        Integer started = transactions.execute(status -> subtasks.start(subtaskId, now()));
        return started != null && started == 1;
    }


    /** 압축으로 Hermes 가 다른 session 을 돌려주면 이 하위 작업이 다음에 보낼 session 을 바꾼다. 상관 session 은 두고, 다른 쪽이 먼저 바꿨으면 두지 않는다. */
    void replaceRuntimeSession(Long subtaskId, String previous, String next) {
        if (next == null || next.isBlank() || next.equals(previous) || next.length() > RUNTIME_SESSION_MAX) {
            return;
        }
        transactions.executeWithoutResult(status -> subtasks.replaceRuntimeSession(subtaskId, previous, next));
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
