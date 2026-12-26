package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.responsetime.infra.projection.BundleEndRow;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeBundleQueries;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeQueries;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 응답 시간 묶음의 뒷정리를 몇 초마다 한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」, 「실패와 일관성」).
 *
 * <ul>
 * <li>맡긴 결과를 기다리거나 turn 이 끝날 때 넣지 못한 측정 실행(기동 정리로 끝난 실행 등)을 다시 넣어 본다. 마지막으로 본 번호 뒤부터 돌아가며 본다.</li>
 * <li>마감(묶음의 마지막 실행이 끝난 뒤 5초)이 지난 묶음의 20번째 실행에 그 묶음의 왕복 집계를 한 번 적는다. 마감 뒤 받은 보고는 넣지 않는다.</li>
 * </ul>
 *
 * <p>PR2 의 왕복 수신은 실행 줄을 잠그지 않는다. 마감은 Control Plane 이 받은 시각으로만 정하므로, 마감 직전에 받아 커밋이 늦은 보고는 빠질 수 있다.
 * 서버가 오래 내려가 있어 놓친 묶음은 조회가 같은 마감으로 계산한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResponseTimeRoundTripJob {

    static final int BATCH = 50;
    /** 이보다 오래전에 끝난 묶음은 작업이 보지 않는다. 조회가 같은 계산을 한다. */
    static final Duration LOOKBACK = Duration.ofDays(1);

    private final ResponseTimeQueries queries;
    private final ResponseTimeBundleQueries bundles;
    private final ResponseTimeLedger ledger;
    private final ResponseTimeBundles reader;
    private final Clock clock;
    private final AtomicLong lastSeen = new AtomicLong();


    @Scheduled(cron = "${assistant.response-time.settle-cron}")
    public void runScheduled() {
        run(clock.instant());
    }


    public void run(Instant now) {
        settleWaiting();
        recordDue(now);
    }


    /** 묶음에 넣지 못한 측정 실행을 다시 본다. 끝까지 보면 처음부터 다시 돈다. */
    void settleWaiting() {
        List<Long> ids = queries.findUnsettled(lastSeen.get(), BATCH);
        for (Long id : ids) {
            try {
                ledger.settle(id);
            } catch (RuntimeException ex) {
                log.warn("응답 시간을 묶음에 넣지 못했다 executionId={}", id, ex);
            }
        }
        lastSeen.set(ids.size() < BATCH ? 0 : ids.getLast());
    }


    /** 마감이 지난 묶음의 왕복 집계를 20번째 실행에 적는다. 이미 적힌 칸은 바꾸지 않는다. */
    void recordDue(Instant now) {
        Instant cutoff = now.minus(ResponseTimeBundles.ROUND_TRIP_GRACE);
        Instant since = now.minus(LOOKBACK);
        for (BundleEndRow end : bundles.dueAll(since, cutoff, BATCH)) {
            record(end, false, now);
        }
        for (BundleEndRow end : bundles.dueTier(since, cutoff, BATCH)) {
            record(end, true, now);
        }
    }


    private void record(BundleEndRow end, boolean tier, Instant now) {
        try {
            reader.recordRoundTrips(end, tier, now);
        } catch (RuntimeException ex) {
            log.warn("묶음의 왕복 집계를 적지 못했다 executionId={}", end.getId(), ex);
        }
    }
}
