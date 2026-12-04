package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.infra.HermesSessionFilesClient;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 로그인 판단 실행의 Hermes 기록을 지운다(docs/features/browser/in-chat-login/design.md 의 「실패와 일관성」 의 Hermes 쪽에 남는 판단 기록).
 *
 * <p>Hermes 의 session 을 지운 뒤 대시보드 plugin 으로 그 session 의 기록 파일과 요청 덤프를 지우고, 둘 다 되면 실행 줄에 지운 때를 적는다. 하나라도
 * 실패하거나 Control Plane 이 다시 떠 남은 줄은 기동 1분 뒤와 그 뒤 10분마다 다시 지운다. 화면 요약과 답이 Hermes 쪽에 남지 않게 하려는 것이다(스펙 REQ25).
 * 로그에 session 값을 넣지 않는다. 트랜잭션 밖에서 돈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginJudgePurge {

    /** 끝난 뒤 이만큼 지난 판단 실행만 점검이 지운다. 멈추라고 보낸 실행이 아직 기록을 쓸 수 있다. */
    static final Duration SETTLE = Duration.ofMinutes(1);
    private static final int BATCH = 100;

    private final LoginJudgeExecutions judges;
    private final AgentExecutionRepository executions;
    private final AgentService agents;
    private final AgentRuntimes runtimes;
    private final HermesSessionFilesClient files;
    private final Clock clock;


    /** 그 판단 실행의 Hermes 기록을 지운다. 다 지웠으면 참이다. 던지지 않는다. */
    public boolean purge(AgentExecution execution, Agent agent) {
        String session = execution.hermesSessionId();
        if (session == null) {
            judges.markPurged(execution.id());
            return true;
        }
        try {
            runtimes.of(agent.runtimeTarget()).deleteSession(agent.runtimeTarget(), session);
            if (!files.delete(agent.runtimeTarget().unit(), session)) {
                return false;
            }
            judges.markPurged(execution.id());
            return true;
        } catch (RuntimeException ex) {
            log.warn("login judge purge failed executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 끝났는데 기록을 지우지 못한 판단 실행을 다시 지운다. 던지지 않는다. */
    @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT1M")
    public void sweep() {
        int left = 0;
        try {
            for (Long id : judges.unpurged(clock.instant().minus(SETTLE), BATCH)) {
                Optional<AgentExecution> execution = executions.findById(id);
                Optional<Agent> agent = execution.map(AgentExecution::agentId).flatMap(agents::findById);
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
