package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorErrors;
import com.bifos.assistant.agent.application.port.AgentConnectorDetacher;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorBindingAttempt;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionsView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.application.dto.CycleStep;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.entity.DetachedCompanion;
import com.bifos.assistant.connector.connection.domain.entity.DetachedCompanionId;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.repository.DetachedCompanionRepository;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.infra.SkillPublisher;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트의 연결을 붙이고 떼고 다시 확인하는 요청을 받아, 권한을 확인하고 잠근 뒤 단계를 차례로 부른다(ADR-20261204 / connector-binding).
 *
 * <p>설치를 시작하고 결과를 적는 일은 {@link ConnectorInstallAttempts}, 떼는 일은 {@link ConnectorDetachments} 가 갖는다.
 *
 * <p>붙이고 떼는 사람은 그 에이전트의 주인이고 자기 연결만 붙인다. 관리자도 남의 에이전트에는 붙이거나 떼지 못한다.
 * 재시작 없이 반영될 설치는 반영 예정 시각이 지나면 {@link ConnectorBindingApplier#applyDue()} 가 스스로
 * 확인한다(ADR-20261204 / connector-apply). 관리자는 자동 반영이 실패한 바인딩만 다시 확인한다. 붙이기와 떼기,
 * 반영 완료, 예약 확인은 사용자 행을 먼저, 에이전트 행을 다음에 잠근다. 관리자 수정도 같은 에이전트 행을
 * 잠그므로 동시에 와도 한쪽이 다른 쪽의 커밋을 보고 판정한다.
 *
 * <p>설치 외부 호출은 시작 상태를 커밋한 뒤 트랜잭션 밖에서 한다. 순서와 실패 처리는
 * {@code docs/features/connectors/connector/flow.md}가 갖는다.
 *
 * <p>{@link #reinstall}, {@link #resync} 는 연결 서비스가 자기 트랜잭션 안에서 부르는 단계다. 프록시를
 * 거쳐 부르므로 public 으로 둔다.
 */
@Slf4j
@Service
public class ConnectorBindingService implements AgentConnectorDetacher {
    private final ConnectorBindingRepository bindings;
    private final ConnectorConnectionRepository connections;
    private final AgentRepository agents;
    private final AppUserRepository users;
    private final ConnectorManifests connectorManifests;
    private final SkillPublisher skills;
    private final ConnectorInstallAttempts attempts;
    private final ConnectorGatewayRestarts restarts;
    private final Clock clock;
    private final ConnectorBindingProperties properties;
    private final ConnectorDetachments detachments;
    private final ConnectorAttachRetries retries;
    private final DetachedCompanionRepository detachedCompanions;


    /**
     * 반영 완료의 트랜잭션이 본 결과다. 확인하지 못한 상태도 커밋한 뒤에 실패를 알리려고 값으로 돌려준다.
     *
     * @param attempt 결과 트랜잭션에서 대조할 설치 입력
     * @param manifest 응답 화면을 만드는 선언. 카탈로그에서 빠졌으면 null
     */
    private record Confirmed(ConnectorBindingAttempt attempt, ConnectorManifest manifest) {
    }

    /** 이미 붙은 바인딩이면 view만 있고, 새 붙이기면 커밋한 설치 입력만 있다. */
    private record Bound(AgentConnectionView view, ConnectorBindingAttempt attempt) {
    }


    // 설치 경계와 시계는 협력 객체와 주입된 Clock이 갖는다.
    @Autowired
    public ConnectorBindingService(
        ConnectorBindingRepository bindings,
        ConnectorConnectionRepository connections,
        AgentRepository agents,
        AppUserRepository users,
        ConnectorManifests connectorManifests,
        SkillPublisher skills,
        ConnectorInstallAttempts attempts,
        ConnectorGatewayRestarts restarts,
        Clock clock,
        ConnectorBindingProperties properties,
        ConnectorDetachments detachments,
        ConnectorAttachRetries retries,
        DetachedCompanionRepository detachedCompanions) {
        this.bindings = bindings;
        this.connections = connections;
        this.agents = agents;
        this.users = users;
        this.connectorManifests = connectorManifests;
        this.skills = skills;
        this.attempts = attempts;
        this.restarts = restarts;
        this.clock = clock;
        this.properties = properties;
        this.detachments = detachments;
        this.retries = retries;
        this.detachedCompanions = detachedCompanions;
    }


    /**
     * 그 에이전트에서 본 내 연결들이다. 해제한 연결은 빠진다. 주인만 읽는다.
     */
    @Transactional(readOnly = true)
    public AgentConnectionsView listForAgent(CurrentUser user, String agentCode) {
        Agent agent = requireOwned(user, agentCode, false);
        Map<String, ConnectorManifest> manifests = connectorManifests.read().stream()
            .collect(Collectors.toMap(ConnectorManifest::id, Function.identity()));
        Map<Long, ConnectorBinding> bound = bindings.findByAgentId(agent.id()).stream()
            .collect(Collectors.toMap(binding -> binding.connection().id(), Function.identity()));
        List<AgentConnectionView> views = connections.findByUserId(user.id()).stream()
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED)
            .sorted(Comparator.comparing(ConnectorConnection::connectorId))
            .map(connection -> view(connection, bound.get(connection.id()), manifests.get(connection.connectorId())))
            .toList();
        return new AgentConnectionsView(views, null);
    }


    /**
     * 내 연결을 내 에이전트에 붙인다. 이미 붙어 있으면 지금 상태를 돌려준다.
     *
     * <p>붙인 바인딩은 늘 {@code PENDING} 이다. 대시보드가 {@code reload_pending} 으로 답하면 공유 gateway 의 MCP 설정
     * 맞추기 주기가 새 서버를 연결하므로 반영 예정 시각을 적고, 그 시각이 지나면 {@link ConnectorBindingApplier#applyDue()}
     * 가 {@code READY} 로 바꾼다(ADR-20261204 / connector-apply). 재시작이 필요하다고 답하면 재시작 대기로 두고 관리자 반영 완료가 바꾼다.
     * {@code skills} toolset 은 켜지 않는다. 도구 선택은 주인이 화면에서 정하고 (ADR-029) 붙이기가 다른 도구를 몰래 켜지
     * 않는다.
     *
     * <p>대시보드가 409 나 401 로 거절하면 대시보드는 아무것도 바꾸지 않았고, 결과 트랜잭션이 현재 시도의 바인딩 행만 지운다.
     * 그 밖의 외부 실패는 바인딩을 {@code PENDING} 으로 남기고 연결 실패로 끝낸다. 대시보드가 반쯤 반영했을 수 있어 다음 연결
     * 확인이 그 바인딩의 설치를 다시 보낸다.
     *
     * <p>커넥터가 {@code single_binding} 을 선언했고 그 연결이 이미 다른 에이전트에 붙어 있으면 설치 전에 거절한다.
     * 대시보드가 409 {@code sandbox_unavailable} 로 거절하면 실행 공간이 없다는 다른 오류로 옮긴다.
     */
    public AgentConnectionView bind(CurrentUser user, String agentCode, String connectorId) {
        return bind(user, agentCode, connectorId, true, null);
    }


    AgentConnectionView bindDefault(CurrentUser user, String agentCode, String connectorId) {
        return bind(user, agentCode, connectorId, false, null);
    }


    void bindCompanion(CurrentUser user, String agentCode, String connectorId, String hostId) {
        bind(user, agentCode, connectorId, false, hostId);
    }


    private AgentConnectionView bind(CurrentUser user, String agentCode, String connectorId, boolean byOwner, String hostId) {
        Optional<ConnectorManifest> manifest = connectorManifests.find(connectorId);
        Agent found = requireOwned(user, agentCode, false);
        String profile = found.hermesProfile();
        Set<String> taken = manifest.filter(declared -> !declared.skills().isEmpty())
            .map(declared -> skills.list(profile).stream().map(HermesSkill::name).collect(Collectors.toSet()))
            .orElse(Set.of());
        Bound started = attempts.start(() -> bindLocked(user, agentCode, connectorId, manifest, profile, taken, byOwner, hostId));
        if (started.attempt() == null) {
            return started.view();
        }
        ConnectorBindingAttempt attempt = started.attempt();
        Optional<ResyncOutcome> outcome;
        try {
            outcome = byOwner ? attempts.execute(attempt, this::forgetDetachedCompanion) : attempts.execute(attempt);
        } catch (ConnectorSandboxUnavailable ex) {
            if (attempts.reject(attempt)) {
                throw new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE,
                    "the agent profile has no isolated workspace for this connector");
            }
            outcome = Optional.empty();
        } catch (ConnectorInstallConflict ex) {
            if (attempts.reject(attempt)) {
                throw new ApiException(ErrorCode.CONNECTOR_BIND_CONFLICT, "the agent profile conflicts with this connector");
            }
            outcome = Optional.empty();
        } catch (ConnectorProfileRejected ex) {
            if (attempts.reject(attempt)) {
                throw new ApiException(ErrorCode.CONNECTOR_PROFILE_NOT_READY, "the agent profile does not accept connectors yet");
            }
            outcome = Optional.empty();
        }
        if (outcome.orElse(null) == ResyncOutcome.CALL_FAILED) {
            throw new ConnectorOperationFailure();
        }
        return currentView(user.id(), attempt.agentId(), connectorId, manifest.orElse(null));
    }


    /**
     * 첫 설치 호출이 실패해 남은 바인딩에 설치를 다시 보낸다({@link ConnectorBinding#installStalled}). 자동 시도라 실패하면 실패 표시를 남긴다.
     * 앞선 시도의 실패 표시는 보내기 전에 비우고 시도에만 남긴다. 바인딩에 남겨 두면 설치를 보내는 동안 화면과 비서가 멈춘 연결로 본다.
     *
     * @return 적용한 결과. 그사이 떼어졌거나 다른 길이 이어 보냈으면 빈 값
     */
    Optional<ResyncOutcome> resumeInstall(CurrentUser user, String agentCode, ConnectorManifest manifest) {
        ConnectorBindingAttempt attempt = attempts.start(() -> {
            attempts.lockOwner(user.id());
            Agent agent = requireOwned(user, agentCode, true);
            return connections.findByUserIdAndConnectorId(user.id(), manifest.id())
                .filter(found -> found.status() == ConnectionStatus.READY && found.valuesStored())
                .flatMap(found -> bindings.findByAgentIdAndConnectionId(agent.id(), found.id()))
                .filter(binding -> binding.installStalled(now()))
                .map(binding -> resumeInstall(binding, Optional.of(manifest)))
                .orElse(null);
        });
        return attempt == null ? Optional.empty() : attempts.execute(attempt);
    }


    private ConnectorBindingAttempt resumeInstall(ConnectorBinding binding, Optional<ConnectorManifest> manifest) {
        ConnectorBindingAttempt resumed = attempts.begin(
            binding, manifest, true, false, false, now(), true, CycleStep.NONE);
        binding.clearApplyFailed();
        return resumed;
    }


    /** 소유자와 에이전트를 잠근 뒤 새 바인딩과 설치 입력을 함께 커밋한다. */
    private Bound bindLocked(CurrentUser user, String agentCode, String connectorId,
        Optional<ConnectorManifest> manifest, String profile, Set<String> taken, boolean byOwner, String hostId) {
        attempts.lockOwner(user.id());
        Agent agent = requireOwned(user, agentCode, true);
        ConnectorConnection connection = connections
            .findByUserIdAndConnectorId(user.id(), connectorId)
            .filter(found -> found.status() == ConnectionStatus.READY && found.valuesStored())
            .orElseThrow(() -> new ApiException(ErrorCode.CONNECTOR_NOT_CONNECTED, "connect this connector first"));
        DetachedCompanionId pair = new DetachedCompanionId(connection.id(), agent.id());
        if (hostId != null && (detachedCompanions.existsById(pair) || !isCompanionHost(user.id(), agent.id(), hostId, false))) {
            return new Bound(null, null);
        }
        Optional<ConnectorBinding> existing = bindings.findByAgentIdAndConnectionId(agent.id(), connection.id());
        if (existing.isPresent()) {
            ConnectorBinding binding = existing.get();
            if (byOwner) {
                binding.keepByOwner();
                forgetDetachedCompanion(binding);
            } else if (hostId != null && binding.origin() == BindingOrigin.COMPANION && binding.installStalled(now())) {
                return new Bound(null, resumeInstall(binding, manifest));
            }
            return new Bound(view(connection, binding, manifest.orElse(null)), null);
        }
        ConnectorManifest declared = manifest.orElseThrow(ConnectorErrors::notFound);
        if (declared.singleBinding()
            && !bindings.findByConnectionId(connection.id()).isEmpty()) {
            throw new ApiException(ErrorCode.CONNECTOR_SINGLE_BINDING, "this connection is attached to another agent");
        }
        if (!Objects.equals(agent.hermesProfile(), profile)) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "the agent profile changed while preparing");
        }
        if (declared.skills().stream().anyMatch(taken::contains)) {
            throw new ApiException(ErrorCode.SKILL_NAME_TAKEN, "the agent already has a skill named like a skill of this connector");
        }
        Instant now = now();
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, declared.mcpServer(), now);
        if (hostId != null) {
            binding.attachedAsCompanion();
        }
        bindings.save(binding);
        return new Bound(null, attempts.begin(binding, manifest, false, false, false, now));
    }


    /**
     * 내 에이전트에서 연결을 뗀다. 붙어 있지 않으면 아무것도 하지 않는다.
     *
     * <p>여기서 주인을 확인하고 잠근 뒤, 떼는 일은 {@link ConnectorDetachments#detachByOwner} 가 한다.
     */
    @Transactional
    public void unbind(CurrentUser user, String agentCode, String connectorId) {
        attempts.lockOwner(user.id());
        Agent agent = requireOwned(user, agentCode, true);
        Optional<ConnectorConnection> connection = connections.findByUserIdAndConnectorId(user.id(), connectorId);
        Optional<ConnectorBinding> binding = connection.flatMap(found -> bindings.findByAgentIdAndConnectionId(agent.id(), found.id()));
        if (binding.isEmpty()) {
            return;
        }
        detachments.detachByOwner(user, agent, connection.get(), binding.get());
        detachedCompanions.save(new DetachedCompanion(new DetachedCompanionId(connection.get().id(), agent.id())));
    }


    private void forgetDetachedCompanion(ConnectorBinding binding) {
        detachedCompanions.deleteById(new DetachedCompanionId(binding.connection().id(), binding.agent().id()));
    }


    /** 사용자와 에이전트를 잠근 뒤에도 함께 쓰는 조건이 사라졌으면 자동으로 붙인 줄만 거둔다. */
    void withdrawCompanion(CurrentUser user, String agentCode, Long bindingId, Set<String> hostIds) {
        attempts.start(() -> {
            attempts.lockOwner(user.id());
            Agent agent = requireOwned(user, agentCode, true);
            bindings.findById(bindingId)
                .filter(binding -> binding.origin() == BindingOrigin.COMPANION && binding.agent().id().equals(agent.id()))
                .filter(binding -> binding.connection().userId().equals(user.id()))
                .filter(binding -> !binding.installInFlight(now()))
                .filter(binding -> !connectionReady(binding.connection())
                    || hostIds.stream().noneMatch(id -> isCompanionHost(user.id(), agent.id(), id, true)))
                .ifPresent(detachments::detachCompanion);
            return null;
        });
    }


    private boolean isCompanionHost(Long userId, Long agentId, String hostId, boolean keepInFlight) {
        return connections.findByUserIdAndConnectorId(userId, hostId)
            .filter(ConnectorBindingService::connectionReady)
            .filter(host -> host.homeAgent().filter(agentId::equals).isPresent())
            .flatMap(host -> bindings.findByAgentIdAndConnectionId(agentId, host.id()))
            .filter(binding -> binding.origin() != BindingOrigin.COMPANION)
            .filter(binding -> binding.desiredEnabled() || keepInFlight && binding.installInFlight(now()))
            .isPresent();
    }


    static boolean connectionReady(ConnectorConnection connection) {
        return connection.status() == ConnectionStatus.READY && connection.valuesStored();
    }


    /**
     * 자동 반영이 실패했을 때 관리자가 누르는 다시 확인이다. 그 에이전트의 주인이 같은 그룹이어야 한다.
     *
     * <p>{@code shownSince} 는 관리자 목록에 보였던 그 바인딩의 재시작 대기 시작 시각이다. 바인딩의 값이 그보다 늦으면 관리자가 본 뒤에
     * 다시 설치된 것이라 거절한다. 두 값이 모두 비었으면 같은 값으로 본다. 재시작 대기 줄은 잠그기 전에 읽은 gateway 기동 시각이 그
     * 대기보다 늦지 않으면 {@code CONNECTOR_RESTART_NOT_DONE} 으로 거절한다. 그 밖이면 설치를 한 번 다시 보내 반영됐는지 본다.
     *
     * <p>반영을 확인한 때만 대기를 푼다. 설치를 다시 보냈는데 configured 나 probe 가 실패하면 {@code PENDING} 과 재시작
     * 대기로 남고, 그 상태를 커밋한 뒤 연결 실패로 끝낸다.
     *
     * <p>붙이기와 같은 차례로 주인의 사용자 행 다음에 에이전트 행을 잠근다. 에이전트 id 와 주인 id 는 트랜잭션 밖에서 읽고,
     * 트랜잭션의 첫 문장이 주인의 사용자 행 잠금이다. MySQL 의 REPEATABLE READ 는 첫 일반 읽기에서 읽기 시점을 정하므로,
     * 잠금 없는 읽기가 먼저 오면 사용자 행 잠금을 기다린 뒤에도 등록이 커밋한 새 재시작 대기 시각을 보지 못한다. 잠근 뒤 주인이
     * 바뀌었으면 {@code AGENT_BUSY} 다. 그다음 지금 주인의 그룹이 관리자와 다르면 {@code AGENT_NOT_FOUND} 다.
     */
    public AgentConnectionView confirmApplied(
        CurrentUser admin, String agentCode, String connectorId, Instant shownSince) {
        if (!admin.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "administrator access is required");
        }
        Agent found = agents.findByCode(agentCode)
            .filter(agent -> !agent.isDeleted())
            .orElseThrow(ConnectorBindingService::agentNotFound);
        Long agentId = found.id();
        Long ownerId = found.ownerUserId();
        if (ownerId == null) {
            // 주인 없는 에이전트에는 바인딩이 없다. 다른 그룹 관리자에게 그 에이전트가 있는지 드러내지 않게 같은 404 로 답한다.
            throw agentNotFound();
        }
        Optional<ConnectorManifest> manifest = connectorManifests.find(connectorId);
        Optional<Instant> startedAt = restarts.readStartedAt();
        Confirmed confirmed = attempts.start(
            () -> confirmLocked(admin, agentId, ownerId, connectorId, shownSince, manifest, startedAt));
        if (confirmed == null) {
            throw new ConnectorOperationFailure();
        }
        Optional<ResyncOutcome> outcome = attempts.execute(confirmed.attempt());
        AgentConnectionView view = currentView(ownerId, agentId, connectorId, confirmed.manifest());
        if (outcome.isPresent() && (outcome.get() != ResyncOutcome.READY || view.status() != BindingStatus.READY)) {
            throw ConnectorErrors.notApplied(outcome.get());
        }
        return view;
    }


    /** 다시 확인의 트랜잭션이다. 트랜잭션 안에서만 부르고, 결과 트랜잭션에서 대조할 설치 입력과 manifest 를 돌려준다. */
    private Confirmed confirmLocked(CurrentUser admin, Long agentId, Long ownerId, String connectorId, Instant shownSince,
        Optional<ConnectorManifest> manifest, Optional<Instant> startedAt) {
        AppUser owner = users.findByIdForUpdate(ownerId).orElse(null);
        Agent agent = agents.findByIdForUpdate(agentId)
            .filter(candidate -> !candidate.isDeleted())
            .orElseThrow(ConnectorBindingService::agentNotFound);
        if (!Objects.equals(agent.ownerUserId(), ownerId)) {
            // 주인을 읽은 뒤 바뀌었다. 잠근 사용자 행이 지금 주인의 것이 아니다.
            throw new ApiException(ErrorCode.AGENT_BUSY, "the agent owner changed while confirming");
        }
        // 그룹은 잠근 뒤의 지금 주인으로 본다. 잠그기 전에 보면 주인이 바뀐 요청도 옛 주인의 그룹으로 거절된다.
        // 다른 그룹의 에이전트는 없는 것으로 답한다. 403 과 404 가 갈리면 다른 그룹의 에이전트 코드가 있는지 드러난다.
        if (owner == null || !owner.groupId().equals(admin.groupId())) {
            throw agentNotFound();
        }
        attempts.lockOwner(ownerId);
        ConnectorConnection connection = connections
            .findByUserIdAndConnectorId(ownerId, connectorId)
            .orElseThrow(ConnectorBindingService::notBound);
        ConnectorBinding binding = bindings.findByAgentIdAndConnectionId(agent.id(), connection.id())
            .orElseThrow(ConnectorBindingService::notBound);
        Instant since = binding.restartRequiredSince();
        if (since != null && (shownSince == null || since.isAfter(shownSince))) {
            throw new ApiException(
                ErrorCode.CONNECTOR_RESTART_AGAIN, "the connection was installed again after the restart");
        }
        restarts.requireRestarted(binding, startedAt);
        attempts.requireNotInstalling(binding, now());
        return new Confirmed(attempts.begin(binding, manifest, true, true, false, now()), manifest.orElse(null));
    }


    /** 에이전트를 지우는 트랜잭션에서 그 에이전트의 바인딩을 모두 뗀다. 떼는 일은 {@link ConnectorDetachments#detachAll} 이 한다. */
    @Override
    @Transactional
    public void detachAll(Agent agent) {
        detachments.detachAll(agent);
        detachedCompanions.deleteByIdAgentId(agent.id());
    }


    /**
     * 값을 바꾼 연결의 바인딩에 다시 보낼 설치를 준비한다. 연결 등록의 시작 트랜잭션 안에서 부른다.
     *
     * <p>값 사본을 쓰는 바인딩은 떠 있는 MCP 프로세스가 옛 값을 쥐고 있으므로 결과 단계에서 재시작 필요를 누적하고 {@code PENDING} 으로 둔다.
     * 값 받기 주소나 중계 주소로 붙은 바인딩은 정의가 그대로라 대시보드가 바뀐 것 없이 답하고, 결과 단계가 그 자리에서 반영을 확인한다.
     *
     * @return 시작 트랜잭션이 커밋할 불변 설치 입력
     */
    public ConnectorBindingAttempt reinstall(ConnectorBinding binding, ConnectorManifest manifest) {
        return attempts.begin(binding, Optional.of(manifest), false, false, true, now());
    }


    List<BoundAgentSummary> boundAgents(ConnectorConnection connection) {
        Instant now = now();
        return bindings.findByConnectionId(connection.id()).stream()
            .map(binding -> BoundAgentSummary.from(
                binding, retries.scheduled(binding, now), now, properties.applyDelay(), properties.cycleIdleMax()))
            .toList();
    }


    /** 연결 서비스가 연결을 끊으면서 바인딩을 뗀다. 떼는 일은 {@link ConnectorDetachments#detachForDisconnect} 가 한다. */
    void detachForDisconnect(CurrentUser user, ConnectorBinding binding) {
        detachments.detachForDisconnect(user, binding);
    }


    /**
     * 설치를 한 번 다시 보내고 그 profile 에 반영됐는지 본다. 쓸 수 있으면 {@code READY}, 아니면 {@code PENDING} 이다.
     *
     * <p>사용자의 연결 확인과 예약 확인({@code afterRestart} 거짓)에서는 재시작 대기인 바인딩과 반영 예정 시각이 아직 오지
     * 않은 바인딩에 설치를 다시 보내지 않는다. 관리자 반영 완료({@code afterRestart} 참)는 재시작이 끝났다고 보고 다시 보낸다. 다만 반영 예정 시각 전에는 관리자 반영 완료도 다시 보내지 않는다.
     * 다시 보낸 설치가 재시작을 요구하면 그 시각으로 대기를 새로 시작하고, {@code reload_pending} 이면 반영 예정 시각을 새로
     * 적는다. 둘 다 {@code PENDING} 으로 돌아간다. 카탈로그에서 빠진 커넥터는 서버를 확인할 수 없어 다시 보내지 않고
     * {@code PENDING} 이다.
     *
     * <p>바인딩은 설치가 켜져 있고 configured 이며 정책 hook 이 켜져 있고 바인딩 방식이며 probe 가 도구를 낼 때 쓸 수 있다.
     * 켜진 내장 도구는 보지 않는다. 그 에이전트의 도구는 주인이 정한다. 바인딩 설치는 바뀐 것이 있을 때만 재시작이 필요하다고
     * 답한다.
     *
     * @return 시작 트랜잭션이 커밋할 불변 설치 입력. 외부 호출과 결과 대조는 {@link #execute}가 한다
     */
    public ConnectorBindingAttempt resync(ConnectorBinding binding, Optional<ConnectorManifest> manifest, boolean afterRestart) {
        return attempts.begin(binding, manifest, true, afterRestart, false, now());
    }


    /** 커밋된 설치 입력을 트랜잭션 밖에서 실행하고 현재 시도에 적용한 결과만 돌려준다. */
    public Optional<ResyncOutcome> execute(ConnectorBindingAttempt attempt) {
        return attempts.execute(attempt);
    }


    /** 연결 등록과 확인도 동일한 시작 트랜잭션을 쓰고, 외부 설치를 부르기 전에 커밋한다. */
    public <T> T start(Supplier<T> preparation) {
        return attempts.start(preparation);
    }


    /** 연결과 설치 시작에서 소유자 잠금과 접근 철회 검사를 공유한다. */
    public AppUser lockOwner(Long ownerId) {
        return attempts.lockOwner(ownerId);
    }


    /** 이 연결을 맡기려고 만든 에이전트를 원래 에이전트로 적는다. 끊었다 다시 연결하면 이 에이전트에 붙인다. */
    void recordHomeAgent(CurrentUser user, String agentCode, String connectorId) {
        attempts.start(() -> {
            attempts.lockOwner(user.id());
            Agent agent = requireOwned(user, agentCode, false);
            connections.findByUserIdAndConnectorId(user.id(), connectorId).ifPresent(connection -> connection.recordHomeAgent(agent.id()));
            return null;
        });
    }


    /** 결과가 버려졌거나 그 사이 떼어진 바인딩도 지금 상태로 응답한다. */
    private AgentConnectionView currentView(Long ownerId, Long agentId, String connectorId, ConnectorManifest manifest) {
        return attempts.start(() -> {
            attempts.lockOwner(ownerId);
            Agent agent = agents.findByIdForUpdate(agentId).filter(candidate -> !candidate.isDeleted())
                .orElseThrow(ConnectorBindingService::agentNotFound);
            if (!Objects.equals(agent.ownerUserId(), ownerId)) {
                throw new ApiException(ErrorCode.AGENT_BUSY, "the agent owner changed while installing");
            }
            ConnectorConnection connection = connections.findByUserIdAndConnectorId(ownerId, connectorId)
                .orElseThrow(ConnectorBindingService::notBound);
            ConnectorBinding binding = bindings.findByAgentIdAndConnectionId(agentId, connection.id()).orElse(null);
            return view(connection, binding, manifest);
        });
    }


    /**
     * 요청자가 주인인 에이전트를 읽는다. {@code AgentLifecycleService} 의 관리 규칙과 같다.
     *
     * <p>남의 에이전트는 없는 에이전트와 같게 {@code AGENT_NOT_FOUND} 다. {@code ADMIN} 은 남의 에이전트도 번호로 찾지만 연결은 다루지
     * 못해 {@code FORBIDDEN} 이다. 남이 주인의 계정을 쓰게 되기 때문이다.
     */
    private Agent requireOwned(CurrentUser user, String code, boolean forUpdate) {
        // 잠금은 기다린다. 지우기가 잠금을 쥐고 있으면 그 커밋을 보고 판정한다. 엔티티를 먼저 읽지
        // 않고 id 로 잠그며 처음 읽어야 기다린 뒤의 값을 본다.
        Optional<Agent> found = forUpdate ? agents.findIdByCode(code).flatMap(agents::findByIdForUpdate) : agents.findByCode(code);
        Agent agent = found.filter(candidate -> !candidate.isDeleted())
            .filter(candidate -> user.isAdmin() || candidate.isReadableBy(user.id()))
            .orElseThrow(ConnectorBindingService::agentNotFound);
        if (!Objects.equals(agent.ownerUserId(), user.id())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "only the owner can manage connections of this agent");
        }
        return agent;
    }


    /** 잠근 채 부르는 곳이 있어 카탈로그를 다시 읽지 않고, 다시 할 예정인지를 받은 선언만으로 정한다. */
    private AgentConnectionView view(
        ConnectorConnection connection, ConnectorBinding binding, ConnectorManifest manifest) {
        Instant now = now();
        boolean retrying = binding != null && retries.scheduled(binding, now, connectorId -> ConnectorAttachRetries.kept(manifest));
        return AgentConnectionView.from(connection, binding, manifest, retrying, now);
    }


    private static ApiException agentNotFound() {
        return new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
    }


    private static ApiException notBound() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "this agent has no such connection");
    }


    private Instant now() {
        return Instant.now(clock);
    }
}
