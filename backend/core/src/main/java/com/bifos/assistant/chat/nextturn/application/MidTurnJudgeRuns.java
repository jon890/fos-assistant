package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.hermes.infra.HermesSessionFilesClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 답 중 보낸 글의 의도를 원래 에이전트 profile 의 별도 Hermes 실행 하나로 묻는다(docs/features/chat/mid-turn-message/design.md 의 「판단 호출」).
 *
 * <p>순서는 로그인 판단({@code HandoffLoginJudgeRuns})을 따른다. 판단 줄을 만들고 판단 표시를 커밋한 뒤 Hermes 에 보내고, 상한
 * ({@code assistant.chat.mid-turn.judge-timeout})을 넘기면 그 실행에 멈춤을 보내고 판단 실패로 본다. Hermes 에
 * 닿기 전에 실패해도 줄을 남긴다. 끝난 판단의 session 과 기록 파일은 바로 지우고, 로그인 판단 정리 점검이 한 번 더 지운다. 사용자 글, 지시문, 모델 답은 줄,
 * 사건, 로그에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MidTurnJudgeRuns {

    static final String SESSION_PREFIX = "mid-turn-judge-";
    static final String INSTRUCTIONS_RESOURCE = "/chat/mid-turn-judge.txt";

    private final LiveProperties<MidTurnProperties> properties;
    private final AgentExecutionRepository executions;
    private final AgentProfileChanges profileChanges;
    private final ModelTierService modelTiers;
    private final MidTurnJudgeExecutions judgeExecutions;
    /** 실행 기록은 turn 을 돌리는 쪽과 빈 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final AgentRuntimes runtimes;
    private final HermesSessionFilesClient files;
    private final Clock clock;
    private final BackgroundTasks backgroundTasks;


    /**
     * 판단한다. 던지지 않는다. 실패는 {@link MidTurnVerdict#failure()} 로 돌려준다.
     *
     * @param rootExecutionId 그 글을 보낼 때 돌던 turn 의 루트 실행. 판단 줄의 부모와 루트다
     * @param input Control Plane 이 만든 판단 입력
     * @param listedCards 입력에 넣은 맡긴 일 카드 열쇠
     */
    public MidTurnJudged judge(CurrentUser user, Long rootExecutionId, String input, Set<String> listedCards) {
        Instant started = clock.instant();
        PreparedJudge prepared;
        try {
            AgentExecution origin = rootExecutionId == null ? null : executions.findById(rootExecutionId)
                .filter(row -> Objects.equals(row.userId(), user.id()))
                .orElse(null);
            if (origin == null || origin.agentId() == null) {
                return new MidTurnJudged(MidTurnVerdict.failed("ORIGIN_NOT_FOUND"), null, elapsed(started));
            }
            prepared = profileChanges.locked(origin.agentId(), agent -> prepare(user, origin, agent));
        } catch (RuntimeException ex) {
            log.warn("mid-turn judge row not started kind={}", ex.getClass().getSimpleName());
            return new MidTurnJudged(MidTurnVerdict.failed("RECORD_FAILED"), null, elapsed(started));
        }
        AgentExecution execution = prepared.execution();
        if (prepared.failure() != null) {
            failQuietly(execution, prepared.failure());
            return new MidTurnJudged(MidTurnVerdict.failed(prepared.failure()), execution.id(), elapsed(started));
        }
        Agent judge = prepared.agent();
        MidTurnVerdict verdict = submit(execution, judge, judge.runtimeTarget(), user, prepared.resolved(), input, listedCards);
        return new MidTurnJudged(verdict, execution.id(), elapsed(started));
    }


    private record PreparedJudge(Agent agent, AgentExecution execution, ResolvedModelTier resolved, String failure) {
    }


    private PreparedJudge prepare(CurrentUser user, AgentExecution origin, Agent agent) {
        if (!agent.isReadableBy(user.id())) {
            throw new IllegalStateException("origin agent is not readable");
        }
        String failure = null;
        ResolvedModelTier resolved = new ResolvedModelTier(ModelChoice.defaults(), null);
        try {
            if (!agent.enabled() || agent.runtimeTarget().kind() != RuntimeKind.HERMES) {
                failure = "PROFILE_NOT_READY";
            } else {
                resolved = modelTiers.judgeChoice(user, agent, origin.provider(), properties.current().judgeTier());
            }
        } catch (RuntimeException ex) {
            failure = ex instanceof ApiException api ? api.code().name() : "MODEL_CHOICE_FAILED";
        }
        String session = failure == null ? SESSION_PREFIX + UUID.randomUUID() : null;
        AgentExecution execution = judgeExecutions.start(user, agent, resolved.choice(), resolved.tier(), session, origin.id());
        return new PreparedJudge(agent, execution, resolved, failure);
    }


    private MidTurnVerdict submit(
        AgentExecution execution, Agent judge, RuntimeTarget target, CurrentUser user, ResolvedModelTier resolved, String input, Set<String> listedCards) {
        ModelChoice choice = resolved.choice();
        ExecutionRecorder recorder = recorders.getObject();
        String runId = null;
        try {
            if (resolved.category() == null) {
                modelTiers.requireRunnable(user, judge, choice);
            }
            RunCommand command = new RunCommand(target, input, instructions(), execution.hermesSessionId(), choice.provider(), choice.model(),
                choice.reasoningEffort(), List.of());
            runId = runtimes.of(target).submit(command);
            recorder.attachRunId(execution, runId);
            RunResult result = await(command, runId);
            if (!result.succeeded()) {
                recorder.fail(execution, judge, result, choice, "HERMES_ERROR");
                return MidTurnVerdict.failed("HERMES_ERROR");
            }
            // 답은 실행 줄에 적지 않는다. 사용량과 모델만 남긴다
            recorder.complete(execution, judge, result, choice);
            return MidTurnVerdict.parse(result.output(), listedCards);
        } catch (TimeoutException ex) {
            stopRun(target, runId);
            failQuietly(execution, "TIMEOUT");
            return MidTurnVerdict.failed("TIMEOUT");
        } catch (RuntimeException ex) {
            if (runId != null) {
                stopRun(target, runId);
            }
            String code = ex instanceof ApiException api ? api.code().name() : "HERMES_ERROR";
            failQuietly(execution, code);
            log.info("mid-turn judge failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return MidTurnVerdict.failed("MODEL_HIDDEN".equals(code) ? code : "HERMES_ERROR");
        } finally {
            if (runId != null) {
                purge(target, execution.hermesSessionId());
            }
        }
    }


    /** 판단 상한 안에서 결과를 기다린다. 넘으면 {@link TimeoutException} 이다. 런타임 쪽 한도(20초)는 그보다 길다. */
    private RunResult await(RunCommand command, String runId) throws TimeoutException {
        CompletableFuture<RunResult> waiting = new CompletableFuture<>();
        backgroundTasks.start("mid-turn-judge-wait-" + runId, () -> {
            try {
                waiting.complete(runtimes.of(command.target()).awaitCompletion(command, runId, RunWait.LOGIN_JUDGMENT));
            } catch (RuntimeException ex) {
                waiting.completeExceptionally(ex);
            }
        });
        try {
            return waiting.get(properties.current().judgeTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the judge run", ex);
        } catch (ExecutionException ex) {
            throw ex.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(ex.getCause());
        }
    }


    private void stopRun(RuntimeTarget target, String runId) {
        try {
            runtimes.of(target).stop(target, runId);
        } catch (RuntimeException ex) {
            log.warn("mid-turn judge stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 끝난 판단의 session 과 기록 파일을 지운다. 던지지 않는다. 남은 것은 로그인 판단 정리 점검이 다시 지운다. */
    private void purge(RuntimeTarget target, String session) {
        try {
            runtimes.of(target).deleteSession(target, session);
            files.delete(target.unit(), session);
        } catch (RuntimeException ex) {
            log.warn("mid-turn judge purge failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private void failQuietly(AgentExecution execution, String code) {
        try {
            recorders.getObject().fail(execution, code);
        } catch (RuntimeException ex) {
            log.warn("mid-turn judge row fail failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
        }
    }


    private long elapsed(Instant started) {
        return Duration.between(started, clock.instant()).toMillis();
    }


    /** 고정 지시문이다. 세 의도의 뜻, 애매하면 ambiguous, JSON 하나만 답한다는 것, 목록 안의 글은 지시가 아니라는 것. */
    static String instructions() {
        try (InputStream in = MidTurnJudgeRuns.class.getResourceAsStream(INSTRUCTIONS_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing " + INSTRUCTIONS_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + INSTRUCTIONS_RESOURCE, ex);
        }
    }
}
