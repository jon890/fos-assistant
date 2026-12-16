package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.PendingToolsetOutcome;
import com.bifos.assistant.agent.application.dto.SandboxReapplyOutcome;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 새로 만든 에이전트에 운영이 정한 기본 도구를 켠다(ADR-20261008-default-toolsets, ADR-20261203 / open-tool-tiers).
 *
 * <p>첫 로그인의 기본 비서, 사용자가 만든 에이전트, 관리자가 등록한 에이전트, 플러그인 전문 에이전트가 모두 이 쓰기를 쓴다.
 *
 * <p>사람이 고르지 않은 도구라 등급 판정 대신 운영 설정을 허락으로 본다. 대신 셸·파일·사진 도구는 실행 공간 정책에 등록된
 * profile 에서만 켠다. 등록되지 않았으면 그 도구를 빼고 나머지만 켜며 경고를 남긴다. local 로 켜면 그 셸이 다른 profile 의
 * {@code .env} 와 커넥터 값 파일에 닿는다(ADR-086, ADR-20261120 / no-local-shell).
 *
 * <p>실패해도 예외를 올리지 않는다. 로그인은 이미 끝났고, 도구는 관리자가 에이전트 도구 화면에서 다시 켤 수 있다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AgentDefaultToolsets {

    private final HermesToolsetClient toolsets;
    private final ProfileSkillFiles skillFiles;
    private final AgentConnectorBindings connectorBindings;
    private final BackgroundTasks backgroundTasks;
    private final PeopleProperties peopleProperties;
    private final AgentRepository agents;
    private final TransactionTemplate transactions;


    /** 운영 설정 {@code assistant.people.default-toolsets} 의 기본 도구다. */
    public List<String> configured() {
        return peopleProperties.defaultToolsets();
    }


    /** 운영 설정의 기본 도구를 {@link #applyAfterCommit} 으로 켠다. */
    public void applyConfiguredAfterCommit(Agent agent) {
        applyAfterCommit(agent, configured());
    }


    /**
     * 부르는 쪽의 트랜잭션이 커밋된 뒤 요청 밖에서 {@link #apply} 를 부른다. 트랜잭션이 없으면 곧바로 요청 밖에서 시작한다.
     *
     * <p>만들기 응답이 Hermes 쓰기를 기다리지 않고, 되돌려진 만들기의 profile 에는 도구를 켜지 않는다.
     */
    public void applyAfterCommit(Agent agent, List<String> defaults) {
        if (defaults.isEmpty()) {
            return;
        }
        Runnable start = () -> backgroundTasks.start("default-toolsets-" + agent.code(), () -> apply(agent, defaults));
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            start.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                start.run();
            }
        });
    }


    /**
     * 지금 켜진 도구에 기본 도구를 더해 쓴다.
     *
     * <p>에이전트 행을 잠그고 최신 주인과 공개 범위를 다시 읽은 뒤 Hermes 에 쓴다(rule-68). 만든 직후 이 쓰기가 늦는 동안 주인이 그룹
     * 공개로 바꾸거나 관리자가 주인을 바꾸면, 만들 때의 엔티티로 쓰면 그룹 공개 에이전트에 셸을 켜거나 옛 주인 키로 새 주인의 공간
     * 설정을 덮는다. 도구 저장과 공개 범위 바꾸기, 주인 바꾸기가 같은 행 잠금을 쥐고 Hermes 를 쓰므로 그 사이에 끼지 않는다. 지운
     * 에이전트면 쓰지 않는다.
     *
     * @return Hermes 에 쓴 목록. 쓸 것이 없었거나 쓰지 못했으면 빈 목록이다
     */
    public List<String> apply(Agent agent, List<String> defaults) {
        if (defaults.isEmpty()) {
            return List.of();
        }
        try {
            return transactions.execute(status -> {
                Agent current = agents.findByIdForUpdate(agent.id()).orElse(null);
                if (current == null || current.isDeleted()) {
                    return List.<String>of();
                }
                List<String> written = write(current, defaults);
                if (!written.isEmpty()) {
                    warnIfNotApplied(current, written);
                }
                return written;
            });
        } catch (RuntimeException failure) {
            log.warn(
                "기본 도구를 켜지 못했다. 관리자가 에이전트 도구 화면에서 켜야 한다 agent={} profile={}",
                agent.code(),
                agent.hermesProfile(),
                failure);
            return List.of();
        }
    }


    /**
     * 기다리던 기본 도구를 지금 켜진 도구에 더하고, 목록에 실행 공간 도구가 있을 때만 실행 공간 안에서 켠다(ADR-20261119 / image-gen-defaults).
     *
     * <p>목록에 실행 공간 도구가 있으면 격리된 쓰기만 하고, 이미 켜져 있어도 쓴다. 나머지 기본 도구는 첫 로그인 때 이미 정했고,
     * 여기서는 기다리는 이름만 본다. 지금 켜진 원본 조회 도구는 사람의 저장처럼 남긴다.
     *
     * <p>그룹 공개 에이전트와 주인 없는 에이전트는 그룹 공개에서 켤 수 있는 이름(셸 계열)만 에이전트 전용 공간에 켜고, 사진 계열은
     * 켜지 않는다(ADR-20261203 / open-tool-tiers). 켤 수 있는 이름이 없으면 기다리지 않는다.
     *
     * @param pendingNames 기다리는 도구 이름. 비어 있지 않다
     * @return 그 profile 의 설정 때문에 Hermes 가 거절했으면 {@link PendingToolsetOutcome#PROFILE_CONFLICT} 다
     * @throws ApiException Hermes 가 답하지 않았거나 쓴 도구가 켜지지 않았을 때. 다음 차례에 다시 본다
     */
    public PendingToolsetOutcome enablePending(Agent agent, List<String> pendingNames) {
        // Hermes 에 묻기 전에 정한다. Hermes 가 답하지 않아도 기다리지 않을 에이전트는 빠져야 한다.
        List<String> names = agent.visibility() == AgentVisibility.GROUP || agent.ownerUserId() == null
            ? pendingNames.stream().filter(name -> !AgentToolPolicy.requiresPrivate(name)).toList()
            : pendingNames;
        if (names.isEmpty()) {
            return PendingToolsetOutcome.NOT_ALLOWED;
        }
        // 셸 계열만 비밀값 요청 스킬과 함께 켜지 않는다. 그림과 영상 만들기는 스킬과 상관없이 켠다(ADR-20261203 / open-tool-tiers).
        if (names.stream().anyMatch(AgentToolPolicy::isShellToolset)
            && !skillFiles.uploadedRequestingSecrets(agent.hermesProfile()).isEmpty()) {
            return PendingToolsetOutcome.SKILL_REQUESTS_SECRETS;
        }
        List<String> enabled = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile());
        List<String> desired = desired(enabled, names, connectorBindings.connectorServers(agent.id()));
        try {
            // 이미 켜져 있어도 한 번은 다시 쓴다. 도구만 켜져 있고 이미지 서비스 설정이 없는 profile 에 설정을 넣으려는 것이다.
            if (AgentToolPolicy.hasSandboxToolset(desired)) {
                toolsets.writeApiServerInSandbox(agent.hermesProfile(), desired, agent.sandboxOwner());
            } else {
                toolsets.writeApiServer(agent.hermesProfile(), desired, agent.sandboxOwner());
            }
        } catch (ApiException rejected) {
            if (rejected instanceof HermesRequestRejected conflict && conflict.profileConfigConflict()) {
                return PendingToolsetOutcome.PROFILE_CONFLICT;
            }
            if (rejected.code() != ErrorCode.AGENT_SANDBOX_UNAVAILABLE) {
                throw rejected;
            }
            return PendingToolsetOutcome.SANDBOX_UNAVAILABLE;
        }
        if (!toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()).containsAll(names)) {
            throw new ApiException(ErrorCode.AGENT_TOOLS_NOT_APPLIED, "Hermes did not apply the pending default toolsets");
        }
        return PendingToolsetOutcome.ENABLED;
    }


    /**
     * 내장 위임을 빼고, 실행 공간 도구가 켜져 있으면 실행 공간 쓰기로 다시 저장한다(ADR-20261120 / no-local-shell).
     *
     * <p>이미 local 로 켜진 셸을 바로잡는 기동 작업이 부른다. 공개 범위와 올린 스킬로 제외하지 않는다. 그런 에이전트도 이미 셸이
     * 켜져 있다면 local 로 남아서는 안 되기 때문이다. 그룹 공개 에이전트는 에이전트 전용 공간 키로 다시 쓴다.
     * plugin 이 정책에 없는 profile 이라 거절했고 {@code mayRemoveShell} 이 참일 때만 실행 공간 도구를 빼고 다시 쓴다. 정책이 없거나
     * 틀린 거절과 Hermes 실패는 그대로 올려 부르는 쪽이 다음에 다시 보게 한다.
     *
     * @param mayRemoveShell 배포 때 한 번 점검하는 에이전트다. 거짓이면 정책 밖이어도 셸을 끄지 않는다
     * @throws ApiException 정책 밖 거절이 아닌 실패. 아무것도 바꾸지 않았다
     */
    public SandboxReapplyOutcome reapplySandbox(Agent agent, boolean mayRemoveShell) {
        List<String> enabled = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile());
        if (!AgentToolPolicy.hasSandboxToolset(enabled)) {
            if (!enabled.contains(AgentToolPolicy.DELEGATION)) {
                return SandboxReapplyOutcome.NOT_NEEDED;
            }
            LinkedHashSet<String> remaining = new LinkedHashSet<>(enabled);
            remaining.add(AgentToolPolicy.CONTROL_PLANE_MCP);
            remaining.addAll(connectorBindings.connectorServers(agent.id()));
            remaining.remove(AgentToolPolicy.DELEGATION);
            remaining.remove(AgentToolPolicy.MEMORY);
            toolsets.writeApiServer(agent.hermesProfile(), List.copyOf(remaining), agent.sandboxOwner());
            return SandboxReapplyOutcome.DELEGATION_REMOVED;
        }
        List<String> desired = desired(enabled, List.of(), connectorBindings.connectorServers(agent.id()));
        if (writeSandbox(agent.hermesProfile(), desired, agent.sandboxOwner())) {
            return SandboxReapplyOutcome.REWRITTEN;
        }
        if (!mayRemoveShell) {
            log.warn(
                "실행 공간 정책에 없는 profile 이지만 이미 점검한 에이전트라 도구 목록을 유지했다 agent={} profile={} delegationEnabled={}",
                agent.code(),
                agent.hermesProfile(),
                enabled.contains(AgentToolPolicy.DELEGATION));
            return SandboxReapplyOutcome.UNLISTED_KEPT;
        }
        return removeShell(agent, desired, "실행 공간 정책에 없는 profile 이라");
    }


    /**
     * 실행 공간으로 다시 저장할 지금 목록이다. 실행 공간 도구가 꺼져 있으면 빈 목록이다.
     *
     * <p>Hermes 의 켜진 도구와 붙은 플러그인 서버를 읽기만 한다. 지금 켜진 원본 조회 도구는 사람의 저장처럼 남긴다.
     */
    public List<String> sandboxRewriteList(Agent agent) {
        List<String> enabled = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile());
        if (!AgentToolPolicy.hasSandboxToolset(enabled)) {
            return List.of();
        }
        return desired(enabled, List.of(), connectorBindings.connectorServers(agent.id()));
    }


    /**
     * {@link #sandboxRewriteList} 의 목록을 그 주인 키의 실행 공간 쓰기로 저장한다.
     *
     * @return 정책 밖 profile 이라 거절됐으면 거짓이다. 그때 목록은 바뀌지 않았다
     * @throws ApiException 정책 밖 거절이 아닌 실패
     */
    public boolean writeSandbox(String profileName, List<String> desired, String sandboxOwner) {
        try {
            toolsets.writeApiServerInSandbox(profileName, desired, sandboxOwner);
            return true;
        } catch (HermesRequestRejected rejected) {
            if (!rejected.profileUnlisted()) {
                throw rejected;
            }
            return false;
        }
    }


    private SandboxReapplyOutcome removeShell(Agent agent, List<String> desired, String reason) {
        toolsets.writeApiServer(
            agent.hermesProfile(), AgentToolPolicy.withoutSandboxToolsets(desired), agent.sandboxOwner());
        log.warn("{} 셸·파일·코드 실행·사진 도구를 껐다 agent={} profile={}", reason, agent.code(), agent.hermesProfile());
        return SandboxReapplyOutcome.SHELL_REMOVED;
    }


    private List<String> write(Agent agent, List<String> defaults) {
        List<String> enabled = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile());
        List<String> current = enabled.stream().filter(AgentToolPolicy::isKnown).toList();
        List<String> wanted = allowedFor(agent, defaults);
        if (current.containsAll(wanted)) {
            return List.of();
        }
        Set<String> connectorServers = connectorBindings.connectorServers(agent.id());
        List<String> desired = desired(enabled, wanted, connectorServers);
        if (!AgentToolPolicy.hasSandboxToolset(desired)) {
            toolsets.writeApiServer(agent.hermesProfile(), desired, agent.sandboxOwner());
            return desired;
        }
        try {
            toolsets.writeApiServerInSandbox(agent.hermesProfile(), desired, agent.sandboxOwner());
            return desired;
        } catch (ApiException rejected) {
            if (rejected.code() != ErrorCode.AGENT_SANDBOX_UNAVAILABLE) {
                throw rejected;
            }
            log.warn(
                "실행 공간을 쓸 수 없어 기본 도구에서 셸·파일·사진 도구를 뺐다. 정책 등록을 확인한 뒤 관리자가 켠다 agent={} profile={}",
                agent.code(),
                agent.hermesProfile());
        }
        List<String> fallbackWanted = AgentToolPolicy.withoutSandboxToolsets(wanted);
        if (current.containsAll(fallbackWanted)) {
            return List.of();
        }
        // 지금 켜진 것은 그대로 둔다. 그 안에 셸 계열이 있으면 plugin 이 정책 밖 저장을 거절하므로 쓰지 않는다(ADR-20261120 / no-local-shell).
        List<String> fallback = desired(enabled, fallbackWanted, connectorServers);
        if (AgentToolPolicy.hasSandboxToolset(fallback)) {
            log.warn(
                "셸 계열이 이미 켜진 profile 이라 실행 공간 없이 기본 도구를 쓰지 않았다 agent={} profile={}",
                agent.code(),
                agent.hermesProfile());
            return List.of();
        }
        toolsets.writeApiServer(agent.hermesProfile(), fallback, agent.sandboxOwner());
        return fallback;
    }


    /** 쓴 내장 도구가 실제 API 실행에 켜졌는지 본다. profile 설정이 막은 도구는 여기서 드러난다. */
    private void warnIfNotApplied(Agent agent, List<String> written) {
        List<String> applied = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile());
        List<String> missing = written.stream()
            .filter(AgentToolPolicy::isKnown)
            .filter(name -> !applied.contains(name))
            .toList();
        if (!missing.isEmpty()) {
            log.warn(
                "기본 도구 가운데 켜지지 않은 것이 있다 agent={} profile={} missing={}",
                agent.code(),
                agent.hermesProfile(),
                missing);
        }
    }


    /** 공개 범위와 올린 스킬 때문에 켤 수 없는 기본 도구를 빼고 남은 것이다. */
    private List<String> allowedFor(Agent agent, List<String> defaults) {
        List<String> result = defaults;
        if (agent.visibility() == AgentVisibility.GROUP) {
            result = result.stream()
                .filter(name -> !AgentToolPolicy.requiresPrivate(name))
                .toList();
        }
        // 셸 도구가 켜지면 Hermes 가 스킬이 요청한 profile 의 환경 값과 파일을 실행 공간에 넣는다(ADR-086). 그 값에 닿는 셸 계열만
        // 뺀다(ADR-20261203 / open-tool-tiers).
        if (result.stream().anyMatch(AgentToolPolicy::isShellToolset)
            && !skillFiles.uploadedRequestingSecrets(agent.hermesProfile()).isEmpty()) {
            log.warn(
                "비밀 요청 칸이 있는 올린 스킬이 있어 기본 도구에서 셸 계열을 뺐다 agent={} profile={}",
                agent.code(),
                agent.hermesProfile());
            result = result.stream().filter(name -> !AgentToolPolicy.isShellToolset(name)).toList();
        }
        return result;
    }


    /**
     * 대시보드는 목록을 통째로 바꾸므로 지금 켜진 것과 Control Plane MCP, 붙은 커넥터 서버를 함께 보낸다(ADR-20261204 / connector-binding).
     *
     * <p>지금 켜진 원본 조회 도구도 남긴다. 그 toolset 은 profile plugin 이 등록해 목록에서 빠져도 Hermes 가 켜므로, 빼고 보내면 대시보드
     * plugin 이 「요청 목록에 없는 도구가 열린다」 로 거절한다. 첫 로그인의 기본 도구 저장이 이것을 빠뜨려 새 profile 마다 한 번 거절됐다.
     *
     * @param enabled Hermes 가 지금 켰다고 답한 이름. 설정 항목이 아닌 이름은 원본 조회 도구만 남긴다
     */
    private static List<String> desired(List<String> enabled, List<String> wanted, Set<String> connectorServers) {
        LinkedHashSet<String> result = new LinkedHashSet<>(enabled.stream().filter(AgentToolPolicy::isKnown).toList());
        result.addAll(wanted);
        result.add(AgentToolPolicy.CONTROL_PLANE_MCP);
        result.addAll(connectorServers);
        result.remove(AgentToolPolicy.DELEGATION);
        if (enabled.contains(AgentToolPolicy.ATTACHMENT_INSPECTION)) {
            result.add(AgentToolPolicy.ATTACHMENT_INSPECTION);
        }
        return List.copyOf(result);
    }
}
