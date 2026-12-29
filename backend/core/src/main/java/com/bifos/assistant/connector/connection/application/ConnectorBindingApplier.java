package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.application.dto.ConnectorBindingAttempt;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallResult;
import com.bifos.assistant.connector.connection.application.dto.CycleStep;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.DueBinding;
import com.bifos.assistant.connector.connection.domain.ReadyBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 반영 예정 시각이 지난 바인딩의 반영 맞추기를 돌린다(ADR-20261204 / connector-apply). 반영 맞추기 자체는
 * {@link ConnectorBindingService#resync} 가 갖는다.
 *
 * <p>정의 어긋남 점검도 맡는다. manifest 가 바뀐 뒤 설치가 다시 보내지지 않아 설치 상태가
 * 어긋난 {@code READY} 바인딩을 찾아 반영 맞추기를 돌린다. 관리자 알림은 {@link ConnectorBindingAlerts} 가 실패 표시와 대기 시각으로 보낸다. 점검 위치와 바인딩마다의
 * 연속 어긋남 횟수는 이 컴포넌트의 필드(JVM 메모리)다. Control Plane 이 한 대이고 예약 작업이 스레드 하나에서 차례로 돈다는
 * 전제다. 다시 띄우면 처음부터 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorBindingApplier {
    /** 연속 어긋남이 이 횟수에 이르면 설치를 다시 보내지 않고 {@code PENDING} 으로만 둔다. 같은 어긋남에 설치를 되풀이해 보내지 않는다. */
    private static final int DRIFT_STREAK_LIMIT = 3;
    private static final int APPLY_FAILURE_LIMIT = 3;

    private final ConnectorBindingService service;
    private final ConnectorBindingRepository bindings;
    private final AgentRepository agents;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorClient connector;
    /** Spring Boot 가 transaction manager 로 만든 기본 설정이다. 바인딩마다 트랜잭션을 따로 연다. */
    private final TransactionTemplate transactions;

    private final Clock clock;
    private final ConnectorBindingProperties properties;
    private final ConnectorInstallAttempts attempts;
    /** 껐다 켜기 단계를 진행한다(ADR-20261204 / connector-apply). 반영 예정 확인과 같은 주기에 돈다. */
    private final ConnectorBindingCycles cycles;
    /** 공유 gateway 가 다시 뜬 뒤 재시작 대기 바인딩을 반영 맞춘다(ADR-20261204 / connector-apply). 같은 주기에 돈다. */
    private final ConnectorGatewayRestarts restarts;
    /** 실패했거나 오래 남은 대기를 그룹 관리자에게 알린다(ADR-20261204 / connector-apply). 같은 주기의 마지막에 돈다. */
    private final ConnectorBindingAlerts alerts;

    /** 예약 확인이 통신 실패로 끝났을 때만 센다. Control Plane 이 다시 뜨면 횟수를 처음부터 센다. */
    private final Map<Long, ApplyRetry> applyRetries = new HashMap<>();

    /** 다음 점검이 이 번호 뒤의 바인딩부터 읽는다. 0 이면 처음부터다. */
    private long driftCursor;

    /**
     * 바인딩 번호마다 다시 맞춰도 연속으로 어긋난 횟수다. 어긋나지 않았거나 잠근 뒤 {@code READY} 가 아닌 것을 보거나 상한으로
     * {@code PENDING} 이 되면 지운다. 카탈로그를 읽지 못한 주기는 횟수를 바꾸지 않는다. 그 바인딩은 관리자 반영 완료가 설치를 다시
     * 보낸다.
     */
    private final Map<Long, Integer> driftStreak = new HashMap<>();


    /** 30초마다 돈다. 검사에서는 {@code -} 로 끄고 본체를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.binding.apply-cron}")
    public void runScheduled() {
        applyDue();
        cycles.advance();
        restarts.detect();
        alerts.notifyDue();
    }


    /**
     * 반영 예정 시각이 지난 바인딩마다 반영 맞추기를 한 번 돌린다.
     *
     * <p>대상의 번호는 트랜잭션 밖에서 읽는다. 바인딩마다 트랜잭션을 열고 연결 사용자 행 다음에 에이전트 행을 잠근 뒤 바인딩을
     * 다시 읽는다. 첫 읽기가 잠금이어야 하는 까닭은 {@link ConnectorBindingService#confirmApplied} 가 적는다. 바인딩이
     * 지워졌거나, 그 사이 재시작 대기가 됐거나 예정 시각이 바뀌었으면 건너뛴다.
     *
     * <p>시도하기 전에 예정 시각을 비운다. 대시보드나 MCP 서버에 잠시 닿지 못하면 다시 확인할 시각을 적는다. 통신 실패가
     * 연속 세 번이거나 즉시 멈춰야 하는 실패면 기존 실패 표시를 남긴다. 에이전트가 지워졌거나 연결 사용자 소유가 아니면 예정만 비운다.
     * 한 바인딩의 실패는 경고로 남기고 다음 바인딩으로 간다.
     *
     * @return 반영 맞추기를 돌린 바인딩 수
     */
    public synchronized int applyDue() {
        int applied = 0;
        Instant now = clock.instant();
        List<DueBinding> dueBindings = bindings.findApplyDue(now);
        if (dueBindings.isEmpty()) {
            applyRetries.values().removeIf(retry -> !retry.dueAt().isAfter(now));
            return 0;
        }
        List<ConnectorManifest> catalog = null;
        boolean catalogRetryable = false;
        try {
            catalog = connectorManifests.readFromDashboard();
        } catch (RuntimeException ex) {
            ConnectorBindingInstalls.warn("catalog", "catalog", ex);
            catalogRetryable = ConnectorBindingInstalls.temporaryFailure(ex);
        }
        List<ConnectorManifest> declared = catalog;
        boolean retryCatalog = catalogRetryable;
        Map<Long, ApplyRetry> nextRetries = new HashMap<>();
        for (DueBinding due : dueBindings) {
            try {
                DueAttempt work = transactions.execute(status -> applyDueLocked(due, declared, retryCatalog));
                if (work == null) {
                    continue;
                }
                ApplyRetry retry = work.retry();
                if (work.attempt() == null) {
                    if (retry != null) {
                        nextRetries.put(due.bindingId(), retry);
                    }
                    continue;
                }
                Optional<ConnectorInstallResult> result = attempts.executeApplyDue(work.attempt(), retry == null ? null : retry.dueAt());
                if (result.isPresent()) {
                    applied++;
                    if (retry != null && result.get().retryable()) {
                        nextRetries.put(due.bindingId(), retry);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn(
                    "connector binding {} failed at apply-due: {}",
                    due.bindingId(),
                    ex.getClass().getSimpleName());
            }
        }
        applyRetries.values().removeIf(retry -> !retry.dueAt().isAfter(now));
        applyRetries.putAll(nextRetries);
        return applied;
    }


    /** 예약 확인 하나의 시작 트랜잭션이다. 에이전트 소유권과 바인딩의 현재 상태를 잠금 안에서 다시 본다. */
    private DueAttempt applyDueLocked(DueBinding due, List<ConnectorManifest> catalog, boolean catalogRetryable) {
        service.lockOwner(due.userId());
        boolean target = agents.findByIdForUpdate(due.agentId())
            .filter(candidate -> !candidate.isDeleted())
            .filter(candidate -> Objects.equals(candidate.ownerUserId(), due.userId()))
            .isPresent();
        ConnectorBinding binding = bindings.findById(due.bindingId()).orElse(null);
        Instant now = clock.instant();
        if (binding == null || binding.restartRequired() || binding.cyclePhase() != null
            || binding.applyDueAt() == null || binding.applyDueAt().isAfter(now) || binding.installInFlight(now)) {
            return null;
        }
        ApplyRetry previous = applyRetries.get(binding.id());
        // 중계가 예정을 앞당겨도 같은 재시도다. 이후에 설치한 결과는 그 시점부터 새 예정을 잡는다.
        int failureCount = previous != null && !binding.applyDueAt().isAfter(previous.dueAt()) ? previous.failureCount() + 1 : 1;
        binding.clearApplyDue();
        if (!target) {
            bindings.save(binding);
            return null;
        }
        ApplyRetry retry = failureCount < APPLY_FAILURE_LIMIT
            ? new ApplyRetry(now.plus(properties.applyDelay()).truncatedTo(ChronoUnit.MICROS), failureCount)
            : null;
        if (catalog == null) {
            binding.pending(now);
            if (catalogRetryable && retry != null) {
                binding.scheduleApply(retry.dueAt());
                binding.clearApplyFailed();
                binding.trackWaiting(now);
            } else {
                binding.markApplyFailed(now);
                retry = null;
            }
            bindings.save(binding);
            return new DueAttempt(null, retry);
        }
        return new DueAttempt(attempts.beginApplyDue(binding, manifest(catalog, binding.connection().connectorId()), now), retry);
    }


    private record DueAttempt(ConnectorBindingAttempt attempt, ApplyRetry retry) {
    }

    private record ApplyRetry(Instant dueAt, int failureCount) {
    }


    /** 예약 작업의 반영 맞추기다. 자동 시도라 실패하면 실패 표시를 남기고, 껐다 켜기 단계의 바인딩에는 설치를 보내지 않는다. */
    private ConnectorBindingAttempt automatic(ConnectorBinding binding, Optional<ConnectorManifest> manifest, Instant now) {
        return attempts.begin(binding, manifest, true, false, false, now, true, CycleStep.NONE);
    }


    /** 카탈로그 HTTP는 사용자와 에이전트 잠금을 잡기 전에 실행한다. 실패는 대상별 시작 트랜잭션에서 PENDING으로 적는다. */
    private List<ConnectorManifest> readCatalog() {
        try {
            return connectorManifests.read();
        } catch (RuntimeException ex) {
            ConnectorBindingInstalls.warn("catalog", "catalog", ex);
            return null;
        }
    }


    private static Optional<ConnectorManifest> manifest(List<ConnectorManifest> catalog, String connectorId) {
        return catalog.stream().filter(declared -> declared.id().equals(connectorId)).findFirst();
    }


    /** 10분마다 돈다. 검사에서는 {@code -} 로 끄고 본체를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.binding.drift-cron}")
    public void runDriftScheduled() {
        resyncDrifted();
    }


    /**
     * 설치 상태가 어긋난 {@code READY} 바인딩의 반영 맞추기를 한 번 돌린다.
     *
     * <p>{@code READY} 바인딩을 점검 위치 뒤부터 번호 순으로 {@code drift-batch} 개까지 읽는다. 받은 수가 상한보다 적으면 다음 주기는
     * 처음부터다. 바인딩마다 트랜잭션 밖에서 설치 상태를 읽는다. 사용자 행과 에이전트 행 잠금을 쥔 채 대시보드를 부르지 않기 위해서다.
     * 읽지 못하면 경고만 남기고 건너뛴다. 반영 맞추기의 설치 판정을 통과하면 어긋나지 않은 것이라 연속 횟수를 지운다.
     *
     * <p>어긋났으면 트랜잭션을 열어 {@link #applyDue} 와 같은 차례로 잠근 뒤 바인딩을 다시 읽는다. 지워졌거나 그 사이 {@code READY} 가
     * 아니게 됐으면 연속 횟수를 지우고 건너뛴다. 잠금 확인이 실패하면 횟수를 그대로 두고 건너뛴다. 다시 맞춘 바인딩은 {@code READY} 가
     * 아니어서 다음 주기의 대상이 아니다. 다시 맞춰 {@code READY} 가 됐는데 이번에 처리하면 연속 {@value #DRIFT_STREAK_LIMIT} 번째
     * 어긋남이면 설치를 보내지 않고 {@code PENDING} 으로만 둔다. 연속 횟수는 반영 맞추기를 돌린 트랜잭션이 커밋된 뒤에만 올린다. 상한이라
     * {@code PENDING} 으로 둔 트랜잭션이 커밋되면 횟수를 지워, 관리자 다시 확인으로 다시 {@code READY} 가 된 뒤 어긋나면 1 부터 센다. 한 바인딩의 실패는 경고로 남기고 다음 바인딩으로 간다.
     *
     * <p>관리자 알림은 여기서 보내지 않는다. 연속 상한이나 카탈로그 실패로 {@code PENDING} 이 된 바인딩은 실패 표시가, 재시작 대기나 껐다
     * 켜기가 된 바인딩은 대기 시각이 {@link ConnectorBindingAlerts} 의 대상이 된다(ADR-20261204 / connector-apply).
     *
     * @return 반영 맞추기를 돌린 바인딩 수
     */
    public int resyncDrifted() {
        int batch = properties.driftBatch();
        List<ReadyBinding> ready = bindings.findReadyAfter(BindingStatus.READY, driftCursor, PageRequest.of(0, batch));
        driftCursor = ready.size() < batch ? 0L : ready.get(ready.size() - 1).bindingId();
        int resynced = 0;
        // 금융 보호 해시를 대조할 바인딩이 있을 때만 카탈로그를 읽고 그 주기 동안 다시 쓴다. 읽지 못하면 그 바인딩은 해시를 대조하지 않는다.
        CatalogOnce declared = new CatalogOnce();
        for (ReadyBinding candidate : ready) {
            String drift;
            HermesConnectorClient.ConnectorState state;
            try {
                state = connector.readConnector(candidate.profile(), candidate.connectorId());
                ResyncOutcome reason = ConnectorBindingInstalls.notInstalledReason(state);
                drift = reason == ResyncOutcome.READY ? null : reason.name();
                if (drift == null && ConnectorBindingInstalls.carriesGuard(state)
                    && ConnectorBindingInstalls.guardStale(state, declared.guardSha256(candidate.connectorId()))) {
                    // 선언이 바뀐 배포 뒤 바인딩 guard 의 해시가 낡았다. 다시 설치해야 새 해시를 쓴다.
                    drift = "GUARD_STALE";
                }
            } catch (RuntimeException ex) {
                ConnectorBindingInstalls.warn("drift-check", candidate.connectorId(), ex);
                continue;
            }
            if (drift == null) {
                driftStreak.remove(candidate.bindingId());
                syncSkippedSkills(candidate, state);
                continue;
            }
            log.warn("connector {} drifted: {}", candidate.connectorId(), drift);
            // 이번에 처리하면 몇 번째 연속 어긋남인가. 커밋된 처리만 센다.
            int streak = driftStreak.getOrDefault(candidate.bindingId(), 0) + 1;
            try {
                List<ConnectorManifest> catalog = declared.catalog();
                Drifted drifted = transactions.execute(status -> resyncDriftedLocked(candidate, streak, catalog));
                if (drifted == null) {
                    driftStreak.remove(candidate.bindingId());
                    continue;
                }
                if (drifted.attempt() != null) {
                    // 결과가 버려졌거나 그 사이 바인딩이 지워졌으면 세지 않는다.
                    if (service.execute(drifted.attempt()).isEmpty() || !bindings.existsById(candidate.bindingId())) {
                        continue;
                    }
                    drifted = new Drifted(true, true, null);
                }
                if (drifted.counted()) {
                    if (streak >= DRIFT_STREAK_LIMIT) {
                        // 상한으로 PENDING 이 됐다. 관리자 다시 확인으로 READY 가 된 뒤 다시 어긋나면 1 부터 센다.
                        driftStreak.remove(candidate.bindingId());
                    } else {
                        driftStreak.put(candidate.bindingId(), streak);
                    }
                }
                if (drifted.resynced()) {
                    resynced++;
                }
            } catch (RuntimeException ex) {
                log.warn(
                    "connector binding {} failed at drift: {}",
                    candidate.bindingId(),
                    ex.getClass().getSimpleName());
            }
        }
        return resynced;
    }


    /**
     * 대시보드가 지금 기준으로 답한 빠진 에이전트용 스킬을 바인딩 기록에 맞춘다.
     *
     * <p>이름 겹침은 설치 상태 판정이 어긋남으로 보지 않아 재설치가 없다. 설치 응답에서만 기록하면 그 겹침으로 빠진
     * 스킬의 까닭이 어디에도 남지 않는다. 옛 대시보드 plugin 은 칸을 내지 않아 null 이므로 기록을 지우지 않는다.
     * 기록이 이미 같으면 쓰지 않는다. 실패는 경고로 남기고 다음 바인딩으로 간다.
     */
    private void syncSkippedSkills(ReadyBinding candidate, HermesConnectorClient.ConnectorState state) {
        if (state.skippedSkills() == null) {
            return;
        }
        List<SkippedSkill> current = state.skippedSkills().stream()
            .map(skipped -> new SkippedSkill(skipped.name(), skipped.reasons()))
            .toList();
        try {
            transactions.executeWithoutResult(status -> {
                service.lockOwner(candidate.userId());
                agents.findByIdForUpdate(candidate.agentId());
                bindings.findById(candidate.bindingId())
                    .filter(binding -> binding.status() == BindingStatus.READY)
                    // 조회하는 동안 수동 확인 같은 다른 경로가 바인딩을 바꿨으면 그 답은 오래된 것이다.
                    .filter(binding -> binding.updatedAt().equals(candidate.updatedAt()))
                    .filter(binding -> !binding.skippedSkills().equals(current))
                    .ifPresent(binding -> {
                        binding.recordSkippedSkills(current);
                        bindings.save(binding);
                    });
            });
        } catch (RuntimeException ex) {
            log.warn(
                "connector binding {} failed to record skipped skills: {}",
                candidate.bindingId(),
                ex.getClass().getSimpleName());
        }
    }


    /**
     * 어긋난 바인딩 하나의 트랜잭션이다. 트랜잭션 안에서만 부른다.
     *
     * @return 그 바인딩에 한 일. 건너뛰었으면 null 이다
     */
    private Drifted resyncDriftedLocked(ReadyBinding candidate, int streak, List<ConnectorManifest> catalog) {
        // 잠금 순서는 연결 사용자 행 다음에 에이전트 행이다. 사용자가 없으면 에이전트를 잠그지 않는다.
        service.lockOwner(candidate.userId());
        boolean target = agents.findByIdForUpdate(candidate.agentId())
            .filter(found -> !found.isDeleted())
            .filter(found -> Objects.equals(found.ownerUserId(), candidate.userId()))
            .isPresent();
        ConnectorBinding binding = bindings.findById(candidate.bindingId()).orElse(null);
        if (binding == null || binding.status() != BindingStatus.READY) {
            // 지워졌거나 다른 경로가 상태를 바꿨다. 이어지던 어긋남이 아니므로 횟수를 지운다.
            return null;
        }
        if (!target) {
            return new Drifted(false, false, null);
        }
        Instant now = clock.instant();
        if (streak >= DRIFT_STREAK_LIMIT || catalog == null) {
            binding.pending(now);
            binding.markApplyFailed(now);
            bindings.save(binding);
            return new Drifted(false, streak >= DRIFT_STREAK_LIMIT, null);
        }
        return new Drifted(false, false, automatic(binding, manifest(catalog, candidate.connectorId()), now));
    }


    /**
     * 한 주기 동안 읽은 카탈로그를 다시 쓴다. 읽지 못했으면 null 이고 다음에 부를 때 다시 읽는다. 어긋난 바인딩마다 카탈로그를 새로 읽던
     * 전과 같이 한 번의 실패가 그 주기의 다른 바인딩을 막지 않는다.
     */
    private final class CatalogOnce {
        private List<ConnectorManifest> catalog;


        List<ConnectorManifest> catalog() {
            if (catalog == null) {
                catalog = readCatalog();
            }
            return catalog;
        }


        /** 그 커넥터 선언의 금융 보호 해시다. 카탈로그를 읽지 못했거나 선언이 없으면 null 이다. */
        String guardSha256(String connectorId) {
            List<ConnectorManifest> found = catalog();
            return found == null ? null
                : manifest(found, connectorId).map(ConnectorManifest::executionGuardManifestSha256).orElse(null);
        }
    }

    /**
     * 어긋난 바인딩 하나에 한 일이다.
     *
     * @param resynced 반영 맞추기를 돌렸는가
     * @param counted 연속 어긋남 횟수를 바꾸는가. 반영 맞추기를 돌렸으면 올리고, 연속 상한이라 {@code PENDING} 으로만 뒀으면 지운다
     * @param attempt 커밋한 설치 입력. 설치를 보내지 않는 처리면 null
     */
    private record Drifted(boolean resynced, boolean counted, ConnectorBindingAttempt attempt) {
    }
}
