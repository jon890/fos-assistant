package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 묶음 평가와 시나리오가 설치 전체에서 함께 쓰는 실행 슬롯이다(backend/docs/adr/ADR-20261203-quality-run-slot.md).
 *
 * <p>슬롯을 쥔 줄은 {@code quality_run.run_slot} 의 유일 제약으로 하나뿐이다. 점유, 반납, 격리는 공통 시작 잠금을 쥔 채 트랜잭션을 커밋까지 끝낸다. Control
 * Plane 한 대를 전제로 하고, 잠금을 건너뛴 쓰기는 유일 제약이 거절한다. 배포 뒤 확인은 슬롯에 참여하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class QualityRunSlot {

    private final ReentrantLock startLock = new ReentrantLock();
    private final QualityRunRepository runs;
    private final TransactionTemplate transactions;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    private final QualityModelCalls modelCalls;


    /**
     * 공통 시작 잠금 아래 트랜잭션 하나로 실행한다. 트랜잭션이 커밋되거나 되돌려진 뒤 잠금을 놓는다. 이미 트랜잭션 안에서 부르면 그 트랜잭션에 합류하므로, 슬롯을
     * 바꾸는 쪽은 트랜잭션 밖에서 부른다.
     */
    <T> T underLock(Supplier<T> work) {
        startLock.lock();
        try {
            return transactions.execute(status -> work.get());
        } finally {
            startLock.unlock();
        }
    }


    /** 슬롯을 쥔 줄이다. {@link #underLock} 안에서 읽는다. */
    Optional<QualityRun> holder() {
        return runs.findByRunSlot(QualityRun.SLOT);
    }


    /**
     * 끝났고 정리 기한이 지난 줄이나, 실행 마감이 지난 채 도는 줄이면 격리 시각을 적고 슬롯을 놓는다. 마감이 지난 도는 줄은 실행기가 죽었다고 보고 시작한 문항이나
     * 단계를 끊김으로 닫고 실패로 끝낸다. 남은 것은 실행의 대화 번호로 묶여 있어 다시 비우기가 계속 찾고, 다음 실행은 자기 대화만 비우고 관측한다.
     * {@link #underLock} 안에서 부른다.
     *
     * @return 슬롯을 놓았으면 참
     */
    boolean isolateIfExpired(QualityRun holder) {
        Instant now = clock.instant();
        if (holder.running()) {
            if (!holder.pastDeadline(now)) {
                return false;
            }
            modelCalls.finish(holder, false);
            holder.expire(EvalRuns.INTERRUPTED, now);
            log.warn("실행 마감이 지나도 끝나지 않은 실행을 끝내고 실행 슬롯을 놓았다 runId={}", holder.id());
        } else if (holder.finishedAt() == null || holder.finishedAt().plus(properties.current().slotCleanupTimeout()).isAfter(now)) {
            return false;
        } else {
            // 정리 실패 알림은 종료 트랜잭션 한 곳에서 보낸다(docs/features/admin/scenario-checks/design.md 의 「실패와 일관성」, PR5)
            log.warn("정리 기한이 지나 남은 것을 격리하고 실행 슬롯을 놓았다 runId={}", holder.id());
        }
        holder.markIsolated(now);
        holder.releaseSlot();
        return true;
    }


    /** 하루 정리가 부른다. 정리 기한이 지난 슬롯 줄이 있으면 격리한다. */
    void isolateExpired() {
        underLock(() -> holder().map(this::isolateIfExpired).orElse(false));
    }
}
