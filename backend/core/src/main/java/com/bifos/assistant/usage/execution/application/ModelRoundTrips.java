package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.application.dto.ModelRoundTrip;
import com.bifos.assistant.usage.execution.application.dto.ModelSessionTrace;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 하나의 모델 왕복을 session 별로 모으고 보고가 완전한지 판정한다(docs/features/admin/response-time-trends/design.md 「PR2에서
 * 모델 왕복을 보낸다」).
 *
 * <p>왕복은 늦게 오거나 순서가 바뀌어 올 수 있다. session 안에서 턴마다 같은 요청을 한 번만 세고, 종료 표식의 예상 수와 1부터 이어지는
 * 순번이 맞아야 그 턴이 완전하다. 묶음 집계는 루트 session({@code child} 가 거짓)만 읽는다. 자식 session 이 늦거나 보고를 잃어도 부모의
 * 판정은 바뀌지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ModelRoundTrips {

    private final ExecutionEventRepository events;


    /** 받은 때와 상관없이 모든 보고로 판정한다. 실행 상세가 쓴다. */
    @Transactional(readOnly = true)
    public List<ModelSessionTrace> sessions(Long executionId) {
        return sessions(executionId, null);
    }


    /**
     * @param receivedBy 이 시각까지 받은 보고만 센다. 묶음 마감에 쓴다. null 이면 모두 센다
     */
    @Transactional(readOnly = true)
    public List<ModelSessionTrace> sessions(Long executionId, Instant receivedBy) {
        List<ExecutionEvent> rows = events.findModelTrace(executionId).stream()
            .filter(row -> receivedBy == null || row.receivedAt() == null || !row.receivedAt().isAfter(receivedBy))
            .toList();
        return summarize(rows);
    }


    /** 받은 순서의 줄에서 session 별 요약을 만든다. session 은 처음 받은 순서다. */
    static List<ModelSessionTrace> summarize(List<ExecutionEvent> rows) {
        Map<String, List<ExecutionEvent>> bySession = new LinkedHashMap<>();
        for (ExecutionEvent row : rows) {
            bySession.computeIfAbsent(row.hermesSessionId(), key -> new ArrayList<>()).add(row);
        }
        List<ModelSessionTrace> sessions = new ArrayList<>();
        bySession.forEach((session, sessionRows) -> sessions.add(session(session, sessionRows)));
        return sessions;
    }


    private static ModelSessionTrace session(String sessionId, List<ExecutionEvent> rows) {
        boolean child = Boolean.TRUE.equals(rows.get(0).modelChildSession());
        Map<String, TurnRows> turns = new LinkedHashMap<>();
        for (ExecutionEvent row : rows) {
            turns.computeIfAbsent(row.modelTurnKey(), key -> new TurnRows()).add(row);
        }
        List<ModelRoundTrip> calls = new ArrayList<>();
        boolean complete = !turns.isEmpty();
        Integer expected = 0;
        for (TurnRows turn : turns.values()) {
            calls.addAll(turn.calls);
            complete &= turn.complete();
            expected = expected == null || turn.expected == null ? null : expected + turn.expected;
        }
        calls.sort(Comparator.comparing(ModelRoundTrip::endedAt).thenComparing(ModelRoundTrip::sequence));
        return new ModelSessionTrace(sessionId, child, List.copyOf(calls), expected, complete);
    }


    /** 한 턴의 줄이다. 같은 요청 키는 처음 받은 줄만, 종료 표식도 처음 받은 것만 쓴다. */
    private static final class TurnRows {
        private final Set<String> requests = new HashSet<>();
        private final Set<Integer> sequences = new HashSet<>();
        private final List<ModelRoundTrip> calls = new ArrayList<>();
        private boolean ended;
        private Integer expected;


        void add(ExecutionEvent row) {
            if (row.eventType() == ExecutionEventType.MODEL_TURN_END) {
                if (!ended) {
                    ended = true;
                    expected = row.modelCallsExpected();
                }
                return;
            }
            if (row.modelCallSequence() == null || !requests.add(row.modelRequestKey())) {
                return;
            }
            sequences.add(row.modelCallSequence());
            calls.add(new ModelRoundTrip(row.modelTurnKey(), row.modelCallSequence(), row.occurredAt(), row.durationMs(),
                row.inputTokens(), row.outputTokens(), row.cacheReadTokens(), row.modelCallExtras(), row.receivedAt()));
        }


        boolean complete() {
            if (!ended || expected == null || calls.size() != expected || sequences.size() != expected) {
                return false;
            }
            for (int sequence = 1; sequence <= expected; sequence++) {
                if (!sequences.contains(sequence)) {
                    return false;
                }
            }
            return true;
        }
    }
}
