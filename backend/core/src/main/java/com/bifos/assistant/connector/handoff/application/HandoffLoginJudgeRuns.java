package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.connector.handoff.config.LoginJudgeProperties;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 로그인 화면 판단을 Hermes 실행 하나로 묻는다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION31, DECISION32).
 *
 * <p>그 로그인 넘기기를 낸 실행(origin 실행)의 에이전트 profile 로, Control Plane 이 정한 새 session 에서 돈다. 실행 줄은 대화 없이 만들고 Hermes 에
 * 보내기 전에 판단 표시를 커밋해 기록을 정리할 수 있게 한다. 도구는 일반 실행과 같은 권한을 따른다. 20초 안에 끝나지 않으면 멈추라고 보내고 실패로 보며, 원격 run 이 끝날 때까지 사용자 실행 자리를 쥔다. 실행 줄과
 * 사용량만 남기고 입력과 답은 실행 줄, 사건, 로그에 넣지 않는다. 끝난 판단은 session 과 기록 파일을 바로 지우고, 점검이 1분 뒤에 한 번 더 지운다. 멈춘 판단은 점검만 지운다.
 * 트랜잭션 밖에서 부른다.
 *
 * <p>사람이 로그인 카드에서 「그만할래요」 를 누르면 그 넘기기의 도는 판단만 멈추라고 보낸다({@link #stopFor}). 대화의 다른 실행은 건드리지 않는다
 * (in-chat-login 설계 「PR8 로그인에서 기다리던 작업만 그만두기」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandoffLoginJudgeRuns implements LoginJudgeRuns {

    private static final String SESSION_PREFIX = "login-judge-";

    private final AgentExecutionRepository executions;
    private final AgentService agents;
    private final AgentProfileChanges profileChanges;
    private final AppUserRepository users;
    private final ModelTierService modelTiers;
    private final LoginJudgeExecutions judges;
    /** 실행 기록은 넘기기와 로그인 진행 기록을 거쳐 이 판단으로 돌아오는 빈 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final AgentRuntimes runtimes;
    private final LoginJudgePurge purge;
    private final LoginJudgeProperties properties;
    private final UserExecutionLimiter limiter;
    /** 보내는 중이거나 결과를 기다리는 판단이다. 키는 판단 실행 번호다. */
    private final Map<Long, RunningJudge> running = new ConcurrentHashMap<>();


    /**
     * 보내는 중이거나 결과를 기다리는 판단 하나다. 보내기 전부터 등록해, 보내는 동안 온 멈춤 요청을 남겨 두었다가 run 번호를 받는 즉시 멈춘다(rule-68).
     */
    private static final class RunningJudge {

        private final Long originExecutionId;
        private final RuntimeTarget target;
        private String runId;
        private boolean stopped;


        private RunningJudge(Long originExecutionId, RuntimeTarget target) {
            this.originExecutionId = originExecutionId;
            this.target = target;
        }


        /** 멈춤을 남긴다. 이미 보낸 run 이면 그 번호를, 아직 보내기 전이면 null 을 준다. */
        private synchronized String stop() {
            stopped = true;
            return runId;
        }


        /** 보내기 전에 멈춤이 왔는가. */
        private synchronized boolean stopped() {
            return stopped;
        }


        /** 받은 run 번호를 적는다. 그사이 멈춤이 왔으면 참이라 부르는 쪽이 곧바로 멈춘다. */
        private synchronized boolean started(String id) {
            runId = id;
            return stopped;
        }
    }


    @Override
    public Optional<String> run(LoginJudgeRun run) {
        ExecutionRecorder recorder = recorders.getObject();
        Optional<AgentExecution> origin = executions.findById(run.originExecutionId()).filter(found -> Objects.equals(found.userId(), run.userId()));
        Optional<Agent> agent = origin.map(AgentExecution::agentId).flatMap(agents::findById);
        Optional<CurrentUser> user = users.findById(run.userId())
            .map(found -> new CurrentUser(found.id(), found.email(), found.displayName(), found.groupId(), found.role()));
        if (agent.isEmpty() || user.isEmpty() || agent.get().runtimeTarget().kind() != RuntimeKind.HERMES) {
            log.info("login judge skipped reason=origin");
            return Optional.empty();
        }
        PreparedJudge prepared;
        try {
            prepared = profileChanges.locked(agent.get().id(), current -> {
                if (!current.isReadableBy(user.get().id()) || !current.enabled() || current.runtimeTarget().kind() != RuntimeKind.HERMES) {
                    throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no runnable agent for judgment");
                }
                ResolvedModelTier resolved = modelTiers.judgeChoice(user.get(), current, origin.orElseThrow().provider(), properties.judgeTier());
                AgentExecution execution = recorder.startJudgment(user.get(), current, resolved.choice(), resolved.tier(), SESSION_PREFIX + UUID.randomUUID(),
                    run.child() ? ExecutionAdmission.CHILD : ExecutionAdmission.BACKGROUND, origin.orElseThrow());
                return new PreparedJudge(current, execution, resolved);
            });
        } catch (RuntimeException ex) {
            // 사용자 실행 한도(USER_BUSY)나 칸 해석 실패다. 판단 실패로 본다
            log.info("login judge not started code={}", ex instanceof ApiException api ? api.code().name() : ex.getClass().getSimpleName());
            return Optional.empty();
        }
        AgentExecution execution = prepared.execution();
        try {
            judges.markJudge(execution.id());
        } catch (RuntimeException ex) {
            // 판단 표시가 없으면 session 정리 대상에서 빠진다. 보내지 않는다
            recorder.fail(execution, "LOGIN_JUDGE_MARK_FAILED");
            log.warn("login judge mark failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
        return submit(recorder, execution, prepared.agent(), user.get(), prepared.resolved(), run);
    }


    private record PreparedJudge(Agent agent, AgentExecution execution, ResolvedModelTier resolved) {
    }


    /**
     * 그 실행이 낸 로그인 넘기기의 도는 판단 run 에 멈추라고 보낸다. 멈춘 run 은 결과를 기다리던 쪽이 실패로 남기고 기록을 지운다. 보내지 못하면 로그만 남긴다.
     * 판단은 20초 상한이 있어 그대로 두어도 끝난다.
     */
    public void stopFor(Long originExecutionId) {
        running.values().stream()
            .filter(judge -> Objects.equals(judge.originExecutionId, originExecutionId))
            .forEach(judge -> {
                String runId = judge.stop();
                if (runId != null) {
                    stopRun(judge.target, runId);
                }
            });
    }


    private void stopRun(RuntimeTarget target, String runId) {
        try {
            runtimes.of(target).stop(target, runId);
        } catch (RuntimeException ex) {
            log.warn("login judge stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private Optional<String> submit(ExecutionRecorder recorder, AgentExecution execution, Agent agent, CurrentUser user, ResolvedModelTier resolved, LoginJudgeRun run) {
        String runId = null;
        boolean awaited = false;
        RunningJudge judge = new RunningJudge(run.originExecutionId(), agent.runtimeTarget());
        running.put(execution.id(), judge);
        try {
            // 실행 줄을 먼저 만들고 숨긴 모델인지 본다. 거절해도 그 오류 코드로 실패한 줄이 남는다
            if (resolved.category() == null) {
                modelTiers.requireRunnable(user, agent, resolved.choice());
            }
            if (judge.stopped()) {
                // 보내기 전에 사람이 로그인을 그만뒀다
                recorder.fail(execution, "LOGIN_JUDGE_STOPPED");
                return Optional.empty();
            }
            RunCommand command = new RunCommand(agent.runtimeTarget(), run.input(), run.instructions(), execution.hermesSessionId(),
                resolved.choice().provider(), resolved.choice().model(), resolved.choice().reasoningEffort());
            runId = runtimes.of(command.target()).submit(command);
            if (judge.started(runId)) {
                // 보내는 동안 사람이 로그인을 그만뒀다. 기다리는 쪽이 멈춘 결과를 받는다
                stopRun(agent.runtimeTarget(), runId);
            }
            recorder.attachRunId(execution, runId);
            RunResult result = runtimes.of(command.target()).awaitCompletion(command, runId, RunWait.LOGIN_JUDGMENT);
            awaited = true;
            if (!result.succeeded()) {
                recorder.fail(execution, agent, result, resolved.choice(), result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase());
                return Optional.empty();
            }
            // 답은 실행 줄에 적지 않는다. 사용량과 모델만 남긴다
            recorder.complete(execution, agent, result, resolved.choice());
            return Optional.ofNullable(result.output());
        } catch (RuntimeException ex) {
            if (runId != null && !awaited) {
                // 결과를 받지 못한 판단 run 은 대화가 없어 대화 멈추기로 멈추지 않는다. 멈추라고 보내고 끝날 때까지 사용자 자리를 쥔다(ADR-069)
                limiter.holdUntilRemoteEnds(user.id(), execution.id(), agent.runtimeTarget(), runId, false);
            }
            try {
                recorder.fail(execution, ex instanceof ApiException api ? api.code().name() : "LOGIN_JUDGE_FAILED");
            } catch (RuntimeException failure) {
                log.warn("login judge row fail failed executionId={} kind={}", execution.id(), failure.getClass().getSimpleName());
            }
            log.info("login judge failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            running.remove(execution.id());
            if (awaited) {
                purge.purgeNow(execution, agent);
            }
        }
    }
}
