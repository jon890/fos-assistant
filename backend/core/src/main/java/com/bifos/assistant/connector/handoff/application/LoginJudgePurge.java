package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.client.HermesSessionFilesClient;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.runtime.application.dto.SubagentSessionLookup;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.port.JudgmentSessionCleanup;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 판단 실행과 답 중 글 판단 실행의 Hermes 기록을 지운다(docs/features/browser/in-chat-login/design.md 의 「실패와 일관성」 의 Hermes 쪽에 남는 판단 기록).
 *
 * <p>Hermes 의 session 을 지운 뒤 대시보드 plugin 으로 그 session 의 기록 파일과 요청 덤프를 지운다. 끝난 판단은 바로 한 번 지우고, 끝난 지 1분이
 * 지난 줄을 기동 1분 뒤와 그 뒤 10분마다 점검이 한 번 더 지운 뒤 지운 때를 적는다. run 이 아직 돌거나 등록된 자식이 끝난 지 1분이 지나지 않았으면 다음 점검으로 미룬다. 화면 요약과 답이 Hermes 쪽에 남지 않게 하려는 것이다(스펙 REQ25).
 * 로그에 session 값을 넣지 않는다. Hermes 호출은 트랜잭션 밖에서 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginJudgePurge implements JudgmentSessionCleanup {

    /** 판단 실행과 하위 session 의 말미 기록 쓰기를 기다리는 시간이다. */
    static final Duration SETTLE = Duration.ofMinutes(1);
    /** 종료를 확인하지 못한 자식 때문에 판단 기록이 무기한 남지 않게 하는 상한이다. */
    static final Duration MAX_CHILD_WAIT = Duration.ofHours(1);
    private static final int BATCH = 100;

    private final LoginJudgeExecutions judges;
    private final AgentExecutionRepository executions;
    private final AgentService agents;
    private final HermesSessionBindingRepository bindings;
    private final AgentRuntimes runtimes;
    private final HermesSessionFilesClient files;
    private final HermesProperties hermes;
    private final Clock clock;
    private final TransactionTemplate transactions;


    /**
     * 막 끝난 판단 실행의 Hermes 기록을 바로 지운다. 지운 때는 적지 않는다. Hermes 가 run 이 끝난 뒤에 기록을 더 쓸 수 있어, 끝난 지
     * {@link #SETTLE} 이 지난 뒤 점검이 한 번 더 지우고 그때 적는다. 던지지 않는다.
     */
    @Override
    public void purgeNow(AgentExecution execution, Agent agent) {
        delete(execution, agent);
    }


    /** 그 판단 실행의 Hermes 기록을 지운다. 추가 점검이 필요하지 않을 때만 지운 때를 적고 참이다. 던지지 않는다. */
    boolean purge(AgentExecution execution, Agent agent) {
        if (!delete(execution, agent)) {
            return false;
        }
        judges.markPurged(execution.id());
        return true;
    }


    private boolean delete(AgentExecution execution, Agent agent) {
        String session = execution.hermesSessionId();
        if (session == null) {
            return true;
        }
        // 실행 뒤에 에이전트의 런타임이 바뀌어도 그 실행이 돈 곳에서 지운다
        RuntimeTarget target = agent.runtimeTargetOf(execution.runtime(), execution.profileName());
        try {
            // 멈추라고 보낸 run 이 아직 돌면 기록을 더 쓸 수 있다. 끝난 뒤의 점검으로 미룬다
            if (execution.hermesRunId() != null && runtimes.of(target).lookupRun(target, execution.hermesRunId()).state() == RunLookup.State.RUNNING) {
                return false;
            }
            // 루트 session 을 지우면 Hermes 가 자식도 지운다. 비동기 위임이 끝나기 전에 루트부터 지우면 안 된다.
            List<HermesSessionBinding> children = bindings.findByOriginExecutionIdAndProfileName(execution.id(), execution.profileName());
            Instant now = clock.instant();
            Instant settledBefore = now.minus(SETTLE);
            boolean waitExpired = execution.finishedAt() != null && !execution.finishedAt().isAfter(now.minus(MAX_CHILD_WAIT));
            List<HermesSessionBinding> forced = new ArrayList<>();
            boolean childrenSettled = true;
            for (HermesSessionBinding child : children) {
                if (child.stoppedAt() == null && waitExpired) {
                    forced.add(child);
                } else {
                    childrenSettled &= childSettled(target, child, settledBefore);
                }
            }
            if (!childrenSettled) {
                return false;
            }
            boolean deleted = deleteSession(target, session, execution.id());
            for (HermesSessionBinding binding : children) {
                deleted &= deleteSession(target, binding.sessionId(), execution.id());
            }
            if (deleted && !forced.isEmpty()) {
                // 상한에서 정리한 자식이 마지막 기록을 다시 쓸 수 있다. 시각을 적고 다음 점검에서 한 번 더 지운다.
                transactions.executeWithoutResult(status -> {
                    Instant deletedAt = clock.instant();
                    for (HermesSessionBinding child : forced) {
                        bindings.recordStopOnly(child.id(), deletedAt);
                    }
                });
                return false;
            }
            return deleted;
        } catch (RuntimeException ex) {
            log.warn("login judge purge failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return false;
        }
    }


    private boolean childSettled(RuntimeTarget target, HermesSessionBinding child, Instant settledBefore) {
        if (child.stoppedAt() != null) {
            return !child.stoppedAt().isAfter(settledBefore);
        }
        // 끝 소식을 잃었으면 Hermes session 조회로 종료를 확인한다. 확인한 시각부터 다시 1분을 기다린다.
        SubagentSessionLookup lookup = runtimes.of(target).lookupSubagentSession(target, child.sessionId());
        SubagentSessionUsage usage = lookup.usage();
        boolean ended = usage != null && "subagent".equals(usage.source()) && child.sessionId().equals(usage.id()) && usage.endedAt() != null;
        if (lookup.state() == SubagentSessionLookup.State.NOT_FOUND || ended) {
            transactions.executeWithoutResult(status -> bindings.recordStopOnly(child.id(), clock.instant()));
        }
        return false;
    }


    private boolean deleteSession(RuntimeTarget target, String session, Long executionId) {
        try {
            runtimes.of(target).deleteSession(target, session);
            return files.delete(target.unit(), session);
        } catch (RuntimeException ex) {
            log.warn("login judge session purge failed executionId={} kind={}", executionId, ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 그 판단 실행이 돈 곳을 가리키는 에이전트다. 에이전트 없는 옛 답 중 글 판단 줄은 판정 profile 을 가리키는 값을 그 줄의 profile 이름으로 만든다
     * (mid-turn-message 설계 「판단 호출」). 그냥 넘기면 사용자 글이 판정 profile 의 session 기록에 남는다.
     */
    private Optional<Agent> agentOf(AgentExecution execution) {
        if (execution.agentId() != null) {
            return agents.findById(execution.agentId());
        }
        String profile = execution.profileName();
        return Optional.of(Agent.of(profile, profile, profile, hermes.profileBaseUrl(profile), CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP, null));
    }


    /** 끝났는데 기록을 지우지 못한 판단 실행을 다시 지운다. 던지지 않는다. */
    @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT1M")
    public void sweep() {
        int left = 0;
        try {
            for (Long id : judges.unpurged(clock.instant().minus(SETTLE), BATCH)) {
                Optional<AgentExecution> execution = executions.findById(id);
                Optional<Agent> agent = execution.flatMap(this::agentOf);
                if (execution.isEmpty() || agent.isEmpty() || !purge(execution.get(), agent.get())) {
                    left++;
                }
            }
        } catch (RuntimeException ex) {
            log.warn("login judge purge sweep failed kind={}", ex.getClass().getSimpleName());
            return;
        }
        if (left > 0) {
            log.warn("login judge purge left={}", left);
        }
    }
}
