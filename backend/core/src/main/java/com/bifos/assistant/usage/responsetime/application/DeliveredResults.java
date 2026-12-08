package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.responsetime.domain.ResultState;
import com.bifos.assistant.usage.responsetime.infra.DeliveryRow;
import com.bifos.assistant.usage.responsetime.infra.ResponseTimeQueries;
import com.bifos.assistant.usage.responsetime.infra.ResultRow;
import com.bifos.assistant.usage.responsetime.infra.SqlInstants;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 루트 turn 이 맡긴 결과마다 사용자에게 전해졌는지를 결과 쪽 줄에서 다시 계산한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」).
 *
 * <p>루트 줄에 결과 목록을 미리 적지 않는다. 결과를 전하거나 닫는 길이 여럿이라 그 길마다 기록하지 않고, 부를 때마다 결과 쪽 상태를 본다.
 *
 * <ul>
 * <li>루트 turn 이 도구로 받아 간 결과, 루트가 답하기 전에 전달 표시가 적힌 결과는 루트의 답 저장 때 전해진 것이다.</li>
 * <li>다른 실행(사용자의 다음 turn)이 도구로 받아 간 결과는 그 표시 시각에 전해진 것이다.</li>
 * <li>결과 전달 묶음의 마지막 시도가 성공한 결과는 그 시도가 끝난 때 전해진 것이다. 도는 중이거나 실패, 중지한 시도는 다시 전달할 수 있어 기다린다.</li>
 * <li>중지되거나 그만둔 결과, 전달 없이 표시만 적힌 결과는 그 시각에 닫힌 것이다.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DeliveredResults {

    static final String DELEGATION = "DELEGATION";
    static final String NATIVE = "NATIVE_DELEGATION";
    static final String WORK = "WORK";
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResponseTimeQueries queries;


    /**
     * @param rootId 결과를 맡긴 루트 실행
     * @param conversationId 그 루트의 대화. 전달 묶음을 찾는다. 없으면 전달 묶음이 없는 것으로 본다
     * @param answeredAt 루트가 성공한 답을 저장한 시각
     */
    List<ResultState> of(Long rootId, Long conversationId, Instant answeredAt) {
        List<ResultRow> delegated = queries.findDelegatedResults(rootId);
        List<ResultRow> natives = queries.findNativeResults(rootId);
        List<ResultRow> works = queries.findWorkResults(rootId);
        Instant deletedAt = deletedAt(conversationId);
        if (deletedAt != null) {
            return afterDeletion(stateOf(delegated, natives, works, conversationId, answeredAt), deletedAt);
        }
        return stateOf(delegated, natives, works, conversationId, answeredAt);
    }


    /**
     * 대화를 지웠으면 그때까지 전해지지 않은 결과는 지운 시각에 닫힌 것이다(스펙 DECISION35). 대화 정리가 하위 작업 줄을 지워 결과 목록이 비었을 수 있다. 맡긴
     * turn 이 묶음에 들기 전에 대화를 지웠다면 결과를 기다리던 중이었으므로, 목록이 비어도 지운 시각에 닫힌 것으로 본다.
     */
    static List<ResultState> afterDeletion(List<ResultState> states, Instant deletedAt) {
        if (states.isEmpty()) {
            return List.of(ResultState.closed(deletedAt));
        }
        return states.stream()
            .map(state -> state.status() == ResultState.Status.PENDING ? ResultState.closed(deletedAt) : state)
            .toList();
    }


    private Instant deletedAt(Long conversationId) {
        if (conversationId == null) {
            return null;
        }
        List<Object> found = queries.findConversationDeletedAt(conversationId);
        return found.isEmpty() ? null : SqlInstants.of(found.getFirst());
    }


    private List<ResultState> stateOf(
        List<ResultRow> delegated, List<ResultRow> natives, List<ResultRow> works, Long conversationId, Instant answeredAt) {
        if (delegated.isEmpty() && natives.isEmpty() && works.isEmpty()) {
            return List.of();
        }
        Map<String, DeliveryRow> deliveries = conversationId == null ? Map.of() : deliveriesByItem(queries.findDeliveries(conversationId));
        List<ResultState> states = new ArrayList<>();
        delegated.forEach(row -> states.add(state(row, deliveries.get(key(DELEGATION, row.getResultId())), answeredAt)));
        natives.forEach(row -> states.add(state(row, deliveries.get(key(NATIVE, row.getResultId())), answeredAt)));
        works.forEach(row -> states.add(state(row, deliveries.get(key(WORK, row.getResultId())), answeredAt)));
        return states;
    }


    static ResultState state(ResultRow row, DeliveryRow delivery, Instant answeredAt) {
        // 같은 결과가 두 길로 전해졌으면 먼저 전해진 때다(스펙 DECISION22)
        Instant delivered = null;
        if (positive(row.getReceivedByRoot())) {
            delivered = answeredAt;
        }
        if (positive(row.getReceivedByOther()) && row.getMarkedAt() != null) {
            delivered = earlier(delivered, row.getMarkedAt());
        }
        boolean attempted = delivery != null;
        if (attempted && SUCCEEDED.equals(delivery.getLastAttemptStatus()) && delivery.getLastAttemptFinishedAt() != null) {
            delivered = earlier(delivered, delivery.getLastAttemptFinishedAt());
        }
        if (delivered != null) {
            return ResultState.delivered(delivered);
        }
        if (attempted) {
            return ResultState.pending();
        }
        if (row.getClosedAt() != null) {
            return row.getClosedAt().isAfter(answeredAt) ? ResultState.closed(row.getClosedAt()) : ResultState.delivered(answeredAt);
        }
        if (row.getMarkedAt() != null) {
            return ResultState.markedOnly(row.getMarkedAt(), answeredAt);
        }
        return ResultState.pending();
    }


    private static Instant earlier(Instant current, Instant candidate) {
        return current == null || candidate.isBefore(current) ? candidate : current;
    }


    private static boolean positive(Long value) {
        return value != null && value > 0;
    }


    /** 전달 묶음을 항목(출처와 결과 키)마다 찾게 편다. 한 결과는 한 묶음에만 든다. */
    static Map<String, DeliveryRow> deliveriesByItem(List<DeliveryRow> rows) {
        Map<String, DeliveryRow> byItem = new HashMap<>();
        for (DeliveryRow row : rows) {
            try {
                for (JsonNode item : JSON.readTree(row.getItemsJson()).path("items")) {
                    String source = text(item.get("source"));
                    String resultKey = text(item.get("resultKey"));
                    if (source != null && resultKey != null) {
                        byItem.put(source + ":" + resultKey, row);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("결과 전달 묶음의 항목을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            }
        }
        return byItem;
    }


    private static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asString();
    }


    private static String key(String source, Long resultId) {
        return source + ":" + resultId;
    }
}
