package com.bifos.assistant.quality.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.application.dto.EvalView;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.EvalApprovalPress;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalAsk;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import java.util.Objects;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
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
    static final String RULES = "RULES";
    /** 평가가 도중에 멈춰 보내지 못한 문항이다. */
    static final String NOT_RUN = "NOT_RUN";
    /**
     * 평가 비서의 Control Plane MCP 연결이 끊긴 채 돌아 실패한 문항과, 그래서 보내지 않은 남은 문항이다. 품질 실패가 아니라 평가 환경의 문제다
     * (docs/features/admin/agent-quality/design.md 의 「평가 환경 오류」).
     */
    static final String ENVIRONMENT = EvalView.ENVIRONMENT;

    /** 카드를 누른 뒤 에이전트가 다시 도는 turn 이 시작되기를 기다리는 상한이다. 결과만 대화에 들어가고 turn 이 없을 수도 있다. */
    static final Duration CARD_FOLLOW_UP_GRACE = Duration.ofSeconds(10);

    private final EvalRuns runs;
    private final QualityRunRepository rows;
    private final EvalCleaner cleaner;
    private final DeployCheckCleaner conversations;
    private final DeployCheckObserver observer;
    private final EvalLinkOpener linkOpener;
    private final TurnDriver driver;
    private final EvaluationUserService evaluationUsers;
    private final AppUserRepository users;
    private final ChatService chat;
    private final AttachmentService attachments;
    private final TaskService tasks;
    private final ConnectorActionRepository connectorActions;
    private final EvalCards cards;
    private final EvalSlots slotValues;
    private final ControlPlaneConnection connection;
    private final BackgroundTasks background;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final EvaluationModelPins pins;
    private final EvalUsageReader usageReader;
    private final EvalPrimaryName primaryName;


    /** 평가 줄 하나를 요청 밖에서 돌린다. 줄은 {@link EvalRuns#open} 이 먼저 만든다. */
    void launch(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier, ModelChoice model) {
        background.start("eval-run-" + runId, () -> run(runId, evaluationUserId, bundles, tier, model));
    }


    void run(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier) {
        run(runId, evaluationUserId, bundles, tier, null);
    }


    /**
     * 묶음을 차례로 돌리고 줄을 끝낸다. 도중의 예외는 남은 문항을 돌리지 않고 줄을 끝낸다. 한 문항이 환경 오류로 끝나면 남은 문항도 보내지 않고 환경 오류로
     * 적는다. 연결이 끊긴 채 보내면 모델 호출만 쓰고 같은 실패가 되풀이된다.
     *
     * @param model 고정한 모델. 있으면 문항 대화의 모든 실행이 {@code tier} 대신 이 값으로 돈다
     */
    void run(Long runId, Long evaluationUserId, List<EvalBundle> bundles, ModelTier tier, ModelChoice model) {
        boolean cleanedAll = true;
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
                    QuestionEnd end = primaryName.run(runId, bundle.id(), question, evaluation,
                        () -> runQuestion(runId, bundle, question, evaluation, primary, new ModelPick(tier, model), slots, timeout), new QuestionEnd(true, false));
                    cleanedAll &= end.cleaned();
                    if (end.environment()) {
                        log.warn("평가 비서의 Control Plane MCP 연결이 끊겨 남은 문항을 보내지 않는다 runId={} profile={}", runId, primary.hermesProfile());
                        unrunReason = ENVIRONMENT;
                    }
                }
            }
        } catch (RuntimeException ex) {
            cleanedAll = false;
            stopped = true;
            log.error("평가가 도중에 멈췄다 runId={}", runId, ex);
        } finally {
            finish(runId, bundles, cleanedAll, stopped, unrunReason);
        }
    }


    /**
     * 묶음 결과로 줄을 끝낸다. 돌지 못한 문항은 실패(까닭 {@code unrunReason})로 적어 묶음 결과의 분모와 오류에 넣는다. 적지 않으면 멈춘 평가가 앞 문항만으로
     * 통과로 끝난다. 도중에 멈췄으면 묶음 결과와 상관없이 줄을 실패로 끝낸다.
     *
     * @param unrunReason 돌지 못한 문항의 까닭. 보통 {@code NOT_RUN} 이고, 환경 오류로 멈췄으면 {@code ENVIRONMENT} 다
     */
    private void finish(Long runId, List<EvalBundle> bundles, boolean cleanedAll, boolean stopped, String unrunReason) {
        try {
            QualityRun run = rows.findById(runId).orElseThrow();
            for (EvalBundle bundle : bundles) {
                for (EvalQuestion question : bundle.questions()) {
                    boolean recorded = run.evalResult().items().stream()
                        .anyMatch(item -> item.bundle().equals(bundle.id()) && item.question().equals(question.id()));
                    if (!recorded) {
                        runs.record(runId, new ItemResult(bundle.id(), question.id(), EvalItemStatus.FAILED, unrunReason, List.of(), 0, null, null, null,
                            List.of(), question.keepConversation(), List.of(), null, question.tag(), null));
                    }
                }
            }
            List<ItemResult> items = rows.findById(runId).orElseThrow().evalResult().items();
            List<BundleResult> results = bundles.stream().map(bundle -> EvalJudge.bundleResult(bundle, items.stream().filter(item -> item.bundle().equals(bundle.id())).toList()))
                .toList();
            runs.finish(runId, results, stopped, cleanedAll);
        } catch (RuntimeException ex) {
            // 줄이 RUNNING 으로 남으면 재기동이 끝내고 EvalCleaner 가 다시 비운 뒤 비우기 끝남을 적는다
            log.error("평가 줄을 끝내지 못했다 runId={}", runId, ex);
        }
    }


    /**
     * 문항 하나를 돌리고 판정하고 비운다. 통과하지 못했는데 평가 비서의 Control Plane MCP 연결이 끊겨 있으면 까닭을 환경 오류로 바꾼다.
     *
     * @return 만든 것을 모두 지웠는지와 환경 오류였는지
     */
    private QuestionEnd runQuestion(Long runId, EvalBundle bundle, EvalQuestion original, CurrentUser evaluation, Agent primary, ModelPick pick, Map<String, String> slots, Duration timeout) {
        String bundleId = bundle.id();
        Optional<EvalQuestion> filled = EvalBundles.fill(original, slots);
        if (filled.isEmpty()) {
            runs.record(runId, new ItemResult(bundleId, original.id(), EvalItemStatus.SKIPPED, null, List.of(), 0, null, null, null, List.of(),
                original.keepConversation(), List.of(), null, original.tag(), null));
            return new QuestionEnd(true, false);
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
        try {
            Attempt attempt = converse(evaluation, opened, question, deadline);
            driver.settle(evaluation, opened.current(), question.turns().getLast().afterAnswer());
            // 걸린 시간은 답을 받을 때까지다. 출처 링크를 열어 보는 시간은 넣지 않는다.
            answeredNanos = System.nanoTime();
            if (attempt.skipped) {
                status = EvalItemStatus.SKIPPED;
            } else if (attempt.outcome == TurnOutcome.TIMED_OUT) {
                status = EvalItemStatus.TIMED_OUT;
                reason = TIMED_OUT;
            } else if (attempt.outcome == TurnOutcome.BUSY || attempt.outcome == TurnOutcome.REJECTED) {
                status = EvalItemStatus.FAILED;
                reason = attempt.outcome == TurnOutcome.BUSY ? BUSY : RUN_FAILED;
            } else if (attempt.approvalFailed || attempt.questionFailure != null) {
                status = EvalItemStatus.FAILED;
                reason = attempt.approvalFailed ? CARD_FAILED : RULES;
                failures = attempt.approvalFailed ? List.of() : List.of(attempt.questionFailure);
            } else {
                EvalObservation observation = observe(evaluation, opened.current(), attempt.lastCard, attempt.toolsFrom, attempt.lastTurnFrom);
                if (bundle.pass().answerQuality()) {
                    answerScore = scoreAnswer(question, observation, startedAt);
                    failures = answerScore == null ? List.of() : AnswerQualityJudge.failures(answerScore);
                    boolean passed = answerScore != null && failures.isEmpty();
                    status = passed ? EvalItemStatus.PASSED : EvalItemStatus.FAILED;
                    reason = answerScore == null ? EvalJudge.NO_ANSWER : passed ? null : RULES;
                } else {
                    EvalVerdict verdict = EvalJudge.judge(question.expect(), observation);
                    status = verdict.passed() ? EvalItemStatus.PASSED : EvalItemStatus.FAILED;
                    reason = verdict.passed() ? null : RULES;
                    failures = verdict.failures();
                }
            }
        } catch (RuntimeException ex) {
            log.warn("평가 문항이 예외로 끝났다 bundle={} question={}", bundleId, question.id(), ex);
            driver.stopConversation(evaluation, opened.current());
            status = EvalItemStatus.FAILED;
            reason = RUN_FAILED;
        }
        boolean environment = status != EvalItemStatus.PASSED && !(connectedAtStart && connection.atEnd(primary.hermesProfile()));
        if (environment) {
            // 도구를 받지 못한 채 돈 실패는 에이전트의 회귀가 아니다. 규칙 미달 목록을 비워 판정까지 가지 못한 문항(묶음의 오류)으로 센다.
            status = EvalItemStatus.FAILED;
            reason = ENVIRONMENT;
            failures = List.of();
            answerScore = null;
        }
        long elapsedMs = Duration.ofNanos((answeredNanos == 0 ? System.nanoTime() : answeredNanos) - startedNanos).toMillis();
        boolean cleaned = false;
        boolean dropped = false;
        List<Long> executionIds = List.of();
        Long conversationId = opened.current();
        ItemUsage usage = null;
        try {
            List<AgentExecution> roots = observer.roots(conversationId);
            executionIds = roots.stream().map(AgentExecution::id).toList();
            // 비우기의 카드 거절이 다시 돌리는 turn 은 문항의 답이 아니라 세기 전에 센다
            usage = usageReader.read(opened.setupIds(), conversationId);
            String unjudged = EvalUsageReader.unjudgedReason(reason, roots, pick.pinned(), usage);
            if (unjudged != null) {
                // 실행이 실패했거나 다른 모델로 돈 답은 고정한 모델의 품질이 아니다. 판정까지 가지 못한 문항으로 센다
                status = EvalItemStatus.FAILED;
                reason = unjudged;
                failures = List.of();
                answerScore = null;
            }
            cleaned = true;
            boolean stopWork = question.turns().stream().anyMatch(turn -> turn.delegatedAsk() != null || turn.afterAnswer());
            for (Long setupId : opened.setupIds()) {
                // 앞 대화는 판정에 쓰지 않아 비운 뒤 바로 지운다. 비우지 못했으면 남겨 다시 비울 때 찾게 한다
                boolean setupCleaned = settleAndClean(evaluation, setupId, startedAt, stopWork);
                cleaned &= setupCleaned && conversations.dropConversation(evaluation, setupId);
            }
            cleaned &= settleAndClean(evaluation, conversationId, startedAt, stopWork);
            dropped = status == EvalItemStatus.PASSED && !question.keepConversation() && conversations.dropConversation(evaluation, conversationId);
        } catch (RuntimeException ex) {
            // 결과를 적지 못하고 RUNNING 으로 남지 않게 실패로 적는다. 남은 것은 다음 시작과 하루 정리가 다시 비운다.
            log.warn("평가 문항을 마무리하지 못했다 bundle={} question={}", bundleId, question.id(), ex);
            status = EvalItemStatus.FAILED;
            reason = RUN_FAILED;
            // 비우다 멈췄으므로 남은 것이 있다. 참으로 두면 줄에 「비우기 끝남」 이 적혀 다시 비우기가 이 줄을 고르지 않는다
            cleaned = false;
        } finally {
            opened.release();
        }
        runs.record(runId, new ItemResult(bundleId, question.id(), status, reason, failures, elapsedMs, startedAt, conversationId,
            dropped ? null : opened.currentPublicId(), dropped ? List.of() : executionIds, question.keepConversation(), opened.setupIds(),
            answerScore, question.tag(), usage));
        return new QuestionEnd(cleaned, environment);
    }


    /** 문항 대화가 돌 모델이다. 고정한 모델이 있으면 단계보다 앞선다. */
    private record ModelPick(ModelTier tier, ModelChoice model) {

        PinnedModel pinned() {
            return model == null ? null : new PinnedModel(model.provider(), model.model(), model.reasoningEffort());
        }
    }

    private record QuestionEnd(boolean cleaned, boolean environment) {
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


    /** 차례를 보내고 승인 카드를 처리한다. 시간 초과나 거절이면 남은 차례를 보내지 않는다. 앞 답만 기다린 뒤 맡긴 일이 이미 끝났으면 건너뛴다. 마지막 차례가 답만 기다리면 그 답으로 판정한다(mid-turn-message). */
    private Attempt converse(CurrentUser evaluation, QuestionConversations opened, EvalQuestion question, Instant deadline) {
        Attempt attempt = new Attempt();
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
            // 앞 답만 기다린 준비 차례의 도구는 판정에서 빼고, 이 차례부터 연 루트의 도구만 본다
            attempt.toolsFrom = afterSetup ? observer.roots(opened.current()).size() : attempt.toolsFrom;
            if (index > 0 && turn.newConversation()) {
                opened.open();
            }
            Long conversationId = opened.current();
            attempt.lastTurnFrom = observer.roots(conversationId).size();
            List<Long> attachmentIds = turn.attachment() == null ? List.of() : List.of(upload(evaluation, conversationId, turn.attachment()));
            Long replyTo = turn.replyTo() == null ? null : answers.get(turn.replyTo());
            if (turn.replyTo() != null && replyTo == null) {
                attempt.outcome = TurnOutcome.REJECTED;
                return attempt;
            }
            attempt.outcome = turn.scheduled() ? driver.sendScheduled(evaluation, conversationId, turn.text(), deadline)
                : driver.send(evaluation, conversationId, turn.text(), attachmentIds, replyTo, deadline);
            EvalAsk questionAction = turn.delegatedAsk();
            if (attempt.outcome != TurnOutcome.DONE || !settle(evaluation, conversationId, deadline, attempt, questionAction != null, turn.afterAnswer(), false)) {
                return attempt;
            }
            while (observer.hasUnstartedPlan(conversationId) && cards.pressNextPlan(evaluation, conversationId, turn.plan(), seenPlans)) {
                if (!settle(evaluation, conversationId, deadline, attempt, questionAction != null, turn.afterAnswer(), true)) {
                    return attempt;
                }
            }
            answers.add(observer.lastAnswerId(evaluation, conversationId));
            long captureBeforeAnswer = questionAction != null && questionAction.noMemory() ? cards.lastMemoryCaptureId(evaluation, conversationId) : 0;
            if (questionAction != null && !cards.checkQuestion(evaluation, conversationId, questionAction)) {
                attempt.questionFailure = "질문 카드의 개수, 선택지, 권장 답이나 권장 이유가 기대와 달라요";
                return attempt;
            }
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
                if (!settle(evaluation, conversationId, deadline, attempt, false, false, false)) {
                    return attempt;
                }
            }
            if (questionAction != null && questionAction.answer() != null) {
                if (!settle(evaluation, conversationId, deadline, attempt, false, false, false)) {
                    return attempt;
                }
                attempt.questionFailure = cards.memoryFailure(evaluation, conversationId, questionAction, captureBeforeAnswer);
                if (attempt.questionFailure != null) {
                    return attempt;
                }
            }
        }
        return attempt;
    }


    private boolean settle(CurrentUser evaluation, Long conversationId, Instant deadline, Attempt attempt, boolean allowQuestion,
        boolean afterAnswer, boolean allowApproval) {
        boolean settled = driver.waitUntil(deadline, () -> !driver.running(conversationId)
            && (afterAnswer || observer.delegationSettled(conversationId) || allowQuestion && cards.waiting(evaluation, conversationId)
                || allowApproval && cards.waitingApproval(evaluation, conversationId)));
        if (!settled) {
            attempt.outcome = TurnOutcome.TIMED_OUT;
            driver.stopConversation(evaluation, conversationId);
        }
        return settled;
    }


    /**
     * 답변 품질 기준으로 문항을 판정한다. 출처 절의 링크를 열어 본다. 답이 없으면 null 이다. 옛 평가처럼 판정까지 가지 못한 문항이다.
     */
    private AnswerScore scoreAnswer(EvalQuestion question, EvalObservation observation, Instant startedAt) {
        if (observation.answers().isEmpty()) {
            return null;
        }
        Map<String, LinkState> links = linkOpener.open(AnswerQualityJudge.sourceLinks(observation.answers()));
        return AnswerQualityJudge.score(AnswerQualityJudge.checkOf(question), observation.answers(), startedAt, links, observation.tools(), serviceTime.zone());
    }


    /**
     * 판정에 쓸 값을 모은다. 답은 마지막으로 글이 있는 답이고, 도구는 문항의 모든 루트 트리에서 끝난 것이다. 끝나지 않은 도구 사건은 빼고 위임 자식
     * 실행의 사건까지 본다. 답변 품질 판정에는 글이 있는 답 모두와 끝난 도구 사건을 함께 넘긴다. 도구는 {@code toolsFrom} 번째(0부터) 루트부터 보고, 마지막 차례 기대의 도구는 {@code lastTurnFrom} 번째(차례마다 덮어써 마지막 차례가 연 첫 루트)부터 따로 모은다.
     */
    EvalObservation observe(CurrentUser evaluation, Long conversationId, UUID lastCard, int toolsFrom, int lastTurnFrom) {
        CheckObservation observation = observer.observe(evaluation, conversationId, false);
        String answer = "";
        List<String> answers = new ArrayList<>();
        List<ToolObservation> tools = new ArrayList<>();
        List<String> knowledgeRefs = new ArrayList<>();
        List<String> guideVerdicts = new ArrayList<>();
        for (int index = 0; index < observation.turns().size(); index++) {
            TurnObservation turn = observation.turns().get(index);
            if (turn.answer() != null && !turn.answer().isBlank()) {
                answer = turn.answer();
                answers.add(turn.answer());
            }
            tools.addAll(index >= toolsFrom ? turn.tools() : List.of());
            knowledgeRefs.addAll(turn.knowledgeRefs());
            guideVerdicts.addAll(turn.guideVerdicts());
        }
        List<String> toolNames = tools.stream().map(ToolObservation::toolName).toList();
        List<ToolObservation> lastTurnTools = observation.turns().stream().skip(lastTurnFrom).flatMap(turn -> turn.tools().stream()).toList();
        List<String> instructions = new ArrayList<>();
        for (String taskId : EvalJudge.linkedTaskIds(answer)) {
            try {
                instructions.add(tasks.get(evaluation, UUID.fromString(taskId)).task().instruction());
            } catch (ApiException | IllegalArgumentException ex) {
                // 링크가 가리키는 작업이 없거나 남의 것이거나, 링크의 번호가 UUID 가 아니다. 지시문 없이 판정한다. 그 밖의 실패는 문항 실패로 올린다.
            }
        }
        String cardStatus = lastCard == null ? null : connectorActions.findByPublicId(lastCard).map(card -> card.status() == null ? null : card.status().name()).orElse(null);
        return new EvalObservation(answer, EvalJudge.completedToolNames(toolNames), instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts,
            cards.planCard(evaluation, conversationId), lastTurnTools, cards.shownQuestions(evaluation, conversationId))
                .withHandoffGuide(handoffGuide(evaluation, conversationId));
    }


    /**
     * 그 대화에 비서 글이 적힌 열린 로그인 넘기기가 있는가. 에이전트 도구의 로그인 줄과 사이트 연결 줄을 본다. 글의 내용은 보지 않고 봉인한 칸이 비었는지만 본다
     * ({@code docs/features/browser/handoff-screen/design.md} 의 「검증 전략」 REQ7).
     */
    private boolean handoffGuide(CurrentUser evaluation, Long conversationId) {
        return Stream.of(ControlPlaneActions.BROWSER_LOGIN, ControlPlaneActions.SERVICE_CONNECT)
            .flatMap(tool -> connectorActions.findOpenHandoffsOfTool(evaluation.id(), ControlPlaneActions.CONNECTOR_ID, tool).stream())
            .anyMatch(action -> Objects.equals(action.conversationId(), conversationId) && action.handoff().need() == HandoffNeed.LOGIN
                && action.handoff().guide() != null);
    }


    private Long upload(CurrentUser evaluation, Long conversationId, String name) {
        byte[] bytes;
        try (InputStream in = new ClassPathResource("quality/" + name).getInputStream()) {
            bytes = in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read the eval attachment " + name, ex);
        }
        // 문서(xlsx, pptx, csv 등)는 서버가 올린 이름의 확장자로 형식을 정하므로 이 형식은 사진에만 쓰인다
        String type = name.endsWith(".png") ? "image/png" : "image/jpeg";
        return attachments.upload(evaluation, conversationId, name, type, bytes.length, new ByteArrayResource(bytes)).id();
    }


    /** 문항 하나가 도는 동안 모으는 값이다. */
    private static final class Attempt {
        private TurnOutcome outcome = TurnOutcome.DONE;
        private boolean approvalFailed;
        private boolean skipped;
        private String questionFailure;
        private UUID lastCard;
        private int toolsFrom;
        private int lastTurnFrom;
    }
}
