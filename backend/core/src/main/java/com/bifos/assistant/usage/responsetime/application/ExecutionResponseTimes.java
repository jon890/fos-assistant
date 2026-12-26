package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ModelRoundTrips;
import com.bifos.assistant.usage.execution.application.dto.ModelRoundTrip;
import com.bifos.assistant.usage.execution.application.dto.ModelSessionTrace;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.Call;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.PrepTimes;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.Session;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime.ToolTime;
import com.bifos.assistant.usage.responsetime.domain.PrepBreakdown;
import com.bifos.assistant.usage.responsetime.domain.PrepPart;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeRecord;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeBundleQueries;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeRepository;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 하나의 준비 시간 칸과 session 별 모델 왕복을 읽는다(docs/features/admin/response-time-trends/design.md 「PR3과 PR4의 조회와 화면」).
 *
 * <p>관리자 실행 상세만 부른다. 누구의 실행을 열 수 있는지는 부르는 쪽이 주인으로 정한다. 사용량 상세는 관리자 자신, 품질 상세는 그룹의 평가 전용
 * 사용자다. 주인이 다른 실행과 없는 실행은 실행 트리와 같은 404 로 숨긴다.
 *
 * <p>다른 에이전트에 맡긴 실행은 자기 실행 줄이 있으므로 그 실행을 열어 본다. 여기서는 그 실행의 왕복을 합치지 않는다. Hermes 내장 하위 에이전트의
 * 왕복은 시작한 실행에 붙어 오므로 실제 session 별로 나눠 준다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecutionResponseTimes {

    private final AgentExecutionRepository executions;
    private final ResponseTimeRepository records;
    private final ModelRoundTrips roundTrips;
    private final ExecutionEventRepository events;
    private final ResponseTimeBundleQueries queries;


    /**
     * @param ownerUserId 실행의 주인. 실행이 이 사용자의 것이 아니면 없는 것과 같다
     * @throws ApiException {@code EXECUTION_NOT_FOUND}
     */
    @Transactional(readOnly = true)
    public ExecutionResponseTime of(Long ownerUserId, Long executionId) {
        AgentExecution execution = executions.findById(executionId)
            .filter(found -> Objects.equals(found.userId(), ownerUserId))
            .orElseThrow(() -> new ApiException(ErrorCode.EXECUTION_NOT_FOUND, "no such execution"));
        ResponseTimeRecord record = records.findById(execution.id()).orElse(null);
        boolean measured = record != null && record.scope() != null;
        PrepTimes preparation = measured ? prep(record.prep()) : null;
        List<Session> sessions = roundTrips.sessions(execution.id()).stream()
            .sorted(Comparator.comparing(ModelSessionTrace::child))
            .map(ExecutionResponseTimes::session)
            .toList();
        ToolTime tools = queries.toolTimes(List.of(execution.id())).stream()
            .findFirst()
            .map(row -> new ToolTime(row.getTotalMs(), row.getUnknownCalls()))
            .orElse(new ToolTime(0, 0));
        return new ExecutionResponseTime(execution.id(), measured, preparation, sessions, tools, instructions(execution.id()));
    }


    /** 적은 순서는 음수 번호가 큰 것부터다. 적지 않았거나 읽지 못하면 null 이다. */
    private SentInstructions instructions(Long executionId) {
        List<String> details = events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(
            List.of(executionId), ExecutionEventType.INSTRUCTIONS_SENT).reversed().stream().map(ExecutionEvent::detail).toList();
        try {
            return SentInstructions.parse(details);
        } catch (RuntimeException ex) {
            log.warn("보낸 지침의 크기를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    private static Session session(ModelSessionTrace trace) {
        Map<String, Integer> turns = new HashMap<>();
        for (ModelRoundTrip call : trace.calls()) {
            turns.putIfAbsent(call.turnKey(), turns.size() + 1);
        }
        List<Call> calls = trace.calls().stream()
            .map(call -> new Call(turns.get(call.turnKey()), call.sequence(), call.endedAt(), call.durationMs(), call.inputTokens(),
                call.outputTokens(), call.extras().reasoningTokens(), call.cacheReadTokens(), call.extras().cacheWriteTokens(),
                call.extras().describeCalls(), call.receivedAt()))
            .toList();
        return new Session(trace.sessionId(), trace.child(), trace.complete(), trace.expected(), calls);
    }


    /** 적지 않은 칸은 0 이다. 요약 칸만 적기 전의 실행을 null 로 구별한다. */
    private static PrepTimes prep(PrepBreakdown prep) {
        return prep == null
            ? null
            : new PrepTimes(prep.part(PrepPart.WAIT), prep.parts().get(PrepPart.SUMMARY), prep.part(PrepPart.SAVE), prep.part(PrepPart.CONTEXT),
                prep.part(PrepPart.MEMORY), prep.part(PrepPart.TIER), prep.other(), prep.total());
    }
}
