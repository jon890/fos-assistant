package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.connector.handoff.config.LoginJudgeProperties;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ModelAnswer;
import com.bifos.assistant.usage.execution.application.dto.ModelQuestion;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ModelAskCancelled;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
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
    /** 결과를 받지 못한 실행 가운데 시간 초과와 연결 실패의 오류 코드다. */
    private static final Set<String> NO_ANSWER = Set.of(ErrorCode.HERMES_RUN_TIMEOUT.name(), ErrorCode.HERMES_UNAVAILABLE.name(), ErrorCode.REMOTE_RUN_LOST.name());
    private static final String SCREEN_EFFORT = "medium";

    private final AgentExecutionRepository executions;
    private final AgentService agents;
    private final AgentProfileChanges profileChanges;
    private final AppUserRepository users;
    private final ModelTierService modelTiers;
    private final LoginJudgeExecutions judges;
    /** 실행 기록은 넘기기와 로그인 진행 기록을 거쳐 이 판단으로 돌아오는 빈 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final ModelAskRuns asks;
    private final LoginJudgePurge purge;
    private final LoginJudgeProperties properties;
    private final ModelProviderDeclarations providers;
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
        return Optional.ofNullable(ask(run).text());
    }


    @Override
    public LoginJudgeAnswer ask(LoginJudgeRun run) {
        ExecutionRecorder recorder = recorders.getObject();
        Optional<AgentExecution> origin = executions.findById(run.originExecutionId()).filter(found -> Objects.equals(found.userId(), run.userId()));
        Optional<Agent> agent = origin.map(AgentExecution::agentId).flatMap(agents::findById);
        Optional<CurrentUser> user = users.findById(run.userId())
            .map(found -> new CurrentUser(found.id(), found.email(), found.displayName(), found.groupId(), found.role()));
        if (agent.isEmpty() || user.isEmpty() || agent.get().runtimeTarget().kind() != RuntimeKind.HERMES) {
            log.info("login judge skipped reason=origin");
            return LoginJudgeAnswer.NONE;
        }
        PreparedJudge prepared;
        try {
            prepared = profileChanges.locked(agent.get().id(), current -> {
                if (!current.isReadableBy(user.get().id()) || !current.enabled() || current.runtimeTarget().kind() != RuntimeKind.HERMES) {
                    throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no runnable agent for judgment");
                }
                ResolvedModelTier resolved = withScreenEffort(run,
                    modelTiers.judgeChoice(user.get(), current, origin.orElseThrow().provider(), properties.judgeTier()));
                AgentExecution execution = recorder.startJudgment(user.get(), current, resolved.choice(), resolved.tier(),
                    run.toolless() ? RunSession.newMoneyJudgeSession() : SESSION_PREFIX + UUID.randomUUID(),
                    run.child() ? ExecutionAdmission.CHILD : ExecutionAdmission.BACKGROUND, origin.orElseThrow(), resolved.quotaScope(false));
                return new PreparedJudge(current, execution, resolved);
            });
        } catch (RuntimeException ex) {
            // 사용자 실행 한도(USER_BUSY)나 칸 해석 실패다. 판단 실패로 본다
            log.info("login judge not started code={}", ex instanceof ApiException api ? api.code().name() : ex.getClass().getSimpleName());
            return LoginJudgeAnswer.NONE;
        }
        AgentExecution execution = prepared.execution();
        try {
            judges.markJudge(execution.id());
        } catch (RuntimeException ex) {
            // 판단 표시가 없으면 session 정리 대상에서 빠진다. 보내지 않는다
            recorder.fail(execution, "LOGIN_JUDGE_MARK_FAILED");
            log.warn("login judge mark failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return LoginJudgeAnswer.NONE;
        }
        return submit(execution, prepared.agent(), user.get(), prepared.resolved(), run);
    }


    private ResolvedModelTier withScreenEffort(LoginJudgeRun run, ResolvedModelTier resolved) {
        ModelChoice choice = resolved.choice();
        if (!run.loginScreen() || choice.reasoningEffort() == null
            || ModelChoice.REASONING_EFFORTS.indexOf(choice.reasoningEffort()) <= ModelChoice.REASONING_EFFORTS.indexOf(SCREEN_EFFORT)
            || providers.cachedByHermesProvider(choice.provider())
                .flatMap(provider -> provider.model(choice.model()))
                .filter(model -> model.efforts().contains(SCREEN_EFFORT)).isEmpty()) {
            return resolved;
        }
        return new ResolvedModelTier(ModelChoice.of(choice.provider(), choice.model(), SCREEN_EFFORT), resolved.tier(), resolved.category());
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
                    asks.stopQuietly(judge.target, runId);
                }
            });
    }


    private LoginJudgeAnswer submit(AgentExecution execution, Agent agent, CurrentUser user, ResolvedModelTier resolved, LoginJudgeRun run) {
        RunningJudge judge = new RunningJudge(run.originExecutionId(), agent.runtimeTarget());
        running.put(execution.id(), judge);
        ModelAnswer<String> answer;
        try {
            // 결과를 받지 못하면 멈추라고 보내고 끝날 때까지 사용자 자리를 쥔다(ADR-069)
            answer = asks.ask(
                new ModelQuestion(execution, agent, resolved.choice(), RunWait.LOGIN_JUDGMENT, null, UnfinishedRun.HOLD_SLOT, null, "LOGIN_JUDGE_FAILED"),
                () -> command(judge, execution, agent, user, resolved, run),
                runId -> {
                    if (judge.started(runId)) {
                        // 보내는 동안 사람이 로그인을 그만뒀다. 기다리는 쪽이 멈춘 결과를 받는다
                        asks.stopQuietly(judge.target, runId);
                    }
                }, Function.identity());
        } finally {
            running.remove(execution.id());
        }
        // 끝난 판단에 멈춤을 보내지 않게 도는 목록에서 뺀 뒤 기록을 지운다
        if (answer.result() != null) {
            purge.purgeNow(execution, agent);
        }
        return unanswered(judge, answer) ? LoginJudgeAnswer.UNANSWERED : LoginJudgeAnswer.of(answer.value());
    }


    /**
     * 물었지만 시간 초과나 연결 실패로 결과를 받지 못했는가. 실패로 끝난 실행은 한도, 잔액, 없는 모델이 섞여 있고 글로 나누지 않으므로 들지 않는다. 사람이 멈춘 판단과
     * 거절당한 요청도 다시 물어도 소용없거나 한도를 더 밀어붙이므로 들지 않는다.
     */
    private static boolean unanswered(RunningJudge judge, ModelAnswer<String> answer) {
        return !judge.stopped() && answer.result() == null && !answer.rejected() && answer.failureCode() != null && NO_ANSWER.contains(answer.failureCode());
    }


    private RunCommand command(RunningJudge judge, AgentExecution execution, Agent agent, CurrentUser user, ResolvedModelTier resolved, LoginJudgeRun run) {
        // 실행 줄을 먼저 만들고 숨긴 모델인지 본다. 거절해도 그 오류 코드로 실패한 줄이 남는다
        if (resolved.category() == null) {
            modelTiers.requireRunnable(user, agent, resolved.choice());
        }
        if (judge.stopped()) {
            // 보내기 전에 사람이 로그인을 그만뒀다
            throw new ModelAskCancelled("LOGIN_JUDGE_STOPPED");
        }
        return new RunCommand(agent.runtimeTarget(), run.input(), run.instructions(), execution.hermesSessionId(),
            resolved.choice().provider(), resolved.choice().model(), resolved.choice().reasoningEffort());
    }
}
