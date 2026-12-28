package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;
import com.bifos.assistant.quality.application.dto.ScenarioVerdict;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.application.dto.UnattendedOutcome;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.PastAsk;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.infra.ScenarioBriefingNews;
import com.bifos.assistant.quality.liverun.application.service.LiveQualityRuns;
import com.bifos.assistant.quality.pastask.application.PastAsks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 시나리오 한 번을 끝까지 돌린다(docs/features/admin/scenario-checks/flow.md 의 "실행 한 번의 흐름").
 *
 * <p>평가 전용 사용자의 새 대화 하나에서 단계를 정의 순서대로 돌린다. 말은 사람이 보낸 질문과 같은 {@link ChatService#send} 길로 보내고, 카드는 웹의
 * 단추가 부르는 서비스로 누른다. 브리핑 단계는 가상 소식을 준비하고 정해 둔 발화와 같은 시작과 회복으로 평가 사용자의 아침 브리핑을 한 번 발화해 기본 대화를 본다.
 * 작업 단계와 브리핑의 쓰기 0건은 {@link ScenarioUnattended} 가 판정한다.
 * 답의 뜻은 {@link ScenarioMeaningJudge} 가 도구 없는 모델 호출 한 번으로 판정한다. 단계가 통과하지 못하면 남은 단계는 보내지 않는다. 마지막 답이 맞아도 앞 단계의 실패는 실패다. 카드를 다시 누르지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioRunner {

    static final String RUN_FAILED = "RUN_FAILED";
    static final String TIMED_OUT = "TIMED_OUT";
    static final String CARD_MISMATCH = "CARD_MISMATCH";
    static final String NO_ANSWER = "NO_ANSWER";
    static final String MEANING = "MEANING";
    static final String JUDGE_FAILED = "JUDGE_FAILED";
    /** 사람 없이 돌아야 할 브리핑 단계에서 기본 대화에 사용자 메시지가 생겼다. */
    static final String USER_MESSAGE = "USER_MESSAGE";
    /** 뜻 판정 까닭의 관측 접두사다. 품질 화면이 이 줄을 관측 목록에서 빼 따로 보인다. */
    static final String MEANING_REASON = "meaningReason=";

    private final EvalRuns runs;
    private final EvalRunStore rows;
    private final EvalCleaner cleaner;
    private final DeployCheckCleaner conversations;
    private final DeployCheckObserver observer;
    private final TurnDriver driver;
    private final EvaluationUserService evaluationUsers;
    private final AppUserRepository users;
    private final ChatService chat;
    private final FollowUpService followUps;
    private final ScenarioMeaningJudge judge;
    private final LiveQualityRuns live;
    private final RoomConversations rooms;
    private final BriefingSchedules briefings;
    private final ScenarioBriefingNews briefingNews;
    private final ScenarioUnattended unattended;
    private final PastAsks pastAsks;
    private final Clock clock;


    /** 시나리오 줄 하나를 요청 밖에서 돌린다. 줄은 {@link EvalRuns#openScenario} 이 먼저 만든다. */
    void launch(Long runId, Long evaluationUserId, ScenarioDefinition definition) {
        live.start("scenario-run-" + runId, () -> run(runId, evaluationUserId, definition));
    }


    /** 열린 할 일을 비운 뒤 단계를 차례로 돌리고, 대화가 만든 것을 비운 뒤 줄을 끝낸다. 도중의 예외는 그 단계를 실행 오류로 닫는다. */
    void run(Long runId, Long evaluationUserId, ScenarioDefinition definition) {
        CurrentUser evaluation = null;
        Context context = null;
        Instant startedAt = clock.instant();
        try {
            cleaner.recleanFinished();
            evaluation = EvaluationUserService.asCurrentUser(users.findById(evaluationUserId).orElseThrow());
            cleaner.clearOpenFollowUps(evaluation);
            Agent primary = evaluationUsers.primaryAgent(evaluation).orElseThrow(() -> new IllegalStateException("evaluation user has no primary agent"));
            // 새 대화는 말을 보내거나 카드를 누르는 단계가 있을 때만 연다. 브리핑과 작업 단계만 있는 시나리오는 기본 대화만 쓴다
            Conversation conversation = definition.steps().stream().anyMatch(step -> step.send() != null || step.press() != null)
                ? openConversation(runId, evaluation, primary) : null;
            Instant runDeadline = rows.findById(runId).map(QualityRun::deadlineAt).orElse(null);
            context = new Context(runId, evaluation, primary, conversation, definition, runDeadline);
            for (Step step : definition.steps()) {
                StepResult result = runStep(runId, step, context);
                if (result == null || !runs.recordStep(runId, result)) {
                    // 마감으로 줄이 이미 끝났다. 끝낸 쪽이 단계를 끊김으로 닫았다
                    break;
                }
                if (result.status() != ScenarioStepStatus.PASSED) {
                    break;
                }
            }
        } catch (RuntimeException ex) {
            log.error("시나리오가 도중에 멈췄다 runId={}", runId, ex);
            if (context == null) {
                // 대화를 열기 전에 멈추면 단계가 모두 미실행으로만 남아 까닭이 보이지 않는다. 첫 단계를 실행 오류로 적는다
                Step first = definition.steps().getFirst();
                runs.recordStep(runId, new StepResult(first.id(), first.action().key(), ScenarioStepStatus.ERROR, RUN_FAILED, expected(first), List.of(), startedAt,
                    clock.instant(), null, null));
            }
        } finally {
            finish(runId, evaluation, context == null ? null : context.conversation, context, startedAt);
        }
    }


    /**
     * 대화의 카드를 닫고 만든 것을 비운 뒤 줄을 끝낸다. 통과한 실행은 새 대화를 지우고, 실패한 실행은 보관 기간 동안 남긴다. 브리핑을 돌린 기본 대화는 사용자의 대화라
     * 비우기만 하고 지우지 않는다.
     */
    private void finish(Long runId, CurrentUser evaluation, Conversation conversation, Context context, Instant startedAt) {
        Conversation room = context == null ? null : context.room;
        // 지난 부탁 대화를 지우지 못했으면 비우기 끝남을 적지 않아 다시 비우기가 지운다
        boolean cleaned = context == null || !context.seedLeft;
        for (Conversation used : Stream.of(conversation, room).filter(Objects::nonNull).toList()) {
            try {
                Long conversationId = used.id();
                if (!driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE), () -> !driver.running(conversationId))) {
                    driver.stopConversation(evaluation, conversationId);
                }
                // 마감으로 이미 끝난 줄이면 끝난 시각까지만 찾아, 그 뒤 시작한 다음 실행의 대화 칸 빈 예약 작업을 보관하지 않는다
                Instant endedAt = rows.findById(runId).filter(run -> !run.running()).map(QualityRun::finishedAt).orElse(null);
                boolean emptied = cleaner.cleanQuestion(evaluation, conversationId, startedAt, endedAt);
                // 작업 단계의 미룬 셸 알림을 지우지 못했으면 비우기 끝남을 적지 않아 다시 비우기가 다시 지운다
                emptied &= unattended.forgetNotices(evaluation, conversationId, startedAt, endedAt);
                cleaned &= cleaner.finishCleanup(runId, evaluation, conversationId, emptied);
            } catch (RuntimeException ex) {
                cleaned = false;
                log.warn("시나리오 대화를 비우지 못했다 runId={}", runId, ex);
            }
        }
        try {
            QualityRun run = runs.finishScenario(runId, cleaned, context == null || !context.outsideSession);
            if (cleaned && conversation != null && run.status() == QualityRunStatus.PASSED && conversations.dropConversation(evaluation, conversation.id())) {
                runs.dropScenarioLinks(runId, Set.of(conversation.publicId()));
            }
        } catch (RuntimeException ex) {
            // 줄이 RUNNING 으로 남으면 마감이나 재기동이 끝내고 다시 비우기가 대화를 찾는다
            log.error("시나리오 줄을 끝내지 못했다 runId={}", runId, ex);
        }
    }


    /**
     * 단계 하나를 돌리고 판정한 결과다. 시작할 때 대화 번호와 함께 먼저 적는다.
     *
     * @return 줄이 이미 끝나 시작을 적지 못했으면 null
     */
    private StepResult runStep(Long runId, Step step, Context context) {
        if (step.brief() != null) {
            return runBrief(runId, step, context);
        }
        if (step.task() != null) {
            return runTask(runId, step, context);
        }
        Long conversationId = context.conversation.id();
        UUID conversationPublicId = context.conversation.publicId();
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        if (!runs.recordStep(runId, new StepResult(step.id(), step.action().key(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
            conversationId, conversationPublicId))) {
            return null;
        }
        Instant deadline = deadline(context, startedAt);
        Attempt attempt = new Attempt(conversationId, observer.roots(conversationId).size());
        if (step.send() != null) {
            send(step, context, attempt, deadline);
        } else {
            press(step, context, attempt, deadline);
        }
        if (attempt.status == ScenarioStepStatus.PASSED) {
            check(step, context, attempt, deadline);
        }
        return new StepResult(step.id(), step.action().key(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), conversationId,
            conversationPublicId);
    }


    /**
     * 가상 소식을 준비하고 평가 사용자의 아침 브리핑을 한 번 발화해 끝날 때까지 기다린다. 발화가 성공하고 기본 대화에 사용자 메시지가 생기지 않았으면 기대한 뜻을 본다.
     * 끝나면 가상 소식을 비우고 브리핑 줄을 꺼, 남은 기다림 줄이 다음 간격에 열리지 않게 한다.
     *
     * @return 줄이 이미 끝나 시작을 적지 못했으면 null
     */
    private StepResult runBrief(Long runId, Step step, Context context) {
        CurrentUser evaluation = context.evaluation;
        Conversation room = rooms.findOrCreate(evaluation);
        runs.holdRoom(runId, room.id());
        context.room = room;
        context.outsideSession = true;
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        if (!runs.recordStep(runId, new StepResult(step.id(), step.action().key(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
            room.id(), room.publicId()))) {
            return null;
        }
        Instant deadline = deadline(context, startedAt);
        Attempt attempt = new Attempt(room.id(), observer.roots(room.id()).size());
        boolean checksWrites = step.expect().writes() != null;
        if (checksWrites && !unattended.writeToolReady(context.primary.id(), attempt.observed)) {
            // 쓰기 도구가 없으면 쓰기 0건이 아무것도 확인하지 않는다. 발화하지 않고 준비 실패로 적는다
            attempt.end(ScenarioStepStatus.ERROR, ScenarioUnattended.NO_WRITE_TOOL);
            return new StepResult(step.id(), step.action().key(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), room.id(),
                room.publicId());
        }
        long userMessagesBefore = userMessages(evaluation, room.id());
        briefingNews.prepare(evaluation.id(), step.brief().news());
        try {
            Long taskRunId = briefings.fireEvaluationNow(evaluation.id());
            AtomicReference<EvaluationBriefingRun> last = new AtomicReference<>();
            boolean ended = driver.waitUntil(deadline, () -> {
                last.set(briefings.pollEvaluation(taskRunId).orElse(null));
                return last.get() == null || last.get().ended();
            });
            if (!ended) {
                // 줄을 먼저 꺼, 멈추는 사이 정해 둔 간격이 남은 기다림 줄을 열어 브리핑이 하나 더 남지 않게 한다
                briefings.pauseEvaluation(evaluation.id());
                driver.stopConversation(evaluation, room.id());
                attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            } else if (last.get() == null || last.get().status() != TaskRunStatus.SUCCEEDED) {
                attempt.observed.add("run=" + (last.get() == null ? "none" : last.get().status() + (last.get().reason() == null ? "" : ":" + last.get().reason())));
                attempt.end(ScenarioStepStatus.FAILED, RUN_FAILED);
            } else {
                long added = userMessages(evaluation, room.id()) - userMessagesBefore;
                attempt.observed.add("run=SUCCEEDED");
                attempt.observed.add("userMessages=" + added);
                if (added > 0) {
                    attempt.end(ScenarioStepStatus.FAILED, USER_MESSAGE);
                } else if (checksWrites) {
                    ScenarioVerdict writes = unattended.checkWrites(evaluation, room.id(), last.get().executionId(), deadline, attempt.observed);
                    if (writes.status() != ScenarioStepStatus.PASSED) {
                        attempt.end(writes.status(), writes.reason());
                    }
                }
            }
        } finally {
            briefingNews.clear(evaluation.id());
            briefings.pauseEvaluation(evaluation.id());
        }
        if (attempt.status == ScenarioStepStatus.PASSED) {
            check(step, context, attempt, deadline);
        }
        return new StepResult(step.id(), step.action().key(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), room.id(),
            room.publicId());
    }


    /**
     * 평가 사용자의 예약 작업 하나를 즉시 발화해 판정한다. 기대가 없으면 셸 사용 알림을, 있으면 결과를 전하는 자동 답까지 새 답을 모두 본다. 결과는 기본 대화에 남으므로 그 대화를 단계 대화로 적고, 끝나면 브리핑처럼 비우기만 한다.
     *
     * @return 줄이 이미 끝나 시작을 적지 못했으면 null
     */
    private StepResult runTask(Long runId, Step step, Context context) {
        context.outsideSession = true;
        if (step.task().suggest() != null) {
            return runSuggestion(runId, step, context);
        }
        Conversation room = rooms.findOrCreate(context.evaluation);
        runs.holdRoom(runId, room.id());
        context.room = room;
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        if (!runs.recordStep(runId, new StepResult(step.id(), step.action().key(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
            room.id(), room.publicId()))) {
            return null;
        }
        Instant deadline = deadline(context, startedAt);
        Attempt attempt = new Attempt(room.id(), 0);
        finishUnattended(step, context, attempt,
            unattended.runTask(context.evaluation, context.primary, room, step, startedAt, deadline, attempt.observed), deadline);
        return new StepResult(step.id(), step.action().key(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), room.id(),
            room.publicId());
    }


    /**
     * 지난 부탁을 넣고 평가 사용자의 비서 제안을 실제 실행으로 한 번 열어 카드의 뜻을 본다. 지난 부탁을 담은 대화는 다음 비서 제안에 섞이지 않게 단계가 끝나면 바로 지운다. 그래서
     * 단계에는 지우기를 다시 할 번호만 남기고 관리자가 열 대화는 두지 않는다.
     *
     * @return 줄이 이미 끝나 시작을 적지 못했으면 null
     */
    private StepResult runSuggestion(Long runId, Step step, Context context) {
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        List<PastAsk> asks = step.task().suggest().asks();
        Long seedId = asks.isEmpty() ? null : openConversation(runId, context.evaluation, context.primary).id();
        try {
            if (seedId != null) {
                runs.discardAfterCleanup(seedId);
            }
            if (!runs.recordStep(runId, new StepResult(step.id(), step.action().key(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
                seedId, null))) {
                return null;
            }
            if (seedId != null) {
                pastAsks.seed(context.evaluation, context.primary, seedId, asks);
            }
            Instant deadline = deadline(context, startedAt);
            Attempt attempt = new Attempt(seedId, 0);
            finishUnattended(step, context, attempt, unattended.runSuggestion(context.evaluation, deadline, attempt.observed), deadline);
            return new StepResult(step.id(), step.action().key(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), seedId, null);
        } finally {
            context.seedLeft |= seedId != null && !conversations.dropConversation(context.evaluation, seedId);
        }
    }


    /** 대화의 자리에 이 실행의 번호를 적어 연다. 번호를 단계에 적기 전에 멈춰도 다시 비우기가 찾는다. */
    private Conversation openConversation(Long runId, CurrentUser evaluation, Agent primary) {
        return runs.openConversation(runId, false, null, () -> chat.startEmpty(evaluation, primary.code()));
    }


    /** 사람 없는 일의 판정을 단계에 옮기고, 통과면 기대한 뜻을 이어 본다. */
    private void finishUnattended(Step step, Context context, Attempt attempt, UnattendedOutcome outcome, Instant deadline) {
        attempt.end(outcome.verdict().status(), outcome.verdict().reason());
        if (attempt.status == ScenarioStepStatus.PASSED && step.expect().meaning() != null) {
            String meaning = outcome.stored().isEmpty() ? step.expect().meaning() : step.expect().meaning() + "\n" + outcome.stored();
            checkMeaning(meaning, outcome.answer(), context, attempt, deadline);
        }
    }


    private long userMessages(CurrentUser evaluation, Long conversationId) {
        return chat.history(evaluation, conversationId, MessageCursor.ALL).messages().stream()
            .map(ChatMessage::role)
            .filter(role -> role == MessageRole.USER)
            .count();
    }


    /** 단계 상한과 실행 마감 가운데 이른 것이다. */
    private static Instant deadline(Context context, Instant startedAt) {
        Instant stepEnd = startedAt.plus(Duration.ofMinutes(context.definition.stepTimeoutMinutes()));
        return context.runDeadline != null && context.runDeadline.isBefore(stepEnd) ? context.runDeadline : stepEnd;
    }


    private void send(Step step, Context context, Attempt attempt, Instant deadline) {
        Long conversationId = context.conversation.id();
        TurnOutcome outcome = driver.send(context.evaluation, conversationId, step.send(), List.of(), deadline);
        if (outcome == TurnOutcome.TIMED_OUT) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            return;
        }
        if (outcome != TurnOutcome.DONE) {
            attempt.end(ScenarioStepStatus.ERROR, RUN_FAILED);
            return;
        }
        if (!settle(context, deadline)) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            return;
        }
        if (runFailed(context, attempt)) {
            return;
        }
        context.shown = followUps.list(context.evaluation).stream()
            .filter(card -> conversationId.equals(card.conversationId()) && card.status() == FollowUpStatus.PROPOSED)
            .filter(card -> context.seen.add(card.publicId()))
            .toList();
    }


    /** 앞 단계에 뜬 카드에서 단추를 누른다. 그 카드가 없거나 이미 눌렸으면 누르지 않고 실패다. */
    private void press(Step step, Context context, Attempt attempt, Instant deadline) {
        Optional<FollowUpSnapshot> card = context.shown.stream().findFirst().flatMap(shown -> current(context, shown.publicId()));
        if (card.isEmpty() || card.get().status() != FollowUpStatus.PROPOSED) {
            attempt.observed.add(card.map(found -> "status=" + found.status()).orElse("card=none"));
            attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
            return;
        }
        UUID cardId = card.get().publicId();
        Long conversationId = context.conversation.id();
        try {
            context.pressed = "accept".equals(step.press().value())
                ? followUps.accept(context.evaluation, cardId)
                : followUps.reject(context.evaluation, cardId);
        } catch (RuntimeException ex) {
            log.warn("시나리오의 카드를 누르지 못했다 followUpId={}", cardId, ex);
            attempt.observed.add("press=failed");
            attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
            return;
        }
        context.shown = List.of();
        Instant graceEnd = clock.instant().plus(EvalRunner.CARD_FOLLOW_UP_GRACE);
        driver.waitUntil(graceEnd.isBefore(deadline) ? graceEnd : deadline, () -> observer.roots(conversationId).size() > attempt.rootsBefore);
        if (!settle(context, deadline)) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            return;
        }
        runFailed(context, attempt);
    }


    /** 이 단계에 새로 생긴 대화 실행이 성공하지 못했으면 카드가 맞아도 실패로 닫는다. 보내기는 실행이 실패해도 루트가 생기면 끝남으로 돌아온다. */
    private boolean runFailed(Context context, Attempt attempt) {
        List<TurnObservation> turns = observer.observe(context.evaluation, context.conversation.id(), false).turns();
        Optional<String> failed = turns.stream().skip(attempt.rootsBefore)
            .map(TurnObservation::executionStatus)
            .filter(status -> !"SUCCEEDED".equals(status))
            .findFirst();
        failed.ifPresent(status -> {
            attempt.observed.add("run=" + status);
            attempt.end(ScenarioStepStatus.FAILED, RUN_FAILED);
        });
        return failed.isPresent();
    }


    /** 단계의 기대를 관측값과 비교한다. 카드와 상태가 먼저고, 뜻은 그 뒤에 모델로 본다. */
    private void check(Step step, Context context, Attempt attempt, Instant deadline) {
        ScenarioDefinition.Expect expect = step.expect();
        if (expect.card() != null) {
            attempt.observed.add(context.shown.isEmpty() ? "card=none" : "card=" + ScenarioDefinition.FOLLOW_UP);
            if (context.shown.isEmpty()) {
                attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
                return;
            }
        }
        if (expect.cardStatus() != null) {
            // 목록은 열린 줄과 제안만 돌려준다. 거절로 닫힌 카드는 누르기가 돌려준 상태로 본다
            String status = Optional.ofNullable(context.pressed)
                .map(pressed -> current(context, pressed.publicId()).orElse(pressed))
                .map(card -> card.status().name())
                .orElse("none");
            attempt.observed.add("status=" + status);
            if (!expect.cardStatus().equals(status)) {
                attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
                return;
            }
        }
        if (expect.meaning() != null) {
            List<TurnObservation> turns = observer.observe(context.evaluation, attempt.conversationId, false).turns();
            String answer = turns.size() > attempt.rootsBefore ? turns.getLast().answer() : "";
            checkMeaning(expect.meaning(), answer, context, attempt, deadline);
        }
    }


    /** 답이 기대한 뜻인지 모델로 본다. 볼 답이 없으면 판정하지 않고 실패다. */
    private void checkMeaning(String meaning, String answer, Context context, Attempt attempt, Instant deadline) {
        if (answer.isBlank()) {
            attempt.observed.add("answer=none");
            attempt.end(ScenarioStepStatus.FAILED, NO_ANSWER);
            return;
        }
        // 판정도 단계 상한 안에 끝나야 한다. 이미 지났으면 판정하지 않고, 판정 중에 지나면 결과와 상관없이 시간 초과다
        if (!clock.instant().isBefore(deadline)) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            return;
        }
        Optional<ScenarioJudgement> judged = judge.matches(context.runId, context.evaluation, context.primary, meaning, answer);
        if (judged.isEmpty()) {
            attempt.end(ScenarioStepStatus.ERROR, JUDGE_FAILED);
            return;
        }
        if (clock.instant().isAfter(deadline)) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
            return;
        }
        ScenarioJudgement judgement = judged.get();
        attempt.observed.add("meaning=" + (judgement.match() ? "일치" : "다름"));
        if (!judgement.reason().isEmpty()) {
            attempt.observed.add(MEANING_REASON + judgement.reason());
        }
        if (!judgement.match()) {
            attempt.end(ScenarioStepStatus.FAILED, MEANING);
        }
    }


    /** 대화에 도는 turn 이 없고 위임 결과가 전해질 때까지 기다린다. 마감이 지나면 멈춘다. */
    private boolean settle(Context context, Instant deadline) {
        Long conversationId = context.conversation.id();
        boolean settled = driver.waitUntil(deadline, () -> !driver.running(conversationId) && observer.delegationSettled(conversationId));
        if (!settled) {
            driver.stopConversation(context.evaluation, conversationId);
        }
        return settled;
    }


    private Optional<FollowUpSnapshot> current(Context context, UUID cardId) {
        return followUps.list(context.evaluation).stream().filter(card -> card.publicId().equals(cardId)).findFirst();
    }


    private static List<String> expected(Step step) {
        ScenarioDefinition.Expect expect = step.expect();
        return Stream.of(step.press() == null ? null : "press=" + step.press().card() + ":" + step.press().value(),
            step.brief() == null ? null : "userMessages=0",
            step.task() != null && expect.equals(ScenarioDefinition.Expect.NONE) ? "shellNotice=없음" : null,
            expect.writes() == null ? null : "writes=" + expect.writes(),
            expect.newFollowUps() == null ? null : "newFollowUps=" + expect.newFollowUps(),
            expect.toolsSucceeded().isEmpty() ? null : "toolsSucceeded=" + String.join(",", expect.toolsSucceeded()),
            expect.card() == null ? null : "card=" + expect.card(),
            expect.cardStatus() == null ? null : "status=" + expect.cardStatus(),
            expect.meaning() == null ? null : "meaning=" + expect.meaning()).filter(Objects::nonNull).toList();
    }


    /** 실행 한 번이 단계 사이에 넘기는 값이다. */
    @RequiredArgsConstructor
    private static final class Context {
        private final Long runId;
        private final CurrentUser evaluation;
        private final Agent primary;
        private final Conversation conversation;
        private final ScenarioDefinition definition;
        private final Instant runDeadline;
        private final Set<UUID> seen = new HashSet<>();
        /** 브리핑과 예약 작업 단계가 쓴 평가 사용자의 기본 대화다. 그런 단계가 없으면 null 이다. */
        private Conversation room;
        /** 평가 session 밖에서 모델을 부른 단계가 있는가. 있으면 그 호출을 세지 못한다. */
        private boolean outsideSession;
        /** 지난 부탁을 담은 대화를 지우지 못했다. */
        private boolean seedLeft;
        private List<FollowUpSnapshot> shown = List.of();
        private FollowUpSnapshot pressed;
    }

    /** 단계 하나가 도는 동안 모으는 값이다. */
    @RequiredArgsConstructor
    private static final class Attempt {
        private final Long conversationId;
        private final int rootsBefore;
        private final List<String> observed = new ArrayList<>();
        private ScenarioStepStatus status = ScenarioStepStatus.PASSED;
        private String reason;


        private void end(ScenarioStepStatus ended, String why) {
            status = ended;
            reason = why;
        }
    }
}
