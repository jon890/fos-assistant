package com.bifos.assistant.chat.modelask.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelAskOrigin.LoginScreen;
import com.bifos.assistant.chat.modelask.application.dto.OpenedAsk;
import com.bifos.assistant.chat.modelask.domain.type.ModelAskKind;
import com.bifos.assistant.chat.modelask.domain.type.ModelAskKind.Habit;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.port.JudgmentSessionCleanup;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 대화 turn 이나 위임이 아니라 모델에게 한 번 묻고 끝나는 실행을 처음부터 끝까지 돌린다. 화면 판단, 답 중 글 판단, 요약, 추천 질문, 뜻 판정이 쓴다.
 *
 * <p>모델 정하기, 실행 줄 만들기, 보내기, 기다리기, 시간 초과와 거절, 멈추기, 실행 줄 끝내기를 맡는다. 부르는 쪽은 지시문과 입력, 답 읽기만 갖는다. 자리마다 다른
 * 시간 제한과 실패 코드는 {@link ModelAskKind} 가 갖는다. 입력과 답은 실행 줄, 사건, 로그에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelAskRuns {

    /** {@link ModelAsk#answerLimit()} 안에 답이 오지 않은 실행의 오류 코드다. */
    public static final String TIMED_OUT = "TIMEOUT";
    private static final String STOPPED = "LOGIN_JUDGE_STOPPED";
    /** 결과를 받지 못한 실행 가운데 시간 초과와 연결 실패의 오류 코드다. */
    private static final Set<String> NO_ANSWER = Set.of(
        TIMED_OUT, ErrorCode.HERMES_RUN_TIMEOUT.name(), ErrorCode.HERMES_UNAVAILABLE.name(), ErrorCode.REMOTE_RUN_LOST.name());

    private final ModelAskRows rows;
    private final ModelAskSubmission submission;
    private final ModelTierService modelTiers;
    private final PersonalRunFailures personalFailures;
    private final LostRunRelease lostRunRelease;
    private final DeployIntake intake;
    /** 실행 기록은 로그인 판단과 답 중 글 판단을 거쳐 이 빈으로 돌아오는 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final JudgmentSessionCleanup cleanup;
    /** 보내는 중이거나 결과를 기다리는 화면 판단이다. 키는 판단 실행 번호다. */
    private final Map<Long, Progress> judging = new ConcurrentHashMap<>();


    /**
     * 보내는 중이거나 결과를 기다리는 물음 하나다. 보내기 전부터 등록해, 보내는 동안 온 멈춤 요청을 남겨 두었다가 run 번호를 받는 즉시 멈춘다(rule-68).
     */
    @RequiredArgsConstructor
    private static final class Progress {

        /** 화면 판단을 부른 실행. 다른 물음이면 null 이다 */
        private final Long originExecutionId;
        private final RuntimeTarget target;
        private String runId;
        private boolean stopped;
        /** 결과를 받았는가. 받은 뒤 실행 줄을 끝내다 실패해도 참이다. 묻는 스레드만 쓴다 */
        private boolean received;


        /** 멈춤을 남긴다. 이미 보낸 run 이면 그 번호를, 아직 보내기 전이면 null 을 준다. */
        private synchronized String stop() {
            stopped = true;
            return runId;
        }


        private synchronized boolean stopped() {
            return stopped;
        }


        /** 받은 run 번호를 적는다. 그사이 멈춤이 왔으면 참이라 부르는 쪽이 곧바로 멈춘다. */
        private synchronized boolean started(String id) {
            runId = id;
            return stopped;
        }
    }

    /** 보내기 전에 사람이 그만뒀다. */
    private static final class StoppedBeforeSubmit extends RuntimeException {
    }


    /**
     * 한 번 묻고 답을 읽어 실행 줄까지 끝낸다. 던지지 않고 실패를 {@link ModelAnswer#failureCode()} 로 돌려준다. 답 글은 실행 줄에 적지 않고 사용량과
     * 모델만 남긴다.
     */
    public <T> ModelAnswer<T> ask(ModelAsk<T> ask) {
        ModelAskKind kind = ask.origin().kind();
        OpenedAsk opened;
        try {
            opened = rows.open(ask);
        } catch (RuntimeException ex) {
            // 사용자 실행 한도(USER_BUSY)나 모델 해석 실패다. 남길 실행 줄이 없다
            return ModelAnswer.notPrepared(null, codeOf(kind, ex), ex);
        }
        AgentExecution execution = opened.execution();
        if (opened.failureCode() != null) {
            failQuietly(execution, opened.failureCode());
            return ModelAnswer.notPrepared(execution.id(), opened.failureCode(), opened.cause());
        }
        Progress progress = new Progress(
            ask.origin() instanceof LoginScreen login ? login.execution().id() : null, opened.agent().runtimeTarget());
        ModelAnswer<T> answer;
        if (progress.originExecutionId != null) {
            judging.put(execution.id(), progress);
        }
        try {
            answer = submit(ask, opened, progress);
        } finally {
            judging.remove(execution.id());
        }
        // 끝난 판단에 멈춤을 보내지 않게 도는 목록에서 뺀 뒤 기록을 지운다
        if (kind.has(Habit.PURGES_WHEN_ANSWERED) && progress.received || kind.has(Habit.PURGES_WHEN_SUBMITTED) && execution.hermesRunId() != null) {
            cleanup.purgeNow(execution, opened.agent());
        }
        return answer;
    }


    /**
     * 그 실행이 부른 화면 판단 가운데 도는 것에 멈추라고 보낸다. 멈춘 run 은 결과를 기다리던 쪽이 실패로 남긴다. 보내지 못하면 로그만 남긴다. 판단은 20초 상한이
     * 있어 그대로 두어도 끝난다.
     */
    public void stopFor(Long originExecutionId) {
        judging.values().stream()
            .filter(progress -> Objects.equals(progress.originExecutionId, originExecutionId))
            .forEach(progress -> {
                String runId = progress.stop();
                if (runId != null) {
                    submission.stopQuietly(progress.target, runId);
                }
            });
    }


    private <T> ModelAnswer<T> submit(ModelAsk<T> ask, OpenedAsk opened, Progress progress) {
        ModelAskKind kind = ask.origin().kind();
        AgentExecution execution = opened.execution();
        String code;
        RuntimeException cause;
        try {
            RunResult result = submission.run(execution, prepared(ask, opened, progress), kind, ask.answerLimit().get(), runId -> {
                if (progress.started(runId)) {
                    // 보내는 동안 사람이 그만뒀다. 기다리는 쪽이 멈춘 결과를 받는다
                    submission.stopQuietly(progress.target, runId);
                }
            });
            progress.received = true;
            return finish(ask, opened, result);
        } catch (StoppedBeforeSubmit ex) {
            code = STOPPED;
            cause = ex;
        } catch (AnswerTimedOut ex) {
            code = TIMED_OUT;
            cause = ex;
        } catch (RuntimeException ex) {
            code = codeOf(kind, ex);
            cause = ex;
            log.info("모델에게 한 번 묻는 실행이 실패했다 executionId={} code={} kind={}", execution.id(), code, ex.getClass().getSimpleName());
        }
        failQuietly(execution, code);
        boolean unanswered = !progress.stopped() && !progress.received && !(cause instanceof HermesRequestRejected) && NO_ANSWER.contains(code);
        return ModelAnswer.failed(execution.id(), code, cause, unanswered);
    }


    /** 보낼 실행을 만들고 보내기 직전의 확인을 한다. 실행 줄을 먼저 만들었으므로 거절해도 그 오류 코드로 실패한 줄이 남는다. */
    private RunCommand prepared(ModelAsk<?> ask, OpenedAsk opened, Progress progress) {
        ModelAskKind kind = ask.origin().kind();
        Agent agent = opened.agent();
        ModelChoice choice = opened.choice();
        if (kind.has(Habit.CHECKS_HIDDEN_MODEL) && opened.started().model().category() == null) {
            modelTiers.requireRunnable(ask.user(), agent, choice);
        }
        if (progress.stopped()) {
            throw new StoppedBeforeSubmit();
        }
        RunCommand command = new RunCommand(
            agent.runtimeTarget(), ask.input(), ask.instructions().get(), opened.session(), choice.provider(), choice.model(), choice.reasoningEffort());
        if (kind.submitLabel() != null) {
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계)
            intake.checkSubmit(kind.submitLabel());
        }
        if (kind.has(Habit.RELEASES_LOST_RUNS)) {
            lostRunRelease.beforeSubmit(command);
        }
        if (kind.has(Habit.MARKS_SUBMITTED)) {
            recorders.getObject().markSubmitted(opened.execution());
        }
        return command;
    }


    /** 받은 결과로 실행 줄을 끝내고 답을 읽는다. */
    private <T> ModelAnswer<T> finish(ModelAsk<T> ask, OpenedAsk opened, RunResult result) {
        ModelAskKind kind = ask.origin().kind();
        ExecutionRecorder recorder = recorders.getObject();
        AgentExecution execution = opened.execution();
        Agent agent = opened.agent();
        ModelChoice choice = opened.choice();
        boolean blank = kind.has(Habit.FAILS_ON_BLANK) && result.succeededWithoutAnswer();
        if (!result.succeeded() || blank) {
            String code = blank ? kind.unreadableCode() : failedRunCode(kind, result);
            recorder.fail(execution, agent, result, choice, code);
            if (kind.has(Habit.HANDLES_PERSONAL_FAILURE)) {
                personalFailures.handle(opened.started(), agent.id(), execution.id(), result);
            }
            return ModelAnswer.failed(execution.id(), code, null, false);
        }
        if (kind.unreadableCode() == null) {
            recorder.complete(execution, agent, result, choice);
            return ModelAnswer.answered(execution.id(), ask.reader().apply(result.output()));
        }
        T value = ask.reader().apply(result.output());
        if (value == null) {
            recorder.fail(execution, agent, result, kind.has(Habit.UNREADABLE_WITHOUT_CHOICE) ? null : choice, kind.unreadableCode());
            return ModelAnswer.failed(execution.id(), kind.unreadableCode(), null, false);
        }
        try {
            recorder.complete(execution, agent, result, choice);
        } catch (RuntimeException ex) {
            if (!kind.has(Habit.KEEPS_ANSWER_WHEN_UNSAVED)) {
                throw ex;
            }
            log.warn("답은 읽었지만 실행 줄을 끝내지 못했다 executionId={}", execution.id(), ex);
        }
        return ModelAnswer.answered(execution.id(), value);
    }


    private static String failedRunCode(ModelAskKind kind, RunResult result) {
        if (kind.failedRunCode() != null) {
            return kind.failedRunCode();
        }
        if (kind.has(Habit.NAMES_BLOCKED_PROVIDER) && result.providerBlocked()) {
            return ErrorCode.PROVIDER_BLOCKED.name();
        }
        return result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
    }


    private static String codeOf(ModelAskKind kind, RuntimeException ex) {
        return ex instanceof ApiException api ? api.code().name() : kind.errorCode();
    }


    /** 결과 없이 끝난 실행 줄을 실패로 남긴다. 남기지 못하면 로그만 남긴다. */
    private void failQuietly(AgentExecution execution, String code) {
        try {
            recorders.getObject().fail(execution, code);
        } catch (RuntimeException ex) {
            log.warn("모델에게 한 번 묻는 실행 줄을 실패로 남기지 못했다 executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
        }
    }
}
