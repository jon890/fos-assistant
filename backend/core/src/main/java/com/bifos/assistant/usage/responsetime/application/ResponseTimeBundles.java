package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ModelRoundTrips;
import com.bifos.assistant.usage.execution.application.dto.ModelSessionTrace;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeBundle;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeKindBundles;
import com.bifos.assistant.usage.responsetime.application.dto.RunTiming;
import com.bifos.assistant.usage.responsetime.application.dto.Percentiles;
import com.bifos.assistant.usage.responsetime.domain.ResponseKind;
import com.bifos.assistant.usage.responsetime.domain.ResultState.Outcome;
import com.bifos.assistant.usage.responsetime.application.dto.RoundTripSummary;
import com.bifos.assistant.usage.responsetime.infra.BundleEndRow;
import com.bifos.assistant.usage.responsetime.infra.BundleMemberRow;
import com.bifos.assistant.usage.responsetime.infra.KindCountRow;
import com.bifos.assistant.usage.responsetime.infra.ResponseTimeBundleQueries;
import com.bifos.assistant.usage.responsetime.infra.ToolTimeRow;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한 사용자의 측정한 실행을 종류마다 20건씩 묶어 읽는다(응답 시간 추이 스펙 REQ5~REQ7, REQ10, 설계 「종류, 결과 전달과 묶음」).
 *
 * <p>순번 1 부터 20건씩 끊어 경계가 고정된다. 가장 최근 묶음부터 10개를 돌려주고, 더 앞은 묶음 번호로 읽는다. 단계를 고르면 그 단계 순번으로 다시 묶는다.
 * 묶음의 왕복 집계는 20번째 실행에 적힌 값을 먼저 쓰고, 없으면 같은 마감으로 계산한다. 열린 묶음은 받은 보고를 모두 센다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResponseTimeBundles {

    public static final int BUNDLE_SIZE = 20;
    public static final int PAGE_SIZE = 10;
    /** 묶음의 마지막 실행이 끝난 뒤 이만큼 기다린 보고까지 왕복 집계에 넣는다. */
    public static final Duration ROUND_TRIP_GRACE = Duration.ofSeconds(5);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResponseTimeBundleQueries queries;
    private final ModelRoundTrips roundTrips;
    private final ServiceTimeProperties serviceTime;
    private final ResponseTimeLedger ledger;


    /**
     * @param userId 읽는 사용자. 자기 실행만 읽는다
     * @param tier 고른 모델 단계. null 이면 모든 단계다
     * @param kind 한 종류만 읽을 때의 종류 이름({@link ResponseKind}). null 이면 네 종류 모두다
     * @param before 이 번호보다 앞 묶음부터 읽는다. null 이면 가장 최근 묶음부터다
     */
    @Transactional(readOnly = true)
    public List<ResponseTimeKindBundles> view(Long userId, String tier, String kind, Integer before) {
        Map<String, Long> last = byKind(tier == null ? queries.lastSeqAll(userId) : queries.lastSeqTier(userId, tier));
        Map<String, Long> awaiting = byKind(tier == null ? queries.awaitingAll(userId) : queries.awaitingTier(userId, tier));
        List<ResponseTimeKindBundles> views = new ArrayList<>();
        for (ResponseKind each : kind == null ? List.of(ResponseKind.values()) : List.of(kindOf(kind))) {
            int lastSeq = last.getOrDefault(each.name(), 0L).intValue();
            int awaitingCount = awaiting.getOrDefault(each.name(), 0L).intValue();
            views.add(kindView(userId, tier, each, lastSeq, awaitingCount, before));
        }
        return views;
    }


    private ResponseTimeKindBundles kindView(Long userId, String tier, ResponseKind kind, int lastSeq, int awaiting, Integer before) {
        int newest = (lastSeq + BUNDLE_SIZE - 1) / BUNDLE_SIZE;
        int top = before == null ? newest : Math.min(before - 1, newest);
        if (top < 1) {
            return new ResponseTimeKindBundles(kind.name(), awaiting, List.of(), null);
        }
        int oldest = Math.max(1, top - PAGE_SIZE + 1);
        int low = (oldest - 1) * BUNDLE_SIZE + 1;
        int high = top * BUNDLE_SIZE;
        List<BundleMemberRow> rows = tier == null
            ? queries.membersAll(userId, kind.name(), low, high)
            : queries.membersTier(userId, kind.name(), tier, low, high);
        Map<Integer, List<BundleMemberRow>> byBundle = new TreeMap<>(Comparator.reverseOrder());
        rows.forEach(row -> byBundle.computeIfAbsent((row.getSeq() - 1) / BUNDLE_SIZE + 1, number -> new ArrayList<>()).add(row));
        List<ResponseTimeBundle> bundles = byBundle.entrySet().stream().map(entry -> bundle(entry.getKey(), entry.getValue())).toList();
        return new ResponseTimeKindBundles(kind.name(), awaiting, bundles, oldest > 1 ? oldest : null);
    }


    ResponseTimeBundle bundle(int number, List<BundleMemberRow> rows) {
        ZoneId zone = serviceTime.zone();
        List<Instant> done = rows.stream().map(BundleMemberRow::getDoneAt).filter(Objects::nonNull).sorted().toList();
        List<Long> waits = new ArrayList<>();
        List<Long> preps = new ArrayList<>();
        for (BundleMemberRow row : rows) {
            Prep prep = prep(row.getPrepJson());
            if (prep != null) {
                preps.add(prep.total() - prep.waitMs());
                if (prep.waitMs() > 0) {
                    waits.add(prep.waitMs());
                }
            }
        }
        return new ResponseTimeBundle(
            number,
            rows.size(),
            done.isEmpty() ? null : LocalDate.ofInstant(done.getFirst(), zone),
            done.isEmpty() ? null : LocalDate.ofInstant(done.getLast(), zone),
            (int)rows.stream().filter(row -> Outcome.FAILED.name().equals(row.getOutcome())).count(),
            (int)rows.stream().filter(row -> Outcome.CANCELLED.name().equals(row.getOutcome())).count(),
            Percentiles.of(rows.stream().map(row -> between(row.getStartedAt(), row.getFirstDisplayAt())).toList()),
            Percentiles.of(rows.stream().map(row -> between(row.getStartedAt(), row.getFirstAnswerAt())).toList()),
            Percentiles.of(rows.stream()
                .filter(row -> Outcome.SUCCEEDED.name().equals(row.getOutcome()))
                .map(row -> between(row.getStartedAt(), row.getDoneAt()))
                .toList()),
            Percentiles.of(preps).median(),
            waits.size(),
            Percentiles.of(waits).median(),
            roundTrips(rows, done.isEmpty() ? null : done.getLast()));
    }


    /** 20번째 실행에 적힌 집계가 있으면 그것을, 없으면 같은 마감으로 계산한다. 아직 20건이 안 찬 묶음은 받은 보고를 모두 센다. */
    private RoundTripSummary roundTrips(List<BundleMemberRow> rows, Instant lastDone) {
        for (BundleMemberRow row : rows) {
            if (row.getSeq() % BUNDLE_SIZE == 0 && row.getModelCallsJson() != null) {
                RoundTripSummary stored = parse(row.getModelCallsJson());
                if (stored != null) {
                    return stored;
                }
            }
        }
        Instant deadline = rows.size() == BUNDLE_SIZE && lastDone != null ? lastDone.plus(ROUND_TRIP_GRACE) : null;
        return summarize(rows.stream().map(BundleMemberRow::getId).toList(), deadline);
    }


    /**
     * 측정한 실행 하나의 세 지표를 읽는다. 아직 묶음에 넣지 않았으면 먼저 넣어 본다. 재지 않은 실행이면 비어 있다.
     *
     * <p>품질 평가가 문항 결과를 저장할 때 부른다. 완료는 성공했고 맡긴 결과가 모두 전해져 끝난 시각이 정해졌을 때만 있다. 묶음에 넣는 확정이 자기
     * 트랜잭션을 사용자 행 잠금으로 시작해야 해서 이 메서드는 트랜잭션을 열지 않는다.
     */
    public Optional<RunTiming> timingOf(Long executionId) {
        ledger.settle(executionId);
        return queries.findMember(executionId).map(row -> new RunTiming(
            between(row.getStartedAt(), row.getFirstDisplayAt()),
            between(row.getStartedAt(), row.getFirstAnswerAt()),
            Outcome.SUCCEEDED.name().equals(row.getOutcome()) ? between(row.getStartedAt(), row.getDoneAt()) : null));
    }


    /**
     * 마감이 지난 묶음의 왕복 집계를 그 묶음의 20번째 실행에 한 번 적는다. 단계 범위면 단계 칸에 적는다. 마감은 조회와 같이 묶음 안에서 가장 늦게 끝난 시각에
     * 유예를 더한 때다. 20번째 실행보다 늦게 끝난 실행이 있으면 그 실행 기준으로 아직 마감 전일 수 있다.
     */
    @Transactional
    public void recordRoundTrips(BundleEndRow end, boolean tier, Instant now) {
        int high = end.getSeq();
        int low = high - BUNDLE_SIZE + 1;
        List<BundleMemberRow> rows = tier
            ? queries.membersTier(end.getUserId(), end.getKind(), end.getTier(), low, high)
            : queries.membersAll(end.getUserId(), end.getKind(), low, high);
        Instant lastDone = rows.stream().map(BundleMemberRow::getDoneAt).filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
        if (rows.size() < BUNDLE_SIZE || lastDone == null || now.isBefore(lastDone.plus(ROUND_TRIP_GRACE))) {
            return;
        }
        String json = summarize(rows.stream().map(BundleMemberRow::getId).toList(), lastDone.plus(ROUND_TRIP_GRACE)).json();
        if (tier) {
            queries.recordTier(end.getId(), json);
        } else {
            queries.recordAll(end.getId(), json);
        }
    }


    /** 실행들의 루트 session 왕복과 도구 시간을 모아 집계한다. 마감이 있으면 그때까지 받은 보고만 센다. */
    RoundTripSummary summarize(List<Long> executionIds, Instant deadline) {
        Map<Long, ToolTimeRow> toolTimes = queries.toolTimes(executionIds).stream()
            .collect(Collectors.toMap(ToolTimeRow::getExecutionId, Function.identity()));
        List<RoundTripSummary.Run> runs = new ArrayList<>();
        for (Long id : executionIds) {
            List<ModelSessionTrace> roots = roundTrips.sessions(id, deadline).stream().filter(session -> !session.child()).toList();
            boolean complete = !roots.isEmpty() && roots.stream().allMatch(ModelSessionTrace::complete);
            List<RoundTripSummary.Call> calls = roots.stream()
                .flatMap(session -> session.calls().stream())
                .map(call -> new RoundTripSummary.Call(call.durationMs(), call.inputTokens(), call.cacheReadTokens(), call.extras().describeCalls()))
                .toList();
            ToolTimeRow tools = toolTimes.get(id);
            runs.add(new RoundTripSummary.Run(complete, calls, tools == null ? 0 : tools.getTotalMs(), tools == null ? 0 : tools.getUnknownCalls()));
        }
        return RoundTripSummary.of(runs);
    }


    private static ResponseKind kindOf(String name) {
        try {
            return ResponseKind.valueOf(name);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "unknown response time kind");
        }
    }


    private static Long between(Instant from, Instant to) {
        return from == null || to == null ? null : Math.max(0, Duration.between(from, to).toMillis());
    }


    private static Map<String, Long> byKind(List<KindCountRow> rows) {
        return rows.stream()
            .filter(row -> row.getKind() != null && row.getTotal() != null)
            .collect(Collectors.toMap(KindCountRow::getKind, KindCountRow::getTotal, Long::sum));
    }


    private record Prep(long waitMs, long total) {
    }


    private static Prep prep(String json) {
        if (json == null) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(json);
            return new Prep(node.path("wait").asLong(), node.path("total").asLong());
        } catch (RuntimeException ex) {
            log.warn("준비 내역을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    private static RoundTripSummary parse(String json) {
        try {
            JsonNode node = JSON.readTree(json);
            return new RoundTripSummary(
                nullableLong(node.get("perRunMedian")),
                nullableLong(node.get("durationMedianMs")),
                node.path("cacheReadTokens").asLong(),
                node.path("cacheInputTokens").asLong(),
                node.path("missingRuns").asInt(),
                node.path("cacheUnknownCalls").asInt(),
                nullableLong(node.get("toolTimeMedianMs")),
                nullableInt(node.get("toolTimeUnknownCalls")),
                nullableInt(node.get("describeRoundTrips")));
        } catch (RuntimeException ex) {
            log.warn("왕복 집계를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    private static Integer nullableInt(JsonNode node) {
        return node == null || node.isNull() ? null : node.asInt();
    }


    private static Long nullableLong(JsonNode node) {
        return node == null || node.isNull() ? null : node.asLong();
    }
}
