package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.JudgedConversation;
import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.ExpectSource;
import com.bifos.assistant.quality.expect.domain.MeaningItem;
import com.bifos.assistant.quality.synthetic.application.SyntheticOrders;
import com.bifos.assistant.quality.screenaction.application.EvalActions;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.quality.screenaction.domain.EvalActionRejected;
import com.bifos.assistant.quality.application.AnswerQualityJudge.AnswerMeaning;
import com.bifos.assistant.quality.application.dto.MidTurnSend;
import com.bifos.assistant.quality.application.dto.QuestionUsage;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.application.dto.EvalView;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.application.dto.EvalApprovalPress;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalAsk;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.EvalTurnLog;
import com.bifos.assistant.quality.application.dto.EvalModelPick;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.WaitingCostCloser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 평가 한 번을 끝까지 돌린다(docs/features/admin/agent-quality/design.md 의 「평가 한 번의 흐름」).
 *
 * <p>고른 묶음의 문항을 파일 순서대로 하나씩 평가 전용 사용자의 새 대화로 보낸다. 사람이 보낸 질문과 같은 {@link ChatService#send} 길이고, 승인 카드는
 * 화면 단추와 같은 승인 서비스로 누른다. 문항이 끝나면 판정하고 그 대화가 만든 것을 바로 비운다. 배포 뒤 확인과는 겹쳐도 된다(스펙 DECISION23).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EvalRunner {

    static final String RUN_FAILED = "RUN_FAILED";
    static final String BUSY = "BUSY";
    static final String TIMED_OUT = "TIMED_OUT";
    static final String CARD_FAILED = "CARD_FAILED";
    /** 차례 동작의 대상을 하나로 정하지 못했거나 서버가 동작을 거절했다. 판정까지 가지 못한 실패다(docs/features/admin/eval-screen-actions/design.md). */
    static final String ACTION_FAILED = "ACTION_FAILED";
    /** 답이나 한 일이 문항의 기대와 다르다. 까닭 목록의 첫 줄은 어긴 규칙의 고정 코드로 시작한다. */
    static final String RULES = "RULES";
    /** 답을 정해 두지 않은 문항에서 맡은 에이전트가 물었을 때의 규칙 코드다. */
    static final String UNEXPECTED_ASK = "UNEXPECTED_ASK";
    /** 합성 주문서의 관측이 기대와 다를 때의 규칙 코드다. */
    static final String SYNTHETIC_ORDER = "SYNTHETIC_ORDER";
    /** 답의 뜻을 판정하는 모델이 답하지 못했다. 제품의 미달이 아니라 판정까지 가지 못한 문항이다. */
    static final String JUDGE_FAILED = "JUDGE_FAILED";
    /** 평가가 도중에 멈춰 보내지 못한 문항이다. */
    static final String NOT_RUN = "NOT_RUN";
    /** 평가 비서의 Control Plane MCP 연결이 끊긴 채 돌아 실패한 문항과 그래서 보내지 않은 남은 문항이다. 품질이 아니라 평가 환경의 문제다(agent-quality 설계 「평가 환경 오류」). */
    static final String ENVIRONMENT = EvalView.ENVIRONMENT;

    /** 카드를 누른 뒤 에이전트가 다시 도는 turn 이 시작되기를 기다리는 상한이다. 결과만 대화에 들어가고 turn 이 없을 수도 있다. */
    static final Duration CARD_FOLLOW_UP_GRACE = Duration.ofSeconds(10);

    /** 문항이 쓴 금액이 확정되기를 기다리는 상한이다. 왕복을 잃은 실행도 {@link WaitingCostCloser} 가 그 안에 확정한다. */
    static final Duration COST_WAIT = WaitingCostCloser.WAIT.plusMinutes(1);

    private final EvalRuns runs;
    private final EvalRunStore rows;
    private final EvalCleaner cleaner;
    private final DeployCheckCleaner conversations;
    private final DeployCheckObserver observer;
    private final TurnDriver driver;
    private final EvaluationUserService evaluationUsers;
    private final AppUserRepository users;
    private final ChatService chat;
    private final ConnectorActionRepository connectorActions;
    private final EvalCards cards;
    private final EvalObservations observations;
    private final ExpectItems expectItems;
    private final EvalActions actions;
    private final EvalSlots slotValues;
    private final ControlPlaneConnection connection;
    private final BackgroundTasks background;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    private final EvaluationModelPins pins;
    private final EvalUsageReader usageReader;
    private final EvalPrimaryName primaryName;
    private final SyntheticOrders syntheticOrders;


    /** 평가 줄 하나를 요청 밖에서 돌린다. 줄은 {@link EvalRuns#open} 이 먼저 만든다. */
    void launch(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier, ModelChoice model) {
        background.start("eval-run-" + runId, () -> run(runId, evaluationUserId, bundles, tier, model));
    }


    void run(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier) {
        run(runId, evaluationUserId, bundles, tier, null);
    }


    /** 묶음을 차례로 돌리고 줄을 끝낸다. 도중의 예외는 남은 문항을 돌리지 않고 줄을 끝낸다. 한 문항이 환경 오류로 끝나면 남은 문항도 보내지 않고 환경 오류로 적는다. 연결이 끊긴 채 보내면 모델 호출만 쓰고 같은 실패가 되풀이된다. {@code model} 이 있으면 문항 대화의 모든 실행이 {@code tier} 대신 그 값으로 돈다. */
    void run(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier, ModelChoice model) {
        EvalCleanupOutcome cleanup = EvalCleanupOutcome.CLEANED;
        boolean stopped = false;
        String unrunReason = NOT_RUN;
        try {
            cleaner.recleanFinished();
            CurrentUser evaluation = EvaluationUserService.asCurrentUser(users.findById(evaluationUserId).orElseThrow());
            Agent primary = evaluationUsers.primaryAgent(evaluation).orElseThrow(() -> new IllegalStateException("evaluation user has no primary agent"));
            // 준비 뒤에 가상 사실이 더해졌거나 지워졌어도 문항이 같은 요약 구역으로 돌게 한다
            evaluationUsers.ensureFacts(evaluation);
            primaryName.reset(evaluation);
            Map<String, String> slots = slotValues.of(evaluation);
            for (EvalBundle bundle : bundles) {
                Duration timeout = Optional.ofNullable(properties.current().evalTimeoutOverride()).orElse(Duration.ofMinutes(bundle.timeoutMinutes()));
                for (EvalQuestion question : bundle.questions()) {
                    if (ENVIRONMENT.equals(unrunReason)) {
                        break;
                    }
                    QuestionEnd end = primaryName.run(runId, bundle.id(), question, evaluation, () -> runQuestion(runId, bundle, question, evaluation, primary, new EvalModelPick(tier, model), slots, timeout), new QuestionEnd(EvalCleanupOutcome.CLEANED, false));
                    cleanup = cleanup.and(end.cleanup());
                    if (end.environment()) {
                        log.warn("평가 비서의 Control Plane MCP 연결이 끊겨 남은 문항을 보내지 않는다 runId={} profile={}", runId, primary.hermesProfile());
                        unrunReason = ENVIRONMENT;
                    }
                }
            }
        } catch (RuntimeException ex) {
            cleanup = EvalCleanupOutcome.RETRY;
            stopped = true;
            log.error("평가가 도중에 멈췄다 runId={}", runId, ex);
        } finally {
            finish(runId, bundles, cleanup, stopped, unrunReason);
        }
    }


    /** 묶음 결과로 줄을 끝낸다. 돌지 못한 문항은 실패(까닭 {@code unrunReason}. 보통 {@code NOT_RUN}, 환경 오류로 멈췄으면 {@code ENVIRONMENT})로 적어 묶음 결과의 분모와 오류에 넣는다. 적지 않으면 멈춘 평가가 앞 문항만으로 통과로 끝난다. 도중에 멈췄으면 묶음 결과와 상관없이 줄을 실패로 끝낸다. */
    private void finish(Long runId, List<EvalBundle> bundles, EvalCleanupOutcome cleanup, boolean stopped, String unrunReason) {
        try {
            QualityRun run = rows.findById(runId).orElseThrow();
            for (EvalBundle bundle : bundles) {
                for (EvalQuestion question : bundle.questions()) {
                    boolean recorded = run.evalResult().items().stream()
                        .anyMatch(item -> item.bundle().equals(bundle.id()) && item.question().equals(question.id()));
                    if (!recorded) {
                        runs.record(runId, new ItemResult(bundle.id(), question.id(), EvalItemStatus.FAILED, unrunReason, List.of(), 0, null, null, null,
                            List.of(), question.keepConversation(), List.of(), null, question.tag(), null).withDefinitionVersion(question.definitionVersion()));
                    }
                }
            }
            List<ItemResult> items = rows.findById(runId).orElseThrow().evalResult().items();
            List<BundleResult> results = bundles.stream().map(bundle -> EvalJudge.bundleResult(bundle, items.stream().filter(item -> item.bundle().equals(bundle.id())).toList()))
                .toList();
            runs.finish(runId, results, stopped, cleanup);
        } catch (RuntimeException ex) {
            // 줄이 RUNNING 으로 남으면 재기동이 끝내고 EvalCleaner 가 다시 비운 뒤 비우기 끝남을 적는다
            log.error("평가 줄을 끝내지 못했다 runId={}", runId, ex);
        }
    }


    /** 문항 하나를 돌리고 판정하고 비운다. 통과하지 못했는데 평가 비서의 Control Plane MCP 연결이 끊겨 있으면 까닭을 환경 오류로 바꾼다. 만든 것을 모두 지웠는지와 환경 오류였는지 돌려준다. */
    private QuestionEnd runQuestion(Long runId, EvalBundle bundle, EvalQuestion original, CurrentUser evaluation, Agent primary, EvalModelPick pick, Map<String, String> slots, Duration timeout) {
        String bundleId = bundle.id();
        Optional<EvalQuestion> filled = EvalBundles.fill(original, slots);
        if (filled.isEmpty()) {
            runs.record(runId, new ItemResult(bundleId, original.id(), EvalItemStatus.SKIPPED, null, List.of(), 0, null, null, null, List.of(),
                original.keepConversation(), List.of(), null, original.tag(), null).withDefinitionVersion(original.definitionVersion()));
            return new QuestionEnd(EvalCleanupOutcome.CLEANED, false);
        }
        EvalQuestion question = filled.get();
        Instant startedAt = clock.instant();
        long startedNanos = System.nanoTime();
        Instant deadline = startedAt.plus(timeout);
        boolean connectedAtStart = connection.atStart(primary.hermesProfile());
        QuestionConversations opened = new QuestionConversations(runs, chat, runId, bundleId, question, evaluation, primary, pick.tier(), pick.model(), pins, startedAt);
        opened.open();
        EvalItemStatus status;
        String reason = null;
        List<String> failures = List.of();
        AnswerScore answerScore = null;
        long answeredNanos = 0;
        boolean duringRejected = false;
        boolean stoppedAtQuestion = false;
        EvalTurnLog turns = new EvalTurnLog(clock, value -> saveTurns(runId, bundleId, question.id(), value));
        List<Long> judgeRuns = new ArrayList<>();
        try {
            Attempt attempt = converse(evaluation, opened, question, deadline, turns, thing -> runs.recordMade(runId, bundleId, question.id(), thing));
            stoppedAtQuestion = attempt.questionFailure != null;
            driver.settle(evaluation, opened.current(), question.turns().getLast().afterAnswer());
            // 걸린 시간은 답을 받을 때까지다. 출처 링크를 열어 보는 시간은 넣지 않는다.
            answeredNanos = System.nanoTime();
            turns.answered();
            if (attempt.skipped) {
                status = EvalItemStatus.SKIPPED;
            } else if (attempt.outcome == TurnOutcome.TIMED_OUT) {
                status = EvalItemStatus.TIMED_OUT;
                reason = TIMED_OUT;
            } else if (attempt.outcome == TurnOutcome.BUSY || attempt.outcome == TurnOutcome.REJECTED) {
                status = EvalItemStatus.FAILED;
                reason = attempt.outcome == TurnOutcome.BUSY ? BUSY : RUN_FAILED;
            } else if (attempt.actionFailure != null) {
                status = EvalItemStatus.FAILED;
                reason = ACTION_FAILED;
                failures = List.of(attempt.actionFailure);
            } else if (attempt.approvalFailed || attempt.questionFailure != null) {
                status = EvalItemStatus.FAILED;
                reason = attempt.approvalFailed ? CARD_FAILED : RULES;
                failures = attempt.approvalFailed ? List.of() : List.of(attempt.questionFailure);
            } else {
                turns.step(EvalTurnStep.JUDGE);
                ExpectSource source = observations.open(new JudgedConversation(evaluation, opened.current(), opened.currentPublicId(), attempt.lastCard,
                    attempt.toolsFrom, attempt.lastTurnFrom, attempt.trail, startedAt));
                if (bundle.pass().answerQuality()) {
                    Optional<AnswerMeaning> meaning = observations.answerMeaning(runId, evaluation, primary, question, source.conversation(), judgeRuns::add);
                    answerScore = meaning.isEmpty() ? null : observations.scoreAnswer(question, source.conversation(), startedAt, meaning.get());
                    failures = answerScore == null ? List.of() : AnswerQualityJudge.failures(answerScore);
                    boolean passed = answerScore != null && failures.isEmpty();
                    status = passed ? EvalItemStatus.PASSED : EvalItemStatus.FAILED;
                    reason = meaning.isEmpty() ? JUDGE_FAILED : answerScore == null ? EvalJudge.NO_ANSWER : passed ? null : RULES;
                } else {
                    EvalVerdict verdict = expectItems.judge(question.expect(), source);
                    status = verdict.passed() ? EvalItemStatus.PASSED : EvalItemStatus.FAILED;
                    reason = verdict.passed() ? null : RULES;
                    failures = verdict.failures();
                    if (verdict.passed() && question.expect().has(ExpectKeys.MEANING)) {
                        // 규칙을 모두 채운 답만 묻는다. 이미 미달인 문항에 모델 호출을 더 쓰지 않는다
                        Optional<ScenarioJudgement> judged = observations.meaning(runId, evaluation, primary, question, source.conversation(), judgeRuns::add);
                        boolean same = judged.isPresent() && judged.get().match();
                        status = same ? EvalItemStatus.PASSED : EvalItemStatus.FAILED;
                        reason = same ? null : judged.isEmpty() ? JUDGE_FAILED : RULES;
                        failures = same || judged.isEmpty() ? verdict.failures() : List.of(MeaningItem.CODE + ":" + judged.get().reason());
                    }
                }
            }
        } catch (EvalActionRejected ex) {
            duringRejected = true;
            turns.step(EvalTurnStep.ACTION);
            turns.answered();
            status = EvalItemStatus.FAILED;
            reason = ACTION_FAILED;
            failures = List.of(ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("평가 문항이 예외로 끝났다 bundle={} question={}", bundleId, question.id(), ex);
            turns.answered();
            turns.discardJudgement();
            driver.stopConversation(evaluation, opened.current());
            status = EvalItemStatus.FAILED;
            reason = RUN_FAILED;
        }
        boolean environment = status != EvalItemStatus.PASSED && !(connectedAtStart && connection.atEnd(primary.hermesProfile()));
        if (environment && !duringRejected) {
            // 도구를 받지 못한 채 돈 실패는 에이전트의 회귀가 아니다. 규칙 미달 목록을 비워 판정까지 가지 못한 문항(묶음의 오류)으로 센다.
            status = EvalItemStatus.FAILED;
            reason = ENVIRONMENT;
            failures = List.of();
            answerScore = null;
            turns.discardJudgement();
        }
        long elapsedMs = Duration.ofNanos((answeredNanos == 0 ? System.nanoTime() : answeredNanos) - startedNanos).toMillis();
        EvalCleanupOutcome cleanup = EvalCleanupOutcome.RETRY;
        boolean dropped = false;
        List<Long> executionIds = List.of();
        Long conversationId = opened.current();
        QuestionUsage usage = QuestionUsage.UNKNOWN;
        try {
            if (duringRejected) {
                cards.stopOpenWork(evaluation, conversationId);
                driver.stopConversation(evaluation, conversationId);
            }
            // 비우기의 카드 거절이 다시 돌리는 turn 은 문항의 답이 아니라 세기 전에 센다
            usage = !duringRejected || driver.awaitStopped(conversationId) ? readUsage(opened.setupIds(), conversationId, judgeRuns) : usage;
            List<AgentExecution> roots = observer.roots(conversationId);
            executionIds = roots.stream().map(AgentExecution::id).toList();
            String unjudged = duringRejected ? null : EvalUsageReader.unjudgedReason(status, reason, roots, pick.pinned(), usage.usage(),
                executionId -> observer.answerMissing(evaluation, conversationId, executionId));
            if (unjudged != null) {
                // 실행이 실패했거나 다른 모델로 돈 답은 고정한 모델의 품질이 아니다. 판정까지 가지 못한 문항으로 센다
                status = EvalItemStatus.FAILED;
                reason = unjudged;
                failures = List.of();
                answerScore = null;
                turns.discardJudgement();
            }
            boolean cleaned = true;
            boolean stopWork = duringRejected || stoppedAtQuestion || expectItems.judgedWhileOpen(question.expect())
                || question.turns().stream().anyMatch(turn -> turn.delegatedAsk() != null || turn.afterAnswer() || turn.whileRunning()
                    || turn.answerIfAsked() || turn.answersPerson());
            for (Long setupId : opened.setupIds()) {
                // 앞 대화는 판정에 쓰지 않아 비운 뒤 바로 지운다. 비우지 못했으면 남겨 다시 비울 때 찾게 한다
                cleaned &= settleAndClean(evaluation, setupId, startedAt, stopWork) && conversations.dropConversation(evaluation, setupId);
            }
            cleaned &= settleAndClean(evaluation, conversationId, startedAt, stopWork);
            cleanup = cleaner.finishQuestionCleanup(runId, bundleId, question.id(), evaluation, cleaned);
            dropped = status == EvalItemStatus.PASSED && !question.keepConversation() && conversations.dropConversation(evaluation, conversationId);
        } catch (RuntimeException ex) {
            // 결과를 적지 못하고 RUNNING 으로 남지 않게 실패로 적는다. 남은 것은 다음 시작과 하루 정리가 다시 비운다.
            log.warn("평가 문항을 마무리하지 못했다 bundle={} question={}", bundleId, question.id(), ex);
            status = EvalItemStatus.FAILED;
            reason = duringRejected ? reason : RUN_FAILED;
            turns.discardJudgement();
            // 비우다 멈췄으므로 남은 것이 있다. CLEANED 로 두면 다시 비우기가 이 줄을 고르지 않는다
            cleanup = EvalCleanupOutcome.RETRY;
        } finally {
            opened.release();
        }
        runs.record(runId, new ItemResult(bundleId, question.id(), status, reason, failures, elapsedMs, startedAt, conversationId,
            dropped ? null : opened.currentPublicId(), dropped ? List.of() : executionIds, question.keepConversation(), opened.setupIds(),
            answerScore, question.tag(), usage.usage()).withTurns(turns.close(status)).withUsageByModel(usage.byModel())
                .withDefinitionVersion(question.definitionVersion()));
        return new QuestionEnd(cleanup, environment);
    }


    /** 금액이 확정되기를 기다렸다 센다. 결과는 한 번만 저장하므로 확정 전 금액을 적으면 고칠 수 없다. 끝내 확정되지 않으면 금액만 비운다. */
    private QuestionUsage readUsage(List<Long> setupIds, Long conversationId, List<Long> judgeRuns) {
        if (!driver.waitUntil(clock.instant().plus(COST_WAIT), () -> usageReader.costSettled(setupIds, conversationId, judgeRuns))) {
            log.warn("평가 문항의 금액이 확정되지 않아 비워 둔다 conversationId={}", conversationId);
        }
        return usageReader.read(setupIds, conversationId, judgeRuns);
    }


    /** 도는 문항의 차례를 적는다. 화면이 지금 자리를 보는 값이라 적지 못해도 문항은 이어 간다. 마지막 모양은 문항 결과와 함께 다시 적는다. */
    private void saveTurns(Long runId, String bundleId, String questionId, List<TurnTrace> turns) {
        try {
            runs.recordTurns(runId, bundleId, questionId, turns);
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 차례를 적지 못했다 runId={} bundle={} question={}", runId, bundleId, questionId, ex);
        }
    }


    private record QuestionEnd(EvalCleanupOutcome cleanup, boolean environment) {
    }


    /** 남은 카드를 거절하고 이어지는 실행과 결과 전달이 끝난 뒤 문항 대화가 만든 것을 비운다. */
    private boolean settleAndClean(CurrentUser evaluation, Long conversationId, Instant startedAt, boolean stopWork) {
        if (stopWork) {
            cards.stopOpenWork(evaluation, conversationId);
        }
        int rootsBefore = observer.roots(conversationId).size();
        boolean pending = !connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, evaluation.id(), ActionStatus.PENDING).isEmpty();
        boolean rejected = cleaner.rejectPending(evaluation, conversationId);
        if (pending) {
            // 거절한 줄이 있을 때만 다시 도는 turn 을 기다린다. 없으면 루트가 늘지 않아 기다림이 헛돈다.
            driver.waitUntil(clock.instant().plus(CARD_FOLLOW_UP_GRACE), () -> observer.roots(conversationId).size() > rootsBefore);
        }
        boolean settled = driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE), () -> !driver.running(conversationId) && observer.delegationSettled(conversationId));
        if (!settled) {
            driver.stopConversation(evaluation, conversationId);
        }
        boolean cleaned = cleaner.cleanQuestion(evaluation, conversationId, startedAt, null);
        return rejected & cleaned;
    }


    /** 문항을 준비하고 차례를 보내 승인 카드와 차례 동작을 처리한다. 대화 밖에 만든 것은 {@code made} 로 바로 적는다. 시간 초과나 거절, 준비나 동작 실패면 남은 차례를 보내지 않는다. 앞 답만 기다린 뒤 맡긴 일이 이미 끝났으면 건너뛴다. 마지막 차례가 답만 기다리면 그 답으로 판정한다(mid-turn-message). 차례가 어디까지 갔는지는 {@code turns} 에 적는다. */
    private Attempt converse(CurrentUser evaluation, QuestionConversations opened, EvalQuestion question, Instant deadline, EvalTurnLog turns, Consumer<MadeThing> made) {
        Attempt attempt = new Attempt(turns);
        attempt.expect = question.expect();
        turns.start();
        if (question.setup().syntheticStore() != null) {
            if (evaluation.id() == null || evaluationUsers.idIn(evaluation.groupId()).filter(evaluation.id()::equals).isEmpty()) {
                throw new IllegalStateException("평가 전용 사용자가 아닙니다.");
            }
            String mismatch = syntheticOrders.evaluate(evaluation.id(), opened.current(), question, deadline, advance -> {
                for (int index = 0; index < question.turns().size(); index++) {
                    if (index > 0) {
                        turns.start();
                        advance.run();
                    }
                    var turn = question.turns().get(index);
                    turns.step(EvalTurnStep.ANSWER);
                    attempt.outcome = driver.send(evaluation, opened.current(), turn.text(), List.of(), null, deadline);
                    if (attempt.outcome != TurnOutcome.DONE) {
                        return;
                    }
                }
                turns.step(EvalTurnStep.JUDGE);
            });
            attempt.questionFailure = mismatch == null ? null : SYNTHETIC_ORDER + ":" + mismatch;
            return attempt;
        }
        attempt.actionFailure = actions.prepare(evaluation, question, attempt.trail, made);
        if (attempt.actionFailure != null) {
            return attempt;
        }
        Set<UUID> seen = new HashSet<>();
        Set<Long> seenPlans = new HashSet<>();
        List<Long> answers = new ArrayList<>();
        for (int index = 0; index < question.turns().size(); index++) {
            EvalTurn turn = question.turns().get(index);
            boolean afterSetup = index > 0 && question.turns().get(index - 1).afterAnswer();
            if (afterSetup && observer.delegationSettled(opened.current())) {
                attempt.skipped = true;
                return attempt;
            }
            if (index > 0) {
                turns.start();
            }
            // 앞 답만 기다린 준비 차례의 도구는 판정에서 빼고, 이 차례부터 연 루트의 도구만 본다
            attempt.toolsFrom = afterSetup ? observer.roots(opened.current()).size() : attempt.toolsFrom;
            if (index > 0 && turn.newConversation()) {
                opened.open();
            }
            Long conversationId = opened.current();
            attempt.nextAnswers = index + 1 < question.turns().size() && question.turns().get(index + 1).answerIfAsked();
            boolean allowQuestion = turn.delegatedAsk() != null || turn.answersPerson();
            // 실행하지 못한 승인을 준비하는 차례와 다시 시도한 차례는 승인 카드가 열린 채 끝난다
            boolean allowApproval = turn.has(EvalActionType.APPROVAL_UNEXECUTED) || turn.has(EvalActionType.APPROVAL_RETRY);
            if (!act(evaluation, opened, turn, ActionTiming.BEFORE, index, deadline, attempt, allowQuestion, allowApproval)) {
                return attempt;
            }
            List<EvalAction> during = turn.actions(ActionTiming.DURING);
            if (turn.whileRunning()) {
                turns.step(EvalTurnStep.ANSWER);
                // 앞 차례를 보내며 이미 넣었다. 판단을 타지 않았으면 문항의 뜻이 사라져 건너뛴다. 판단과 반영, 기록이 끝나기를 기다린다
                attempt.skipped = attempt.midTurn == null || !attempt.midTurn.judged();
                attempt.during = null;
                if (attempt.skipped || !driver.waitUntil(deadline, () -> driver.midTurnSettled(evaluation, conversationId))) {
                    attempt.outcome = attempt.skipped ? attempt.outcome : TurnOutcome.TIMED_OUT;
                    return attempt;
                }
            } else if (turn.answerIfAsked() && cards.waiting(evaluation, conversationId)) {
                attempt.lastTurnFrom = observer.roots(conversationId).size();
                turns.step(EvalTurnStep.CARD);
                EvalAction answer = new EvalAction(EvalActionType.ASK_ANSWER, null, null, null, turn.text());
                attempt.actionFailure = actions.run(evaluation, conversationId, opened.currentPublicId(), answer, attempt.trail);
                if (attempt.actionFailure != null) {
                    return attempt;
                }
            } else {
                attempt.lastTurnFrom = observer.roots(conversationId).size();
                List<Long> attachmentIds = turn.attachment() == null ? List.of() : List.of(driver.upload(evaluation, conversationId, turn.attachment()));
                Long replyTo = turn.replyTo() == null ? null : answers.get(turn.replyTo());
                if (turn.replyTo() != null && replyTo == null) {
                    attempt.outcome = TurnOutcome.REJECTED;
                    return attempt;
                }
                turns.step(EvalTurnStep.ANSWER);
                // 다음 차례를 이 답이 도는 중에 보내면 도중 동작 자리에서 그 글을 넣는다. 묶음 검사가 도중 동작과 함께 쓰지 못하게 막는다
                boolean nextWhileRunning = index + 1 < question.turns().size() && question.turns().get(index + 1).whileRunning();
                attempt.midTurn = nextWhileRunning ? new MidTurnSend(question.turns().get(index + 1).text()) : null;
                attempt.during = attempt.midTurn != null ? driver.whileRunning(evaluation, conversationId, attempt.midTurn)
                    : during.isEmpty() ? null : actions.during(evaluation, conversationId, opened.currentPublicId(), during, attempt.trail, index,
                        () -> observer.lastEventId(conversationId));
                attempt.outcome = turn.scheduled() ? driver.sendScheduled(evaluation, conversationId, turn.text(), deadline)
                    : attempt.during == null ? driver.send(evaluation, conversationId, turn.text(), attachmentIds, replyTo, deadline)
                        : driver.send(evaluation, conversationId, turn.text(), attachmentIds, replyTo, deadline, attempt.during);
            }
            EvalAsk questionAction = turn.delegatedAsk();
            if (attempt.outcome != TurnOutcome.DONE || !settle(evaluation, conversationId, deadline, attempt, allowQuestion, turn.afterAnswer(), allowApproval)) {
                return attempt;
            }
            while (observer.hasUnstartedPlan(conversationId) && cards.pressNextPlan(evaluation, conversationId, turn.plan(), seenPlans)) {
                if (!settle(evaluation, conversationId, deadline, attempt, allowQuestion, turn.afterAnswer(), true)) {
                    return attempt;
                }
            }
            attempt.actionFailure = actions.duringFailure(index, during, attempt.trail);
            if (attempt.actionFailure != null) {
                turns.step(EvalTurnStep.ACTION);
                return attempt;
            }
            if (questionAction != null || turn.card() != null) {
                turns.step(EvalTurnStep.CARD);
            }
            answers.add(observer.lastAnswerId(evaluation, conversationId));
            long captureBeforeAnswer = questionAction != null && questionAction.noMemory() ? cards.lastMemoryCaptureId(evaluation, conversationId) : 0;
            attempt.questionFailure = cards.questionFailure(evaluation, conversationId, questionAction, index + 1);
            if (attempt.questionFailure != null) {
                return attempt;
            }
            attempt.trail.beforeTurn(seen);
            EvalApprovalPress approval = cards.pressApprovals(evaluation, conversationId, turn.card(), seen);
            if (approval.failed()) {
                attempt.approvalFailed = true;
                return attempt;
            }
            if (approval.lastCard() != null) {
                attempt.lastCard = approval.lastCard();
                int rootsBefore = observer.roots(conversationId).size();
                Instant graceEnd = clock.instant().plus(CARD_FOLLOW_UP_GRACE);
                driver.waitUntil(graceEnd.isBefore(deadline) ? graceEnd : deadline, () -> observer.roots(conversationId).size() > rootsBefore);
                if (!settle(evaluation, conversationId, deadline, attempt, allowQuestion, false, false)) {
                    return attempt;
                }
            }
            if (questionAction != null && questionAction.answer() != null) {
                if (!settle(evaluation, conversationId, deadline, attempt, false, false, false)) {
                    return attempt;
                }
                attempt.questionFailure = cards.memoryFailure(evaluation, conversationId, questionAction, captureBeforeAnswer);
                if (attempt.questionFailure != null) {
                    turns.step(EvalTurnStep.CARD);
                    return attempt;
                }
            }
            if (!act(evaluation, opened, turn, ActionTiming.AFTER, index, deadline, attempt, allowQuestion, allowApproval)) {
                return attempt;
            }
        }
        return attempt;
    }


    /** 그 때의 차례 동작을 적은 순서로 하고, 승인 카드를 누른 뒤처럼 동작마다 새 루트 실행과 끝남 조건을 기다린다. 하지 못하면 까닭을 적고 거짓이다. */
    private boolean act(CurrentUser evaluation, QuestionConversations opened, EvalTurn turn, ActionTiming timing, int index, Instant deadline,
        Attempt attempt, boolean allowQuestion, boolean allowApproval) {
        Long conversationId = opened.current();
        for (EvalAction action : turn.actions(timing)) {
            attempt.turns.step(EvalTurnStep.ACTION);
            int rootsBefore = observer.roots(conversationId).size();
            long eventsBefore = observer.lastEventId(conversationId);
            String failure = actions.run(evaluation, conversationId, opened.currentPublicId(), action, attempt.trail);
            if (failure != null) {
                attempt.actionFailure = (index + 1) + "번째 차례 " + (timing == ActionTiming.BEFORE ? "앞" : "뒤") + " 동작 " + action.type().key() + ": " + failure;
                return false;
            }
            attempt.trail.acted(eventsBefore);
            Instant graceEnd = clock.instant().plus(CARD_FOLLOW_UP_GRACE);
            driver.waitUntil(graceEnd.isBefore(deadline) ? graceEnd : deadline, () -> observer.roots(conversationId).size() > rootsBefore);
            if (!settle(evaluation, conversationId, deadline, attempt, allowQuestion, false, allowApproval)) {
                return false;
            }
        }
        return true;
    }


    private boolean settle(CurrentUser evaluation, Long conversationId, Instant deadline, Attempt attempt, boolean allowQuestion,
        boolean afterAnswer, boolean allowApproval) {
        boolean settled = driver.waitUntil(deadline, () -> {
            if (attempt.during != null) {
                attempt.during.getAsBoolean();
            }
            if (driver.running(conversationId)) {
                attempt.turns.step(EvalTurnStep.ANSWER);
                return false;
            }
            if (afterAnswer || observer.delegationSettled(conversationId) || allowApproval && cards.waitingApproval(evaluation, conversationId)) {
                return true;
            }
            if (expectItems.readyWhileOpen(attempt.expect, observations.open(JudgedConversation.whole(evaluation, conversationId, null, null)))) {
                return true;
            }
            if (cards.waiting(evaluation, conversationId)) {
                attempt.turns.step(EvalTurnStep.CARD);
                if (!allowQuestion && !attempt.nextAnswers) {
                    attempt.questionFailure = UNEXPECTED_ASK + ":위임 질문에서 멈춤. 문항에 정해 둔 답이 없어요";
                }
                return true;
            }
            if (allowQuestion && actions.handedOff(evaluation, conversationId)) {
                return true;
            }
            attempt.turns.step(EvalTurnStep.DELEGATED);
            return false;
        });
        if (!settled) {
            attempt.outcome = TurnOutcome.TIMED_OUT;
            driver.stopConversation(evaluation, conversationId);
        }
        return settled && attempt.questionFailure == null;
    }


    /** 문항 하나가 도는 동안 모으는 값이다. */
    @RequiredArgsConstructor
    private static final class Attempt {
        private final EvalTurnLog turns;
        private TurnOutcome outcome = TurnOutcome.DONE;
        private boolean approvalFailed;
        private boolean skipped;
        /** 문항의 기대다. 맡긴 일이 열린 채로 판정하는 항목이 채워지면 더 기다리지 않는다. */
        private EvalExpect expect = EvalExpect.NONE;
        /** 뒤 차례의 글로 답하도록 명시한 경우다. 브라우저를 사람에게 넘긴 상태에서는 쓸 수 없다. */
        private boolean nextAnswers;
        private String questionFailure;
        /** 하지 못한 차례 동작과 그 까닭이다. */
        private String actionFailure;
        private final EvalActionTrail trail = new EvalActionTrail();
        private UUID lastCard;
        private int toolsFrom;
        private int lastTurnFrom;
        /** 이 차례의 도중 동작이다. 브라우저 일을 하위 작업에 맡기거나 계획 카드로 시작하면 루트 답이 먼저 끝나므로, 맡긴 일과 계획을 기다리는 동안에도 되풀이해 부른다. 끝난 뒤 부르면 아무것도 하지 않는다. */
        private BooleanSupplier during;
        /** 다음 차례를 앞 답이 도는 중에 보낼 때 그 글과 결과다. */
        private MidTurnSend midTurn;
    }
}
