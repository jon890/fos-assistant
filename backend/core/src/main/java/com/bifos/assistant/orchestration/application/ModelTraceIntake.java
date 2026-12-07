package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.application.dto.ModelTraceRecord;
import com.bifos.assistant.orchestration.infra.HermesSessionBindingRepository;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.RunningExecutionRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * plugin 이 보낸 모델 왕복과 턴 종료 표식을 실행에 붙인다(docs/features/admin/response-time-trends/design.md 「PR2에서 모델 왕복을 보낸다」).
 *
 * <p>실행은 토큰이 증명한 profile 안에서만 찾는다. 실제 session 이 루트와 다르면 Hermes 내장 하위 에이전트이고, 그 profile 에 등록된 session
 * 이며 등록의 루트가 서명한 루트와 같을 때만 등록의 origin 실행에 붙인다. 등록이 없으면 루트의 보고로 되돌려 붙이지 않고 버린다. 실제 session
 * 이 루트면 {@link RunTraceIntake} 처럼 호출이 시작한 시각에 그 루트 session 으로 돌던 실행이 하나일 때만 그 실행에 붙인다. 끝난 실행도
 * 후보에 든다. 로그인 판단 실행은 버린다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ModelTraceIntake {

    private final HermesSessionBindingRepository bindings;
    private final RunningExecutionRepository executions;
    private final LoginJudgeExecutions judges;
    private final ModelTraceWriter writer;


    /**
     * @param profileName 토큰이 증명한 profile
     * @return 새로 저장한 기록의 수
     */
    public int receive(String profileName, List<ModelTraceRecord> records) {
        int accepted = 0;
        int dropped = 0;
        for (ModelTraceRecord record : records) {
            try {
                if (receive(profileName, record)) {
                    accepted++;
                } else {
                    dropped++;
                }
            } catch (RuntimeException ex) {
                dropped++;
                log.warn("모델 왕복 하나를 옮기지 못했다 profile={} reason={}", profileName, ex.getClass().getSimpleName());
            }
        }
        if (dropped > 0) {
            log.info("실행에 붙이지 않은 모델 왕복이 있다 profile={} dropped={}", profileName, dropped);
        }
        return accepted;
    }


    private boolean receive(String profileName, ModelTraceRecord record) {
        if (judges.judgeSession(profileName, record.rootSessionId(), record.sessionId())) {
            return false;
        }
        if (!record.rootSessionId().equals(record.sessionId())) {
            return bindings.findByProfileNameAndSessionId(profileName, record.sessionId())
                .filter(binding -> Objects.equals(binding.rootSessionId(), record.rootSessionId()))
                .map(binding -> writer.receive(binding.originExecutionId(), record.facts(), true))
                .orElse(false);
        }
        Optional<AgentExecution> execution = runningAt(profileName, record);
        return execution.isPresent() && writer.receive(execution.get().id(), record.facts(), false);
    }


    private Optional<AgentExecution> runningAt(String profileName, ModelTraceRecord record) {
        List<AgentExecution> candidates = executions.findRunningAt(
            profileName,
            record.rootSessionId(),
            record.startedAt().plus(RunTraceIntake.CLOCK_TOLERANCE),
            record.startedAt().minus(RunTraceIntake.CLOCK_TOLERANCE),
            PageRequest.of(0, 2));
        return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
    }
}
