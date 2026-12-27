package com.bifos.assistant.deploy.application;

import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.deploy.application.dto.DeployIntakeReopened;
import com.bifos.assistant.deploy.application.dto.IntakeStatus;
import com.bifos.assistant.deploy.application.dto.IntakeStatus.State;
import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.deploy.config.DeployIntakeProperties;
import com.bifos.assistant.deploy.domain.entity.DeployPause;
import com.bifos.assistant.deploy.domain.type.PauseCloseReason;
import com.bifos.assistant.deploy.infra.repository.DeployPauseRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 배포 중 받지 않기의 상태를 읽고 바꾸는 유일한 자리다(ADR-20261203 / deploy-intake).
 *
 * <p>원본은 {@code deploy_pause} 의 열린 줄이고, 판정은 메모리 사본으로 한다. 판정과 실행 시작은 잠금 하나 아래에서 한다. 갈래를 통과한 시작은
 * 입장권을 쥐고, 끊길 일이 없다고 답하는 판정은 입장권까지 센다. 그래서 그 판정 뒤에 통과한 시작은 없다. 서버 한 대를 전제로 한다.
 *
 * <p>상태는 셋이다. 열린 줄이 없으면 받는다. 열린 줄이 기다리는 중이면 사람 요청과 자동 실행을 막고 이어지는 실행은 연다. 끊길 일이 없다고 답한
 * 뒤에는 이어지는 실행도 미룬다.
 */
@Slf4j
@Service
public class DeployIntake {
    /** 끊길 일로 함께 세는 입장권의 종류 이름이다. */
    static final String ADMISSIONS = "ADMISSIONS";

    private final DeployPauseRepository pauses;
    private final ObjectProvider<InterruptibleWork> works;
    private final DeployIntakeProperties properties;
    private final DeployAdminNotice notice;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;

    private final ReentrantLock lock = new ReentrantLock();
    private boolean loaded;
    private Open current;
    private int admissions;


    public DeployIntake(
        DeployPauseRepository pauses,
        ObjectProvider<InterruptibleWork> works,
        DeployIntakeProperties properties,
        DeployAdminNotice notice,
        ApplicationEventPublisher events,
        PlatformTransactionManager transactionManager,
        Clock clock) {
        this.pauses = pauses;
        this.works = works;
        this.properties = properties;
        this.notice = notice;
        this.events = events;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }


    /** 받지 않기를 켠다. 이미 켜져 있으면 같은 번호의 지금 상태를 돌려준다. 강제 표시면 곧바로 끊길 일이 없다고 답한 상태다. */
    public IntakeStatus pause(boolean forced) {
        List<Long> reopened = new ArrayList<>();
        try {
            lock.lock();
            try {
                Instant now = now();
                expire(now, reopened);
                if (current == null) {
                    DeployPause saved = transactions.execute(status -> pauses.saveAndFlush(DeployPause.open(forced, now)));
                    current = Open.of(saved);
                    log.info("배포 받지 않기를 켰다 pauseId={} forced={}", current.id(), forced);
                }
                return evaluate(now);
            } finally {
                lock.unlock();
            }
        } finally {
            publish(reopened);
        }
    }


    /**
     * 그 번호의 상태를 답한다. 열린 줄이면 판정도 한다. 기다리는 중에 접는 시간이 지났으면 접고, 끊길 일이 처음 0 이면 {@code DRAINED} 로 바꾼다.
     *
     * @throws ApiException {@code ROUTE_NOT_FOUND}. 없는 번호다
     */
    public IntakeStatus status(Long pauseId) {
        List<Long> reopened = new ArrayList<>();
        try {
            lock.lock();
            try {
                Instant now = now();
                expire(now, reopened);
                if (current != null && current.id().equals(pauseId)) {
                    return evaluate(now);
                }
                return closedStatus(pauseId);
            } finally {
                lock.unlock();
            }
        } finally {
            publish(reopened);
        }
    }


    /** 그 번호를 푼다. 이미 닫힌 번호도 성공으로 답하고, 지난 번호를 받으면 지금 열린 다른 줄은 닫지 않는다. */
    public IntakeStatus release(Long pauseId) {
        List<Long> reopened = new ArrayList<>();
        try {
            lock.lock();
            try {
                Instant now = now();
                expire(now, reopened);
                if (current != null && current.id().equals(pauseId)) {
                    close(PauseCloseReason.RELEASED, now, reopened);
                }
                return closedStatus(pauseId);
            } finally {
                lock.unlock();
            }
        } finally {
            publish(reopened);
        }
    }


    /** 짧은 간격의 일정이 부른다. 접음과 저절로 풀림만 판정하고 {@code DRAINED} 로는 바꾸지 않는다. */
    public void tick() {
        List<Long> reopened = new ArrayList<>();
        try {
            lock.lock();
            try {
                expire(now(), reopened);
            } finally {
                lock.unlock();
            }
        } finally {
            publish(reopened);
        }
    }


    /** 사람과 관리자의 요청이 실행을 열어도 되는가. 열 수 있으면 입장권을 준다. */
    public Optional<Admission> admitRequest() {
        return admit(false);
    }


    /** 예약 작업, 사건 감지, 추천 질문 같은 자동 실행을 시작해도 되는가. 받지 않는 동안은 건너뛴다. */
    public Optional<Admission> admitAuto() {
        return admit(false);
    }


    /** 돌던 일에서 이어지는 실행을 열어도 되는가. 기다리는 중에는 열고, 끊길 일이 없다고 답한 뒤에는 미룬다. */
    public Optional<Admission> admitFollowUp() {
        return admit(true);
    }


    /**
     * Hermes 제출 직전의 마지막 그물이다. 끊길 일이 없다고 답한 뒤 여기까지 온 제출은 세 갈래에서 빠진 자리라 오류 로그를 남기고 거절한다.
     *
     * @param where 로그에 남길 제출 자리
     * @throws ApiException {@code SERVICE_UPDATING}
     */
    public void checkSubmit(String where) {
        lock.lock();
        try {
            load();
            if (current != null && current.drainedAt() != null) {
                log.error("끊길 일이 없다고 답한 뒤 Hermes 제출이 왔다. 실행을 여는 갈래에서 빠진 자리다 where={} pauseId={}", where, current.id());
                throw new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating");
            }
        } finally {
            lock.unlock();
        }
    }


    /** 메모리 사본을 버린다. 다음 판정이 DB 에서 다시 읽는다. 서버가 다시 뜬 것과 같다. */
    void forget() {
        lock.lock();
        try {
            loaded = false;
            current = null;
        } finally {
            lock.unlock();
        }
    }


    private Optional<Admission> admit(boolean followUp) {
        lock.lock();
        try {
            load();
            boolean open = current == null || (followUp && current.drainedAt() == null);
            if (!open) {
                return Optional.empty();
            }
            admissions++;
            return Optional.of(new Admission(this::releaseAdmission));
        } finally {
            lock.unlock();
        }
    }


    private void releaseAdmission() {
        lock.lock();
        try {
            admissions--;
        } finally {
            lock.unlock();
        }
    }


    private void load() {
        if (!loaded) {
            current = pauses.findByOpenSlot(DeployPause.OPEN).map(Open::of).orElse(null);
            loaded = true;
        }
    }


    /** 잠금 안에서 부른다. 기다리는 중인 줄은 접는 시간에, 끊길 일 없음인 줄은 저절로 풀림 시간에 닫는다. */
    private void expire(Instant now, List<Long> reopened) {
        load();
        if (current == null) {
            return;
        }
        if (current.drainedAt() == null && !now.isBefore(current.startedAt().plus(properties.abortAfter()))) {
            log.warn("끊길 일이 정한 시간 안에 없어지지 않아 이번 배포를 접었다 pauseId={}", current.id());
            close(PauseCloseReason.ABORTED, now, reopened);
            return;
        }
        if (current.drainedAt() != null && !now.isBefore(current.drainedAt().plus(properties.autoReleaseAfter()))) {
            log.warn("배포가 받지 않기를 풀지 않아 서버가 풀었다 pauseId={}", current.id());
            close(PauseCloseReason.AUTO_RELEASED, now, reopened);
            try {
                notice.notReleased();
            } catch (RuntimeException ex) {
                log.warn("배포가 끝나지 않았다는 관리자 알림을 남기지 못했다", ex);
            }
        }
    }


    private void close(PauseCloseReason reason, Instant now, List<Long> reopened) {
        Long id = current.id();
        transactions.executeWithoutResult(status -> pauses.close(id, reason, now));
        current = null;
        reopened.add(id);
    }


    /** 잠금 안에서 열린 줄을 판정한다. */
    private IntakeStatus evaluate(Instant now) {
        if (current.drainedAt() != null) {
            return IntakeStatus.of(current.id(), State.DRAINED);
        }
        Map<String, Integer> work = countWork();
        if (work.isEmpty()) {
            Instant drainedAt = now.truncatedTo(ChronoUnit.MICROS);
            Long id = current.id();
            transactions.executeWithoutResult(status -> pauses.markDrained(id, drainedAt));
            current = new Open(id, current.startedAt(), drainedAt);
            log.info("끊길 일이 없다고 답했다 pauseId={}", id);
            return IntakeStatus.of(id, State.DRAINED);
        }
        Duration remaining = Duration.between(now, current.startedAt().plus(properties.abortAfter()));
        return new IntakeStatus(current.id(), State.WAITING, work, remaining);
    }


    /**
     * 종류별 수에서 0 을 뺀다. 세다 실패한 종류는 모르는 것이라 1 로 센다.
     *
     * <p>잠금 안에서 센다. 밖에서 세면 세는 사이에 시작 하나가 실행 줄을 적고 입장권을 닫아, 이미 센 원본에도 입장권에도 잡히지 않은 채
     * {@code DRAINED} 로 답할 수 있다. 운영 조회는 배포 중에만 몇 초 간격으로 오고, 그동안 입장을 기다리는 시작은 짧게 멈춘다.
     */
    private Map<String, Integer> countWork() {
        Map<String, Integer> total = new TreeMap<>();
        if (admissions > 0) {
            total.put(ADMISSIONS, admissions);
        }
        works.orderedStream().forEach(source -> {
            Map<String, Integer> counted;
            try {
                counted = source.count();
            } catch (RuntimeException ex) {
                log.warn("끊길 일을 세지 못해 있는 것으로 본다 source={}", source.getClass().getSimpleName(), ex);
                counted = Map.of("UNKNOWN_" + source.getClass().getSimpleName(), 1);
            }
            counted.forEach((kind, count) -> {
                if (count > 0) {
                    total.merge(kind, count, Integer::sum);
                }
            });
        });
        return total;
    }


    private IntakeStatus closedStatus(Long pauseId) {
        DeployPause pause = pauses.findById(pauseId)
            .orElseThrow(() -> new ApiException(ErrorCode.ROUTE_NOT_FOUND, "no such deploy pause"));
        if (pause.isOpen()) {
            // 메모리 사본과 DB 가 어긋났다. 서버 한 대 전제에서는 일어나지 않지만 열린 줄이면 다시 읽는다.
            loaded = false;
            load();
            return current != null && current.id().equals(pauseId) ? evaluate(now()) : IntakeStatus.of(pauseId, State.RELEASED);
        }
        return IntakeStatus.of(pauseId, pause.closeReason() == PauseCloseReason.ABORTED ? State.ABORTED : State.RELEASED);
    }


    private void publish(List<Long> reopened) {
        for (Long id : reopened) {
            try {
                events.publishEvent(new DeployIntakeReopened(id));
            } catch (RuntimeException ex) {
                log.warn("받지 않기가 풀렸다고 알리지 못했다 pauseId={}", id, ex);
            }
        }
    }


    private Instant now() {
        return clock.instant();
    }


    private record Open(Long id, Instant startedAt, Instant drainedAt) {
        static Open of(DeployPause pause) {
            return new Open(pause.id(), pause.startedAt(), pause.drainedAt());
        }
    }
}
