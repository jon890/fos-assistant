package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기다리던 모델 왕복이 끝내 오지 않은 실행의 금액을 받은 왕복과 전체에서 모자란 토큰으로 확정한다(하루 한도 설계 「금액 정산」).
 *
 * <p>왕복은 한 번만 보내고 잃을 수 있어, 이 일이 없으면 받지 못한 호출이 금액에서 영영 빠진다. 기다리는 실행은 DB 에만 있으므로 서버가 내려가 있던 동안
 * 끝난 것도 다시 뜬 뒤 확정한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WaitingCostCloser {

    /** 왕복을 기다리는 시간이다. {@code fos-ctx} 의 가득 찬 대기열(기록 1000개를 100개씩, 요청마다 최대 3.5초)이 모두 나갈 만큼이다. */
    public static final Duration WAIT = Duration.ofMinutes(1);
    static final int BATCH = 50;
    /** 앞서 모두 확정한 때보다 이만큼 앞까지 다시 본다. 종료 시각을 정한 뒤 늦게 커밋된 실행을 놓치지 않는다. */
    private static final Duration OVERLAP = Duration.ofDays(1);

    private final AgentExecutionRepository executions;
    private final ExecutionCostSettlement settlement;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 이 시각 뒤에 끝난 실행만 본다. 뜬 뒤 첫 차례는 처음부터 본다. */
    private volatile Instant from = Instant.EPOCH;


    @Scheduled(cron = "${assistant.usage.waiting-cost-cron:*/10 * * * * *}")
    public void runScheduled() {
        run(clock.instant());
    }


    public void run(Instant now) {
        Instant before = now.minus(WAIT);
        Set<Long> tried = new HashSet<>();
        int failed = 0;
        List<Long> ids;
        do {
            // 실패한 줄은 조회에 그대로 남으므로 그만큼 더 읽어 뒤의 줄까지 간다
            ids = executions.findIdsByCostBasis(CostBasis.AWAITING_CALLS, from, before, PageRequest.of(0, BATCH + failed)).stream()
                .filter(tried::add)
                .toList();
            for (Long id : ids) {
                failed += close(id) ? 0 : 1;
            }
        } while (ids.size() >= BATCH);
        if (failed == 0) {
            from = before.minus(OVERLAP);
        }
    }


    private boolean close(Long id) {
        try {
            transactions.executeWithoutResult(status -> executions.lockById(id).ifPresent(settlement::stopWaiting));
            return true;
        } catch (RuntimeException ex) {
            log.warn("왕복을 기다리던 실행의 금액을 확정하지 못했다 executionId={}", id, ex);
            return false;
        }
    }
}
