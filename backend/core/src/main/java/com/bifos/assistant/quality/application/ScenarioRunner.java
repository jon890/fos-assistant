package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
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
import com.bifos.assistant.shared.error.ApiException;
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
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시나리오 한 번을 끝까지 돌린다(docs/features/admin/scenario-checks/README.md 의 "실행 한 번의 흐름").
 *
 * <p>평가 전용 사용자의 새 대화 하나에서 단계를 정의 순서대로 돌린다. 말은 사람이 보낸 질문과 같은 {@link ChatService#send} 길로 보내고, 카드는 웹의
 * 단추가 부르는 서비스로 누른다. 답의 뜻은 도구 없는 모델 호출 한 번으로 판정한다. 단계가 통과하지 못하면 남은 단계는 보내지 않는다. 마지막 답이 맞아도 앞 단계의 실패는 실패다. 카드를 다시 누르지 않는다.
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
    /** 뜻 판정 입력의 첫 줄이다. 가짜 Hermes 가 이 표지를 보고 답을 고른다. */
    static final String PROMPT_MARK = "[시나리오 의미 판정]";
    private static final String INVALID_OUTPUT = "SCENARIO_JUDGE_INVALID";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EvalRuns runs;
    private final QualityRunRepository rows;
    private final EvalCleaner cleaner;
    private final DeployCheckCleaner conversations;
    private final DeployCheckObserver observer;
    private final TurnDriver driver;
    private final EvaluationUserService evaluationUsers;
    private final AppUserRepository users;
    private final ChatService chat;
    private final FollowUpService followUps;
    private final ExecutionRecorder executions;
    private final AgentRuntimes runtimes;
    private final ModelTierService modelTiers;
    private final BackgroundTasks background;
    private final Clock clock;


    /** 시나리오 줄 하나를 요청 밖에서 돌린다. 줄은 {@link EvalRuns#openScenario} 이 먼저 만든다. */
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
            Context context = new Context(runId, evaluation, primary, conversation, definition, runDeadline);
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
            if (conversation == null) {
                // 대화를 열기 전에 멈추면 단계가 모두 미실행으로만 남아 까닭이 보이지 않는다. 첫 단계를 실행 오류로 적는다
                Step first = definition.steps().getFirst();
                runs.recordStep(runId, new StepResult(first.id(), first.action(), ScenarioStepStatus.ERROR, RUN_FAILED, expected(first), List.of(), startedAt,
                    clock.instant(), null, null));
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
                // 마감으로 이미 끝난 줄이면 끝난 시각까지만 찾아, 그 뒤 시작한 다음 실행의 대화 칸 빈 예약 작업을 보관하지 않는다
                Instant endedAt = rows.findById(runId).filter(run -> !run.running()).map(QualityRun::finishedAt).orElse(null);
                cleaned = cleaner.cleanQuestion(evaluation, conversationId, startedAt, endedAt);
            }
        } catch (RuntimeException ex) {
            cleaned = false;
            log.warn("시나리오 대화를 비우지 못했다 runId={}", runId, ex);
        }
        try {
            QualityRun run = runs.finishScenario(runId, cleaned);
            if (conversation != null && run.status() == QualityRunStatus.PASSED && conversations.dropConversation(evaluation, conversation.id())) {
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
        Long conversationId = context.conversation.id();
        UUID conversationPublicId = context.conversation.publicId();
        Instant startedAt = clock.instant();
        List<String> expected = expected(step);
        if (!runs.recordStep(runId, new StepResult(step.id(), step.action(), ScenarioStepStatus.RUNNING, null, expected, List.of(), startedAt, null,
            conversationId, conversationPublicId))) {
            return null;
        }
        if (context.conversation.hermesSessionId() == null) {
            runs.markConversation(runId, context.conversation);
        }
        Instant stepEnd = startedAt.plus(Duration.ofMinutes(context.definition.stepTimeoutMinutes()));
        Instant deadline = context.runDeadline != null && context.runDeadline.isBefore(stepEnd) ? context.runDeadline : stepEnd;
        Attempt attempt = new Attempt(observer.roots(conversationId).size());
        if (step.send() != null) {
            send(step, context, attempt, deadline);
        } else {
            press(step, context, attempt, deadline);
        }
        if (attempt.status == ScenarioStepStatus.PASSED) {
            check(step, context, attempt, deadline);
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
            List<TurnObservation> turns = observer.observe(context.evaluation, context.conversation.id(), false).turns();
            String answer = turns.size() > attempt.rootsBefore ? turns.getLast().answer() : "";
            if (answer.isBlank()) {
                attempt.observed.add("answer=none");
                attempt.end(ScenarioStepStatus.FAILED, NO_ANSWER);
                return;
            }
            try {
                // 판정도 단계 상한 안에 끝나야 한다. 이미 지났으면 판정하지 않고, 판정 중에 지나면 결과와 상관없이 시간 초과다
                Verdict verdict = clock.instant().isBefore(deadline) ? judge(context, expect.meaning(), answer) : null;
                if (verdict == null || clock.instant().isAfter(deadline)) {
                    attempt.end(ScenarioStepStatus.TIMED_OUT, TIMED_OUT);
                    return;
                }
                // 모델의 설명은 답을 그대로 인용할 수 있어 저장하지 않는다. 결과에는 일치 여부만 남긴다
                attempt.observed.add("meaning=" + (verdict.match() ? "일치" : "다름"));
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
        ScenarioDefinition.Expect expect = step.expect();
        return Stream.of(step.press() == null ? null : "press=" + step.press().card() + ":" + step.press().value(),
            expect.card() == null ? null : "card=" + expect.card(),
            expect.cardStatus() == null ? null : "status=" + expect.cardStatus(),
            expect.meaning() == null ? null : "meaning=" + expect.meaning()).filter(Objects::nonNull).toList();
    }


    /**
     * 답이 기대한 뜻인지 모델에 한 번 묻는다. 평가 사용자의 기본 에이전트로 대화 없는 실행 하나를 돌리고, 도구를 쓰지 말고 한 줄 JSON 만 답하게 한다. 실행 줄은
     * 실패해도 남긴다. 판정이 실패하면 제품 실패가 아니라 실행 오류이므로 {@link JudgeFailed} 를 던진다.
     */
    private Verdict judge(Context context, String expectedMeaning, String answer) {
        CurrentUser evaluation = context.evaluation;
        Agent agent = context.primary;
        AgentExecution execution = null;
        String runId = null;
        String session = null;
        boolean awaited = false;
        try {
            ResolvedModelTier resolved = modelTiers.detachedChoice(evaluation, agent);
            session = runs.newModelSession(context.runId);
            execution = executions.startDetached(evaluation, agent, resolved.choice(), resolved.tier(), session, ExecutionAdmission.BACKGROUND);
            // 실행 줄을 먼저 만들고 그룹이 숨긴 모델인지 본다. 거절해도 그 오류 코드로 실패한 줄이 남는다
            modelTiers.requireRunnable(evaluation, agent, resolved.choice());
            RunCommand command = new RunCommand(agent.runtimeTarget(), prompt(expectedMeaning, answer), null, session,
                resolved.choice().provider(), resolved.choice().model(), resolved.choice().reasoningEffort());
            executions.markSubmitted(execution);
            runId = runtimes.of(command.target()).submit(command);
            executions.attachRunId(execution, runId);
            RunResult result = runtimes.of(command.target()).awaitCompletion(command, runId);
            awaited = true;
            if (!result.succeeded()) {
                executions.fail(execution, agent, result, resolved.choice(), result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase());
                throw new JudgeFailed("the judge run did not succeed", null);
            }
            Verdict verdict = parse(result.output());
            if (verdict == null) {
                executions.fail(execution, agent, result, resolved.choice(), INVALID_OUTPUT);
                throw new JudgeFailed("the judge answer is not the expected JSON", null);
            }
            executions.complete(execution, agent, result, resolved.choice());
            return verdict;
        } catch (JudgeFailed ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (runId != null && !awaited) {
                // 결과를 받지 못한 판정 실행은 대화가 없어 대화 멈추기로 멈추지 않는다. 슬롯을 놓은 뒤에도 돌지 않게 여기서 멈춘다
                try {
                    runtimes.of(agent.runtimeTarget()).stop(agent.runtimeTarget(), runId);
                } catch (RuntimeException stopFailure) {
                    log.warn("결과를 받지 못한 시나리오 판정 실행을 멈추지 못했다 runId={}", runId, stopFailure);
                }
            }
            if (execution != null) {
                try {
                    executions.fail(execution, ex instanceof ApiException api ? api.code().name() : INVALID_OUTPUT);
                } catch (RuntimeException failure) {
                    log.warn("시나리오 판정 실행 줄을 실패로 남기지 못했다 executionId={}", execution.id(), failure);
                }
            }
            throw new JudgeFailed("the judge run failed", ex);
        } finally {
            if (session != null) {
                try {
                    runtimes.of(agent.runtimeTarget()).deleteSession(agent.runtimeTarget(), session);
                } catch (RuntimeException ex) {
                    log.warn("시나리오 판정 session을 지우지 못했다 runId={}", context.runId, ex);
                }
            }
        }
    }


    private static String prompt(String expectedMeaning, String answer) {
        return PROMPT_MARK + "\n도구를 쓰지 말고 아래 답이 기대한 뜻과 같은지만 판정한다. 표현이 달라도 뜻이 같으면 일치다."
            + "\n{\"match\": true 또는 false, \"reason\": \"한 문장 근거\"} 한 줄 JSON 만 답한다.\n\n기대한 뜻: " + expectedMeaning
            + "\n\n답:\n" + answer;
    }


    /** 답에서 첫 JSON 객체를 읽는다. 형식이 틀리면 null 이다. */
    private static Verdict parse(String output) {
        if (output == null) {
            return null;
        }
        int start = output.indexOf('{');
        int end = output.lastIndexOf('}');
        if (start < 0 || end < start) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(output.substring(start, end + 1));
            if (!node.path("match").isBoolean()) {
                return null;
            }
            return new Verdict(node.path("match").asBoolean());
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 뜻 판정 결과다. 모델의 설명은 읽지만 저장하지 않는다. */
    private record Verdict(boolean match) {
    }

    /** 판정 모델이 답하지 못했거나 형식이 틀렸다. */
    private static final class JudgeFailed extends RuntimeException {

        private JudgeFailed(String message, Throwable cause) {
            super(message, cause);
        }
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
        private List<FollowUpSnapshot> shown = List.of();
        private FollowUpSnapshot pressed;
    }

    /** 단계 하나가 도는 동안 모으는 값이다. */
    @RequiredArgsConstructor
    private static final class Attempt {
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
