package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.application.port.ConnectionExecutionGuards;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.dto.ConnectorBindingAttempt;
import com.bifos.assistant.connector.connection.application.dto.CycleStep;
import com.bifos.assistant.connector.connection.domain.type.CyclePhase;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallResult;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallSettled;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 설치 시작을 커밋한 뒤 외부 호출을 보내고 현재 시도에만 결과를 적는다.
 *
 * <p>권한과 업무별 시작 조건은 호출자가 정한다. 시작과 결과 트랜잭션은 같은 소유 사용자 → 에이전트 잠금 순서를 따른다.
 * 결과 저장이 실패해도 시작의 PENDING과 시도 UUID는 남아 다음 연결 확인이 복구한다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class ConnectorInstallAttempts {
    private final ConnectorBindingRepository bindings;
    private final AgentRepository agents;
    private final AppUserRepository users;
    private final ConnectorBindingInstalls installs;
    private final ConnectorAttachRetries retries;
    private final SignInRevocation access;
    private final TransactionTemplate transactions;
    private final ConnectionExecutionGuards guards;
    private final ApplicationEventPublisher events;


    /** 호출자가 잠금과 권한 검사를 마친 뒤 불변 입력만 반환하도록 시작 트랜잭션을 연다. 상위 트랜잭션은 허용하지 않는다. */
    public <T> T start(Supplier<T> preparation) {
        requireOutsideTransaction();
        return transactions.execute(status -> preparation.get());
    }


    /** 소유자 행을 첫 읽기로 잠그고 현재 로그인 접근 권한을 확인한다. */
    /** 관리자 다시 확인이 잠근 뒤 본다. 설치 결과를 기다리는 바인딩에 새 시도를 시작하면 진행 중인 설치의 결과가 버려진다. */
    void requireNotInstalling(ConnectorBinding binding, Instant now) {
        if (binding.installInFlight(now)) {
            throw new ApiException(ErrorCode.CONNECTOR_APPLY_SCHEDULED, "an installation is still in flight");
        }
    }


    public AppUser lockOwner(Long ownerId) {
        AppUser owner = users.findByIdForUpdate(ownerId)
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "sign in first"));
        if (access.revoked(owner.email())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "sign-in access was revoked");
        }
        return owner;
    }


    /** 사람이 시작한 보통 설치다. */
    public ConnectorBindingAttempt begin(
        ConnectorBinding binding, Optional<ConnectorManifest> manifest,
        boolean checkInstallation, boolean afterRestart, boolean replaceValues, Instant now) {
        return begin(binding, manifest, checkInstallation, afterRestart, replaceValues, now, false, CycleStep.NONE);
    }


    /**
     * 시작 트랜잭션 안에서 바인딩의 새 시도와 HTTP에 필요한 값을 함께 캡처한다.
     *
     * <p>껐다 켜기 단계의 바인딩은 걸음을 여기서 정한다(ADR-20261204 / connector-apply). 등록은 꺼진 동안 끈 채로 새 값을 쓰고,
     * 관리자 반영 완료는 실패 표시를 비우고 그 단계의 다음 걸음을 바로 보낸다. 연결 확인과 자동 경로의 보통 확인은 설치를 보내지 않는다.
     * 사람이 시작한 설치가 실제로 나가면 실패 표시를 비운다.
     *
     * @param automatic 예약 작업이 시작했는가
     * @param step 예약 작업이 정한 껐다 켜기 걸음. 사람의 요청은 {@link CycleStep#NONE} 이다
     */
    public ConnectorBindingAttempt begin(
        ConnectorBinding binding, Optional<ConnectorManifest> manifest,
        boolean checkInstallation, boolean afterRestart, boolean replaceValues, Instant now,
        boolean automatic, CycleStep step) {
        return begin(binding, manifest, checkInstallation, afterRestart, replaceValues, now, automatic, step, false);
    }


    /** 이미 설치를 요청해 둔 바인딩은 예정 확인에서 설치를 다시 보내도 기존 연결 의도를 보존한다. */
    ConnectorBindingAttempt beginApplyDue(ConnectorBinding binding, Optional<ConnectorManifest> manifest, Instant now) {
        return begin(binding, manifest, true, false, false, now, true, CycleStep.NONE, true);
    }


    private ConnectorBindingAttempt begin(
        ConnectorBinding binding, Optional<ConnectorManifest> manifest,
        boolean checkInstallation, boolean afterRestart, boolean replaceValues, Instant now,
        boolean automatic, CycleStep step, boolean keepDesiredEnabled) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("installation preparation requires a transaction");
        }
        Agent agent = agents.findByIdForUpdate(binding.agent().id())
            .filter(candidate -> !candidate.isDeleted())
            .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent"));
        binding = bindings.findById(binding.id()).orElseThrow();
        ConnectorConnection connection = binding.connection();
        if (!Objects.equals(agent.ownerUserId(), connection.userId())) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "the agent owner changed while preparing installation");
        }
        ConnectorManifest declared = manifest.orElse(null);
        String protocol = null;
        String manifestSha = null;
        if (declared != null && declared.executionGuard() != null && !declared.executionGuard().isNull()) {
            protocol = guards.protocol(declared);
            manifestSha = declared.executionGuardManifestSha256();
            if (manifestSha == null || !manifestSha.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("invalid execution guard manifest hash");
            }
        }
        if (binding.mcpServer() == null && declared != null) {
            binding.recordServer(declared.mcpServer());
        }
        ResyncOutcome waiting = null;
        if (checkInstallation) {
            if (declared == null) {
                waiting = ResyncOutcome.CATALOG_MISSING;
            } else if (!afterRestart && binding.restartRequired()) {
                waiting = ResyncOutcome.RESTART_PENDING;
            } else if (binding.applyDueAt() != null && binding.applyDueAt().isAfter(now)) {
                waiting = ResyncOutcome.APPLY_SCHEDULED;
            }
        }
        CyclePhase phase = binding.cyclePhase();
        // 값 교체의 즉시 확인은 남은 대기가 없을 때만 한다. 확인이 READY 로 끝나면 그 대기를 모두 지우기 때문이다.
        boolean checkAfterReplace = replaceValues && !binding.restartRequired() && phase == null
            && (binding.applyDueAt() == null || !binding.applyDueAt().isAfter(now));
        CycleStep cycleStep = step;
        if (phase != null && step == CycleStep.NONE) {
            if (replaceValues) {
                cycleStep = phase == CyclePhase.OFF ? CycleStep.OFF : CycleStep.NONE;
            } else if (afterRestart && !automatic) {
                binding.resumeAfterFailure(now);
                cycleStep = phase == CyclePhase.IDLE_WAIT ? CycleStep.OFF : CycleStep.ON;
            } else if (checkInstallation && waiting == null) {
                waiting = ResyncOutcome.CYCLE_PENDING;
            }
        }
        if (cycleStep != CycleStep.NONE && waiting != ResyncOutcome.CATALOG_MISSING) {
            waiting = null;
        }
        // 사람이 실패한 바인딩을 다시 잇는다. 이 시도도 실패하면 결과 적용이 실패 표시를 다시 남긴다.
        boolean wasFailed = binding.applyFailedAt() != null;
        if (!automatic && waiting == null) {
            binding.resumeAfterFailure(now);
        }
        UUID attemptId = UUID.randomUUID();
        if (waiting == null && !keepDesiredEnabled) {
            binding.beginInstall(attemptId, now);
        } else {
            binding.recordInstallAttempt(attemptId, now);
        }
        bindings.save(binding);
        return new ConnectorBindingAttempt(
            binding.id(), agent.id(), connection.userId(), connection.id(), connection.updatedAt(),
            connection.status(), connection.vaultStored(), attemptId, now,
            agent.hermesProfile(), agent.apiBaseUrl(), agent.credentialScope(), agent.sandboxOwner(),
            connection.connectorId(), protocol, manifestSha, connection.vault(),
            binding.mcpServer(),
            binding.restartRequired(), checkInstallation, replaceValues, waiting,
            declared == null ? List.of() : declared.tools().stream().map(ConnectorTool::name).toList(),
            declared != null && ConnectorToolPolicies.partialAsk(declared), automatic, wasFailed, cycleStep,
            declared == null ? null : declared.transport(), connection.valuesInBody(),
            declared != null && declared.relayed() && connection.relayTools() != null, checkAfterReplace);
    }


    /** 커밋된 입력으로 HTTP를 보내고, 적용된 결과만 돌려준다. 버린 응답은 오류와 횟수에 넣지 않는다. */
    public Optional<ResyncOutcome> execute(ConnectorBindingAttempt attempt) {
        return execute(attempt, null);
    }


    /** 현재 시도의 바인딩이 남으면 같은 트랜잭션에서 이어서 처리한다. */
    Optional<ResyncOutcome> execute(ConnectorBindingAttempt attempt, Consumer<ConnectorBinding> afterInstall) {
        return execute(attempt, null, afterInstall).map(ConnectorInstallResult::outcome);
    }


    /** 반영 예정 확인에서만 통신 실패 시의 다음 예정 시각을 함께 넘긴다. */
    Optional<ConnectorInstallResult> executeApplyDue(ConnectorBindingAttempt attempt, Instant retryAt) {
        return execute(attempt, retryAt, null);
    }


    private Optional<ConnectorInstallResult> execute(
        ConnectorBindingAttempt attempt, Instant retryAt, Consumer<ConnectorBinding> afterInstall) {
        requireOutsideTransaction();
        ConnectorInstallResult result = installs.execute(attempt);
        Optional<ResyncOutcome> applied = complete(attempt, result, retryAt, afterInstall);
        applied.filter(outcome -> attempt.checkInstallation()
            && outcome != ResyncOutcome.READY && outcome != ResyncOutcome.CALL_FAILED)
            .ifPresent(outcome -> log.info("connector {} not applied: {}", attempt.connectorId(), outcome));
        return applied.map(outcome -> result);
    }


    /**
     * 결과 트랜잭션에서 현재 설치 맥락과 UUID를 대조하고 한 번만 적용한다. 연결 revision은 변경하지 않는다.
     *
     * <p>적용했으면 커밋한 뒤 {@link ConnectorInstallSettled} 를 낸다.
     *
     * <p>거절이 아니어서 바인딩이 남으므로 직접 뗀 기록을 여기서 지운다. 붙이기를 시작할 때 지우면 겹친 붙이기가 모두 거절됐을 때 기록이 사라진다.
     */
    public Optional<ResyncOutcome> complete(ConnectorBindingAttempt attempt, ConnectorInstallResult result) {
        return complete(attempt, result, null, null);
    }


    private Optional<ResyncOutcome> complete(
        ConnectorBindingAttempt attempt, ConnectorInstallResult result, Instant retryAt, Consumer<ConnectorBinding> afterInstall) {
        requireOutsideTransaction();
        Optional<ResyncOutcome> applied = transactions.execute(status -> {
            ConnectorBinding current = current(attempt);
            if (current == null || !current.consumeInstall(attempt.attemptId())) {
                return Optional.empty();
            }
            installs.record(current, attempt, result, retryAt);
            current.connection().attached();
            if (afterInstall != null) {
                afterInstall.accept(current);
            }
            bindings.save(current);
            return Optional.of(result.outcome());
        });
        // 관리자 확인 등 다른 경로에서 반영을 마쳤거나 새 설치를 받아들였으면 다음 설치는 처음부터 센다.
        applied.filter(outcome -> outcome == ResyncOutcome.READY
            || result.installed() != null && outcome != ResyncOutcome.CALL_FAILED)
            .ifPresent(outcome -> retries.forgetCompanion(attempt.ownerId(), attempt.connectorId(), attempt.agentId()));
        // 커밋한 뒤에 알려 받는 쪽이 바뀐 상태를 읽게 한다. 이 사이에 서버가 내려가면 예약 확인이 대신 찾는다
        applied.ifPresent(outcome -> events.publishEvent(new ConnectorInstallSettled(attempt.ownerId())));
        return applied;
    }


    /**
     * 새 붙이기가 아무것도 설치하지 않고 거절됐을 때 그 시도의 행만 지운다. 새 시도와 다른 바인딩은 건드리지 않는다. 직접 뗀 기록도 그대로 두어,
     * 사용자가 뗀 연결이 저절로 다시 붙지 않게 한다.
     */
    public boolean reject(ConnectorBindingAttempt attempt) {
        requireOutsideTransaction();
        return Boolean.TRUE.equals(transactions.execute(status -> {
            ConnectorBinding current = current(attempt);
            if (current == null || !current.consumeInstall(attempt.attemptId())) {
                return false;
            }
            bindings.delete(current);
            return true;
        }));
    }


    /** 첫 DB 읽기는 소유자 잠금이다. MySQL에서 잠금을 기다린 뒤의 값을 읽도록 엔티티를 먼저 찾지 않는다. */
    private ConnectorBinding current(ConnectorBindingAttempt attempt) {
        AppUser owner = users.findByIdForUpdate(attempt.ownerId()).orElse(null);
        if (owner == null) {
            return null;
        }
        if (access.revoked(owner.email())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "sign-in access was revoked");
        }
        Agent agent = agents.findByIdForUpdate(attempt.agentId()).orElse(null);
        if (agent == null || agent.isDeleted()
            || !Objects.equals(agent.ownerUserId(), attempt.ownerId())
            || !Objects.equals(agent.hermesProfile(), attempt.profile())
            || !Objects.equals(agent.apiBaseUrl(), attempt.apiBaseUrl())
            || !Objects.equals(agent.sandboxOwner(), attempt.sandboxOwner())
            || agent.credentialScope() != attempt.credentialScope()) {
            return null;
        }
        ConnectorBinding binding = bindings.findById(attempt.bindingId()).orElse(null);
        if (binding == null || !Objects.equals(binding.agent().id(), attempt.agentId())) {
            return null;
        }
        ConnectorConnection connection = binding.connection();
        return Objects.equals(connection.id(), attempt.connectionId())
            && Objects.equals(connection.userId(), attempt.ownerId())
            && Objects.equals(connection.updatedAt(), attempt.connectionRevision())
            && connection.status() == attempt.connectionStatus()
            && connection.vaultStored() == attempt.vaultStored()
            && Objects.equals(binding.installAttemptId(), attempt.attemptId())
                ? binding : null;
    }


    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("installation HTTP must not retain an outer transaction");
        }
    }
}
