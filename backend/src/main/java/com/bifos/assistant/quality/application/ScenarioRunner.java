package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.quality.application.ScenarioMeaningJudge.JudgeFailed;
import com.bifos.assistant.quality.application.ScenarioMeaningJudge.Verdict;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 시나리오 한 번을 끝까지 돌린다(docs/features/admin/scenario-checks/README.md 의 "실행 한 번의 흐름").
 *
 * <p>평가 전용 사용자의 새 대화 하나에서 단계를 정의 순서대로 돌린다. 말은 사람이 보낸 질문과 같은 {@link ChatService#send} 길로 보내고, 카드는 웹의
 * 단추가 부르는 서비스로 누른다. 단계가 통과하지 못하면 남은 단계는 보내지 않는다. 마지막 답이 맞아도 앞 단계의 실패는 실패다. 카드를 다시 누르지 않는다.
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

    private final ScenarioRuns runs;
    private final QualityRunRepository rows;
    private final EvalCleaner cleaner;
    private final DeployCheckCleaner conversations;
    private final DeployCheckObserver observer;
    private final TurnDriver driver;
    private final EvaluationUserService evaluationUsers;
    private final AppUserRepository users;
    private final ChatService chat;
    private final FollowUpService followUps;
    private final ScenarioMeaningJudge judge;
    private final BackgroundTasks background;
    private final Clock clock;


    /** 시나리오 줄 하나를 요청 밖에서 돌린다. 줄은 {@link ScenarioRuns#open} 이 먼저 만든다. */
    void launch(Long runId, Long evaluationUserId, ScenarioDefinition definition) {
        background.start("scenario-run-" + runId, () -> run(runId, evaluationUserId, definition));
    }


    /** 단계를 차례로 돌리고, 대화가 만든 것을 비운 뒤 줄을 끝낸다. 도중의 예외는 그 단계를 실행 오류로 닫는다. */
    void run(Long runId, Long evaluationUserId, ScenarioDefinition definition) {
        CurrentUser evaluation = null;
        Conversation conversation = null;
        Instant startedAt = clock.instant();
        try {
            cleaner.recleanFinished();
            evaluation = EvaluationUserService.asCurrentUser(users.findById(evaluationUserId).orElseThrow());
            Agent primary = evaluationUsers.primaryAgent(evaluation).orElseThrow(() -> new IllegalStateException("evaluation user has no primary agent"));
            conversation = chat.startEmpty(evaluation, primary.code());
            Instant runDeadline = rows.findById(runId).map(QualityRun::deadlineAt).orElse(null);
            Context context = new Context(evaluation, primary, conversation, definition, runDeadline);
            for (Step step : definition.steps()) {
                StepResult result = runStep(runId, step, context);
                if (result == null || !runs.record(runId, result, context.judgeCalls)) {
                    // 마감으로 줄이 이미 끝났다. 끝낸 쪽이 단계를 끊김으로 닫았다
                    break;
                }
                context.judgeCalls = 0;
                if (result.status() != ScenarioStepStatus.PASSED) {
                    break;
                }
            }
        } catch (RuntimeException ex) {
            log.error("시나리오가 도중에 멈췄다 runId={}", runId, ex);
            if (conversation == null) {
                // 대화를 열기 전에 멈추면 단계가 모두 미실행으로만 남아 까닭이 보이지 않는다. 첫 단계를 실행 오류로 적는다
                Step first = definition.steps().getFirst();
                runs.record(runId, new StepResult(first.id(), first.action(), ScenarioStepStatus.ERROR, RUN_FAILED, expected(first), List.of(), startedAt,
                    clock.instant(), null, null), 0);
            }
        } finally {
            finish(runId, evaluation, conversation, startedAt);
        }
    }


    /** 대화의 카드를 닫고 만든 것을 비운 뒤 줄을 끝낸다. 통과한 실행은 대화를 지우고, 실패한 실행은 보관 기간 동안 남긴다. */
    private void finish(Long runId, CurrentUser evaluation, Conversation conversation, Instant startedAt) {
        boolean cleaned = conversation == null;
        try {
            if (conversation != null) {
                Long conversationId = conversation.id();
                if (!driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE), () -> !driver.running(conversationId))) {
                    driver.stopConversation(evaluation, conversationId);
                }
                cleaned = cleaner.cleanQuestion(evaluation, conversationId, startedAt, null);
            }
        } catch (RuntimeException ex) {
            cleaned = false;
            log.warn("시나리오 대화를 비우지 못했다 runId={}", runId, ex);
        }
        try {
            QualityRun run = runs.finish(runId, cleaned);
            if (conversation != null && run.status() == QualityRunStatus.PASSED && conversations.dropConversation(evaluation, conversation.id())) {
                runs.dropLinks(runId, Set.of(conversation.publicId()));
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
        Long conversationId = context.conversation.id();
        UUID conversationPublicId = context.conversation.publicId();
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        if (!runs.record(runId, new StepResult(step.id(), step.action(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
            conversationId, conversationPublicId), 0)) {
            return null;
        }
        Instant deadline = startedAt.plus(Duration.ofMinutes(context.definition.stepTimeoutMinutes()));
        if (context.runDeadline != null && context.runDeadline.isBefore(deadline)) {
            deadline = context.runDeadline;
        }
        Attempt attempt = new Attempt(observer.roots(conversationId).size());
        if (step.send() != null) {
            send(step, context, attempt, deadline);
        } else {
            press(step, context, attempt, deadline);
        }
        if (attempt.status == ScenarioStepStatus.PASSED) {
            check(step, context, attempt);
        }
        return new StepResult(step.id(), step.action(), attempt.status, attempt.reason, expected, attempt.observed, startedAt, clock.instant(), conversationId,
            conversationPublicId);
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
            if ("accept".equals(step.press().value())) {
                followUps.accept(context.evaluation, cardId);
            } else {
                followUps.reject(context.evaluation, cardId);
            }
        } catch (RuntimeException ex) {
            log.warn("시나리오의 카드를 누르지 못했다 followUpId={}", cardId, ex);
            attempt.observed.add("press=failed");
            attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
            return;
        }
        context.pressed = cardId;
        context.shown = List.of();
        Instant graceEnd = clock.instant().plus(EvalRunner.CARD_FOLLOW_UP_GRACE);
        driver.waitUntil(graceEnd.isBefore(deadline) ? graceEnd : deadline, () -> observer.roots(conversationId).size() > attempt.rootsBefore);
        if (!settle(context, deadline)) {
            attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
        }
    }


    /** 단계의 기대를 관측값과 비교한다. 카드와 상태가 먼저고, 뜻은 그 뒤에 모델로 본다. */
    private void check(Step step, Context context, Attempt attempt) {
        ScenarioDefinition.Expect expect = step.expect();
        if (expect.card() != null) {
            attempt.observed.add(context.shown.isEmpty() ? "card=none" : "card=" + ScenarioDefinition.FOLLOW_UP);
            if (context.shown.isEmpty()) {
                attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
                return;
            }
        }
        if (expect.cardStatus() != null) {
            String status = Optional.ofNullable(context.pressed).flatMap(id -> current(context, id)).map(card -> card.status().name()).orElse("none");
            attempt.observed.add("status=" + status);
            if (!expect.cardStatus().equals(status)) {
                attempt.end(ScenarioStepStatus.FAILED, CARD_MISMATCH);
                return;
            }
        }
        if (expect.meaning() != null) {
            List<TurnObservation> turns = observer.observe(context.evaluation, context.conversation.id(), false).turns();
            String answer = turns.size() > attempt.rootsBefore ? turns.getLast().answer() : "";
            if (answer.isBlank()) {
                attempt.observed.add("answer=none");
                attempt.end(ScenarioStepStatus.FAILED, NO_ANSWER);
                return;
            }
            try {
                context.judgeCalls++;
                Verdict verdict = judge.judge(context.evaluation, context.primary, expect.meaning(), answer);
                attempt.observed.add("meaning=" + (verdict.match() ? "일치" : "다름") + ": " + verdict.reason());
                if (!verdict.match()) {
                    attempt.end(ScenarioStepStatus.FAILED, MEANING);
                }
            } catch (JudgeFailed ex) {
                log.warn("시나리오 단계의 뜻을 판정하지 못했다 step={}", step.id(), ex);
                attempt.end(ScenarioStepStatus.ERROR, JUDGE_FAILED);
            }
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
        List<String> expected = new ArrayList<>();
        if (step.press() != null) {
            expected.add("press=" + step.press().card() + ":" + step.press().value());
        }
        if (step.expect().card() != null) {
            expected.add("card=" + step.expect().card());
        }
        if (step.expect().cardStatus() != null) {
            expected.add("status=" + step.expect().cardStatus());
        }
        if (step.expect().meaning() != null) {
            expected.add("meaning=" + step.expect().meaning());
        }
        return expected;
    }


    /** 실행 한 번이 단계 사이에 넘기는 값이다. */
    private static final class Context {
        private final CurrentUser evaluation;
        private final Agent primary;
        private final Conversation conversation;
        private final ScenarioDefinition definition;
        private final Instant runDeadline;
        private final Set<UUID> seen = new HashSet<>();
        private List<FollowUpSnapshot> shown = List.of();
        private UUID pressed;
        private int judgeCalls;


        private Context(CurrentUser evaluation, Agent primary, Conversation conversation, ScenarioDefinition definition, Instant runDeadline) {
            this.evaluation = evaluation;
            this.primary = primary;
            this.conversation = conversation;
            this.definition = definition;
            this.runDeadline = runDeadline;
        }
    }

    /** 단계 하나가 도는 동안 모으는 값이다. */
    private static final class Attempt {
        private final int rootsBefore;
        private final List<String> observed = new ArrayList<>();
        private ScenarioStepStatus status = ScenarioStepStatus.PASSED;
        private String reason;


        private Attempt(int rootsBefore) {
            this.rootsBefore = rootsBefore;
        }


        private void end(ScenarioStepStatus ended, String why) {
            status = ended;
            reason = why;
        }
    }
}
