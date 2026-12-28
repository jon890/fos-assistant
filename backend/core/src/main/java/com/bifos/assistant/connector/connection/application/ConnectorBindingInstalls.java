package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.hermes.application.dto.ConnectorProbeFailure;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.connection.application.dto.ConnectorBindingAttempt;
import com.bifos.assistant.connector.connection.application.dto.CycleStep;
import com.bifos.assistant.connector.connection.domain.type.CyclePhase;
import java.util.Optional;
import java.util.Set;
import com.bifos.assistant.connector.connection.application.dto.ConnectorInstallResult;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 불변 설치 입력으로 대시보드를 부르고 답과 설치 상태를 그 바인딩의 방식대로 판정한다(ADR-20261204 / connector-binding).
 *
 * <p>외부 호출은 DB 트랜잭션 밖에서만 실행한다. 결과를 엔티티에 적는 단계는
 * {@link ConnectorInstallAttempts}가 현재 설치 시도를 대조한 결과 트랜잭션 안에서만 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorBindingInstalls {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STEP_INSTALL = "install";
    private static final String BROWSER_PATH = "/internal/browser-gateway";
    /** 값 받기 경로다. 보안 설정이 JWT 없이 받는다. */
    private static final String VALUES_PATH = "/internal/connector-values";
    private static final String STEP_INSTALL_STATE = "install-state";
    private static final String STEP_PROBE = "probe";
    /** 자동 경로가 이 까닭으로 끝나면 실패 표시를 남긴다(스펙 DECISION10). 기다림을 뜻하는 까닭은 들지 않는다. */
    private static final Set<ResyncOutcome> FAILED = Set.of(
        ResyncOutcome.PROBE_FAILED, ResyncOutcome.NO_TOOLS, ResyncOutcome.NOT_INSTALLED,
        ResyncOutcome.POLICY_HOOK_OFF, ResyncOutcome.CALL_FAILED, ResyncOutcome.CATALOG_MISSING);

    private final HermesConnectorClient connector;
    private final ConnectorBindingProperties properties;
    private final ConnectorSecretStore secrets;
    private final ConnectorRelayTokens relays;
    private final LiveProperties<BrowserProperties> browser;
    /** 재시작 대기 시각을 결과 트랜잭션 시각으로 적는다. */
    private final Clock clock;


    /**
     * 실행기가 값을 받는 Control Plane 주소다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」). 플러그인 프로세스에서
     * Control Plane 에 닿는 주소는 브라우저 중계 설정 하나라, 토큰 통로와 같이 그 호스트에 경로만 바꿔 붙인다. 설정이 비었거나 모양이 다르면 빈
     * 값이고, 그때 값이 있는 로컬 플러그인은 설치하지 않는다.
     */
    private Optional<String> valuesUrl() {
        String gateway = browser.current().gatewayBaseUrl();
        if (gateway == null || !gateway.endsWith(BROWSER_PATH)) {
            return Optional.empty();
        }
        return Optional.of(gateway.substring(0, gateway.length() - BROWSER_PATH.length()) + VALUES_PATH);
    }


    /** 설치를 그 방식대로 한 번 보내고 대시보드의 답을 돌려준다. 엔티티를 외부 호출로 넘기지 않는다. */
    private InstallResult sendAgain(ConnectorBindingAttempt attempt) {
        BindValues values = bindValues(attempt);
        if (values != null) {
            return connector.bindConnector(attempt.profile(), attempt.connectorId(), attempt.vault(),
                attempt.sandboxOwner(), guard(attempt), attempt.cycleStep() == CycleStep.OFF, values);
        }
        if (attempt.cycleStep() == CycleStep.OFF) {
            return connector.bindConnector(attempt.profile(), attempt.connectorId(), attempt.vault(),
                attempt.sandboxOwner(), guard(attempt), true);
        }
        if (attempt.guardProtocol() != null) {
            return connector.bindConnector(attempt.profile(), attempt.connectorId(), attempt.vault(),
                attempt.sandboxOwner(), guard(attempt));
        }
        return connector.bindConnector(attempt.profile(), attempt.connectorId(), attempt.vault(),
            attempt.sandboxOwner());
    }


    /**
     * 값의 자리다. 값이 암호문 칸에 있고 대시보드가 방식을 알려 줬으면 로컬은 값 받기 주소, 칸 있는 원격은 Control Plane 중계 주소, 칸 없는 원격은
     * 푼 값(빈 값)이다. 아니면 null 이라 {@code bind.vault} 만 보내고, 보관 파일로 설치하지 않는 대시보드가 400 으로 거절해 설치 실패로 남는다
     * (docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」, 「PR3 원격 중계」).
     *
     * @throws IllegalStateException 값 받기 주소나 중계 주소를 만들 수 없거나 암호문을 풀지 못했다. 설치하지 않는다
     */
    private BindValues bindValues(ConnectorBindingAttempt attempt) {
        if (!attempt.sealed() || attempt.transport() == null) {
            return null;
        }
        if (attempt.transport() != ConnectorTransport.REMOTE) {
            return new BindValues(valuesUrl().orElseThrow(() -> new IllegalStateException("values url is not configured")), null);
        }
        if (attempt.relayed()) {
            return BindValues.relay(relays.relayUrl(attempt.bindingId())
                .orElseThrow(() -> new IllegalStateException("relay url is not configured")));
        }
        return new BindValues(null, secrets.open(attempt.connectionId(), attempt.ownerId()).orElseThrow(IllegalStateException::new));
    }


    /** guard 선언이 있는 바인딩의 비밀이 아닌 설치 맥락이다. 없으면 null 이다. */
    private static JsonNode guard(ConnectorBindingAttempt attempt) {
        if (attempt.guardProtocol() == null) {
            return null;
        }
        return JSON.createObjectNode().put("v", 1).put("protocol", attempt.guardProtocol())
            .put("bindingId", attempt.bindingId().toString()).put("connectionId", attempt.connectionId().toString())
            .put("connectionUpdatedAt", attempt.connectionRevision().toString())
            .put("manifestSha256", attempt.guardManifestSha256());
    }


    /** 재시작이 필요한 까닭이 그 서버만 껐다 켜서 풀리는 것뿐이고 바인딩이 아직 재시작 대기가 아닌가. */
    private static boolean needsCycle(InstallResult installed, boolean restartWaiting) {
        return installed.restartRequired() && installed.cycleAvailable() && !installed.pluginUpdated() && !restartWaiting;
    }


    /**
     * 설치 결과를 바인딩에 적는다. 바인딩은 {@code PENDING} 이 된다. 빠진 에이전트용 스킬은 이 응답의 목록으로 덮어쓴다.
     *
     * <p>바인딩 설치는 바뀐 것이 있을 때만 재시작이 필요하다고 답한다. 재시작이 필요 없는 바인딩 설치가 {@code reload_pending} 이면
     * 반영 예정 시각을 지금에서 {@code assistant.connector.binding.apply-delay} 뒤로 적는다(ADR-20261204 / connector-apply).
     *
     * <p>재시작 대기 시각은 {@code restartSince}(결과 트랜잭션 시각)다. plugin 이 파일을 다 쓰고 답한 뒤라, 이 시각보다 늦게 뜬 공유
     * gateway 는 새 파일을 읽었다. 재시작 감지가 이 시각과 gateway 기동 시각을 비교한다(ADR-20261204 / connector-apply).
     *
     * @return 재시작이나 반영 예정을 기다려야 해 지금 반영을 확인할 수 없는가
     */
    private boolean record(ConnectorBinding binding, InstallResult installed, Instant now, Instant restartSince) {
        // 빠진 에이전트용 스킬은 설치 응답마다 덮어쓴다. 껐다 켜기 단계와 상관없다.
        binding.recordSkippedSkills(installed.skippedSkills().stream()
            .map(skipped -> new SkippedSkill(skipped.name(), skipped.reasons()))
            .toList());
        // 껐다 켜기의 단계는 보낸 요청이 아니라 답이 정한다(ADR-20261204 / connector-apply). 끈 채 남았다는 답이 아니면 켜진 것이다.
        if (installed.cycleOff()) {
            binding.installed(installed.pluginUpdated(), now, restartSince);
            binding.clearApplyDue();
            binding.cycledOff(now);
            return true;
        }
        boolean wasOff = binding.cyclePhase() == CyclePhase.OFF;
        if (wasOff) {
            binding.clearCycle();
        }
        if (needsCycle(installed, binding.restartRequired())) {
            binding.installed(false, now);
            binding.clearApplyDue();
            binding.needCycle(now);
            return true;
        }
        boolean restart = installed.restartRequired() || installed.pluginUpdated();
        binding.installed(restart, now, restartSince);
        if (restart && binding.cyclePhase() == CyclePhase.IDLE_WAIT) {
            // 재시작이 껐다 켜기를 덮는다.
            binding.clearCycle();
        }
        if (wasOff && !restart) {
            // 켜기가 끝났다. 바뀐 것이 없다는 답도 앞선 켜기의 결과 저장이 실패한 경우라 같다.
            binding.scheduleApply(now.plus(properties.applyDelay()));
            return true;
        }
        // 재시작 대기는 재시작 감지나 관리자 다시 확인이 푼다. 남은 반영 예정 시각이 그 반영 완료를 막지 않게 비우고, 새로 잡지도 않는다.
        if (restart) {
            binding.clearApplyDue();
        }
        boolean scheduled = !binding.restartRequired() && installed.reloadPending();
        if (scheduled) {
            binding.scheduleApply(now.plus(properties.applyDelay()));
        }
        return restart || scheduled;
    }


    /** 현재 시도에만 설치와 probe 결과를 적는다. 이 단계는 연결의 revision을 바꾸지 않는다. */
    void record(ConnectorBinding binding, ConnectorBindingAttempt attempt, ConnectorInstallResult result, Instant retryAt) {
        Instant now = binding.updatedAt().isAfter(attempt.startedAt()) ? binding.updatedAt() : attempt.startedAt();
        Instant resultAt = clock.instant();
        if (result.installed() != null) {
            record(binding, result.installed(), now, resultAt.isAfter(now) ? resultAt : now);
        }
        if (result.undeclaredTools() != null) {
            binding.connection().recordUndeclaredTools(result.undeclaredTools());
        }
        if (result.outcome() == ResyncOutcome.READY) {
            binding.ready(now);
        } else {
            binding.pending(now);
            // 켜기는 같은 설치를 다시 보낼 뿐이라 실패해도 여기서 표시하지 않는다. 횟수 상한은 ConnectorBindingCycles 가 센다.
            boolean failing = attempt.automatic() || attempt.resumedFailure();
            if (retryAt != null && result.retryable()) {
                binding.scheduleApply(retryAt);
                binding.clearApplyFailed();
            } else if (failing && FAILED.contains(result.outcome()) && attempt.cycleStep() != CycleStep.ON) {
                binding.markApplyFailed(now);
            } else if (attempt.automatic() && result.installed() != null
                && (attempt.resumedFailure() || binding.applyFailedAt() != null) && !FAILED.contains(result.outcome())) {
                // 앞선 자동 시도의 실패 표시가 남으면 재시작 감지와 껐다 켜기가 이 바인딩을 집지 않아, 설치는 됐는데 반영되지 않는다.
                binding.resumeAfterFailure(now);
            }
            binding.trackWaiting(now);
        }
    }


    /**
     * 다시 보낸 뒤 읽은 설치가 그 방식대로 반영됐는가. 일반 바인딩은 바인딩 방식으로 켜져 있어야 한다.
     *
     * @return 반영됐으면 {@code READY}, {@code policy_hook} 만 거짓이면 {@code POLICY_HOOK_OFF}, 그 밖은 {@code NOT_INSTALLED}
     */
    static ResyncOutcome notInstalledReason(ConnectorState state) {
        boolean installed = state.configured() && state.enabled() && HermesConnectorClient.MODE_BIND.equals(state.mode());
        if (!installed) {
            return ResyncOutcome.NOT_INSTALLED;
        }
        return state.policyHook() ? ResyncOutcome.READY : ResyncOutcome.POLICY_HOOK_OFF;
    }


    /**
     * 설치된 금융 보호 맥락이 지금 선언보다 낡았는가. 바인딩 guard 의 선언 해시는 설치할 때만 쓰이고, 선언({@code assistant.json})이
     * 바뀐 배포 뒤에는 다시 설치해야 새 해시가 된다. 그 전에는 대시보드가 지원 확인을 묻지 않고 {@code pending} 으로 답해 금융 준비가
     * 거절된다. 대시보드가 guard 해시를 내지 않거나 선언에 금융 보호가 없으면 낡지 않은 것으로 본다.
     *
     * @param declaredSha256 지금 카탈로그 선언의 금융 보호 해시({@link ConnectorManifest#executionGuardManifestSha256()}). 없으면 null
     */
    static boolean guardStale(ConnectorState state, String declaredSha256) {
        JsonNode guard = state.executionGuard();
        if (declaredSha256 == null || guard == null || !guard.isObject() || !guard.path("manifestSha256").isString()) {
            return false;
        }
        return !declaredSha256.equals(guard.path("manifestSha256").stringValue());
    }


    /** 설치 상태에 바인딩 guard 가 실렸는가. 선언 해시를 대조할 바인딩만 카탈로그를 읽게 한다. */
    static boolean carriesGuard(ConnectorState state) {
        JsonNode guard = state.executionGuard();
        return guard != null && guard.isObject() && guard.path("manifestSha256").isString();
    }


    /**
     * 바인딩 설치와 반영 확인을 실행한다.
     *
     * <p>새 붙이기의 명시적 거절만 호출자에게 넘겨 해당 시도의 행을 지우게 한다. 그 밖의 실패는 결과로 돌려주고,
     * 실패 단계와 커넥터 번호와 예외 종류만 경고로 남긴다. 예외 메시지와 원격 응답은 남기지 않는다.
     */
    ConnectorInstallResult execute(ConnectorBindingAttempt attempt) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("installation HTTP requires no transaction");
        }
        if (attempt.waiting() != null) {
            return new ConnectorInstallResult(null, attempt.waiting(), null);
        }
        String step = STEP_INSTALL_STATE;
        InstallResult installed = null;
        try {
            step = STEP_INSTALL;
            installed = sendAgain(attempt);
            if (installed.cycleOff() || needsCycle(installed, attempt.restartRequired())) {
                return new ConnectorInstallResult(installed, ResyncOutcome.CYCLE_PENDING, null);
            }
            if (attempt.cycleStep() == CycleStep.ON && !installed.restartRequired() && !installed.pluginUpdated()) {
                return new ConnectorInstallResult(installed, ResyncOutcome.APPLY_SCHEDULED, null);
            }
            boolean restart = installed.restartRequired() || installed.pluginUpdated();
            boolean scheduled = !restart && !attempt.restartRequired() && installed.reloadPending();
            ResyncOutcome outcome = restart ? ResyncOutcome.RESTART_PENDING
                : scheduled ? ResyncOutcome.APPLY_SCHEDULED : ResyncOutcome.NOT_INSTALLED;
            // 값 교체는 바뀐 것이 없다는 답이면 반영을 기다릴 것이 없으니 지금 확인한다. 값 받기 주소나 중계 주소로 붙은 바인딩은 값이 바뀌어도
            // 정의가 그대로라 대시보드가 바뀐 것 없이 답한다. 여기서 끝내면 반영 예정도 없이 PENDING 으로 남는다
            // (docs/features/platform/user-secret-store/design.md 의 REQ10). 시작할 때 남은 대기가 있었으면 확인하지 않고 그 대기를 둔다.
            boolean checkNow = attempt.checkInstallation() || attempt.checkAfterReplace();
            if (!checkNow || restart || scheduled) {
                return new ConnectorInstallResult(installed, outcome, null);
            }
            step = STEP_INSTALL_STATE;
            outcome = notInstalledReason(connector.readConnector(attempt.profile(), attempt.connectorId()));
            if (outcome != ResyncOutcome.READY) {
                return new ConnectorInstallResult(installed, outcome, null);
            }
            step = STEP_PROBE;
            ProbeResult probe = connector.probe(attempt.profile(), attempt.mcpServer());
            // `default_tool_policy: ask` 는 선언하지 않은 도구를 거절하지 않고 호출마다 물으므로 세지 않는다.
            int undeclared = attempt.undeclaredAsk() ? 0
                : (int)probe.tools().stream().filter(name -> !attempt.declaredTools().contains(name)).count();
            if (!probe.ok()) {
                outcome = ResyncOutcome.PROBE_FAILED;
                log.warn("connector {} failed at {}: probe_failed reason={}", attempt.connectorId(), STEP_PROBE, probe.failure().word());
            } else if (probe.tools().isEmpty()) {
                outcome = ResyncOutcome.NO_TOOLS;
                log.warn("connector {} failed at {}: no_tools", attempt.connectorId(), STEP_PROBE);
            }
            return new ConnectorInstallResult(installed, outcome, undeclared, !probe.ok()
                && (probe.failure() == ConnectorProbeFailure.TIMEOUT || probe.failure() == ConnectorProbeFailure.CONNECTION_CLOSED));
        } catch (ConnectorSandboxUnavailable | ConnectorInstallConflict | ConnectorProfileRejected ex) {
            if (!attempt.checkInstallation() && !attempt.replaceValues() && !attempt.automatic()) {
                throw ex;
            }
            warn(step, attempt.connectorId(), ex);
            return new ConnectorInstallResult(installed, ResyncOutcome.CALL_FAILED, null);
        } catch (RuntimeException ex) {
            warn(step, attempt.connectorId(), ex);
            return new ConnectorInstallResult(installed, ResyncOutcome.CALL_FAILED, null, temporaryFailure(ex));
        }
    }


    /** 재시작 중에도 나올 수 있는 통신 실패다. 권한 오류와 응답 형식 오류는 다시 보내지 않는다. */
    static boolean temporaryFailure(RuntimeException failure) {
        if (!(failure instanceof DashboardCallFailed dashboard)) {
            return false;
        }
        return switch (dashboard.reason()) {
            case TRANSPORT, TIMEOUT -> true;
            case HTTP_STATUS -> dashboard.status() >= 500;
            case EMPTY_BODY, MALFORMED -> false;
        };
    }


    /**
     * 실패한 단계와 커넥터 번호와 예외 종류만 남긴다. 예외 메시지와 원격 응답에는 칸 값이 섞일 수 있어 적지 않는다. 대시보드 호출 실패는
     * 비밀이 아닌 까닭(HTTP 상태, 시간 초과, 연결 실패, 틀린 칸 이름)을 함께 남긴다.
     */
    static void warn(String step, String connectorId, RuntimeException ex) {
        log.warn("connector {} failed at {}: {}", connectorId, step, DashboardCallFailed.describe(ex));
    }
}
