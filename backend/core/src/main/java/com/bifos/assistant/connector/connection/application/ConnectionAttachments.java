package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorErrors;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.AttachFailure;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorCompanion;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashMap;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 준비된 연결을 그 서비스를 쓸 에이전트에 붙인다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>독립 기능 플러그인({@link ConnectorManifest#needsShell()})은 {@link SpecialistAgentCreator} 가 그 기능의 에이전트에 붙이고, 그 밖의
 * 플러그인은 기본 비서에 붙인다. 플러그인 이름은 보지 않는다.
 *
 * <p>기본 비서에 없는 연결은 정의 어긋남 점검과 같은 주기로 다시 붙인다. 연속 실패 횟수와 까닭은
 * {@link ConnectorAttachRetries} 가 갖는다. 붙이기는 외부 호출이라 트랜잭션 밖에서 부른다. 실패 기록은 지난 일이라, 멈췄는지 정할 때는 지금 붙어
 * 있는지를 먼저 본다. 관리자 반영처럼 이 빈을 거치지 않는 길도 연결을 붙인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectionAttachments {
    private final SpecialistAgentCreator specialists;
    private final HomeAgents homeAgents;
    private final ConnectorBindingService bindingService;
    private final PrimaryAgents primaryAgents;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorManifests manifests;
    private final ConnectorAttachRetries retries;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 사용자와 플러그인마다 붙이기를 한 줄로 세운다. 두 요청이 겹치거나 예약과 겹쳐도 한 번만 붙인다. */
    private final ConcurrentMap<Key, ReentrantLock> locks = new ConcurrentHashMap<>();


    private record Key(Long userId, String connectorId) {
    }

    /** 기본 비서에서 본 그 연결의 자리다. */
    private enum Place {
        NOT_READY,
        ATTACHED,
        /** 줄은 있지만 첫 설치 호출이 실패해 멈춰 있다. */
        STALLED,
        /** 하나에만 붙는 연결이 다른 에이전트에 붙어 있다. 떨어지면 다음 주기에 붙인다. */
        ELSEWHERE,
        MISSING
    }


    /**
     * 사용자가 연결하거나 다시 확인한 뒤 붙인다. 앞선 연속 실패를 지우고 처음부터 센다. 실패해도 연결은 그대로이고 예외를 던지지 않는다.
     */
    public ConnectionAttachment attachReady(CurrentUser user, String connectorId) {
        ConnectionAttachment attachment = attachNormally(user, connectorId);
        reconcileCompanions(user);
        return attachment;
    }


    /** 연결 상태가 바뀐 뒤 담당 에이전트의 동반 연결을 맞춘다. 실패한 줄은 예약 점검이 다시 본다. */
    public void reconcileCompanions(CurrentUser user) {
        try {
            reconcileCompanions(user, catalog());
        } catch (RuntimeException failure) {
            log.warn("동반 연결을 맞추지 못했다 error={}", failure.getClass().getSimpleName());
        }
    }


    private ConnectionAttachment attachNormally(CurrentUser user, String connectorId) {
        Key key = new Key(user.id(), connectorId);
        forgetFailures(user, connectorId);
        if (!ready(key)) {
            return ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY);
        }
        final ConnectorManifest manifest;
        try {
            manifest = manifests.find(connectorId).orElseThrow(ConnectorErrors::notFound);
        } catch (ApiException failure) {
            return ConnectionAttachment.failed(failure.code().name());
        }
        if (manifest.needsShell()) {
            ConnectionAttachment result = specialists.createIfUnbound(user, connectorId);
            if (result.status() == ConnectionAttachment.Status.FAILED) {
                // 독립 기능은 예약이 다시 붙이지 않으므로 한 번 실패하면 바로 멈춘 것이다.
                retries.stop(key.userId(), key.connectorId(), result.reason());
            }
            return result;
        }
        return primaryAgents.of(user).map(primary -> attach(user, primary, manifest))
            .orElseGet(() -> ConnectionAttachment.failed(ErrorCode.AGENT_NOT_FOUND.name()));
    }


    /** 연속 실패를 지우고 처음부터 센다. 사용자가 「연결 다시 확인」 을 누르면 확인 결과와 상관없이 먼저 부른다. */
    public void forgetFailures(CurrentUser user, String connectorId) {
        retries.forget(user.id(), connectorId);
        retries.forgetCompanions(user.id(), connectorId);
    }


    /**
     * 다시 붙이기를 멈춘 연결이면 마지막 까닭을 담은 실패다. 연결 화면과 {@code connector_list} 가 보인다. 그사이 관리자 반영이나 다른 길로
     * 붙었으면 실패 기록을 지우고 빈 값을 돌려준다.
     */
    public Optional<ConnectionAttachment> stopped(CurrentUser user, String connectorId) {
        Key key = new Key(user.id(), connectorId);
        AttachFailure failure = retries.stopped(key.userId(), key.connectorId()).orElse(null);
        if (failure == null) {
            return Optional.empty();
        }
        if (attached(user, key, failure.anyAgent())) {
            retries.forget(key.userId(), key.connectorId(), failure);
            return Optional.empty();
        }
        return Optional.of(ConnectionAttachment.failed(failure.reason()));
    }


    /** 사용자가 직접 떼어 독립 기능 연결이 붙은 곳이 없으면 마지막으로 뗀 에이전트다. 서버는 이 연결을 저절로 붙이지 않는다. 부르는 쪽이 붙은 줄이 없는지 먼저 본다. */
    public Optional<Agent> detachedByOwner(CurrentUser user, String connectorId) {
        return specialists.detachedByOwner(user, connectorId);
    }


    /** 서버가 기본 비서에 붙여 두는 플러그인인가. 카탈로그에서 빠진 플러그인은 다시 붙이지 않으므로 거짓이다. */
    public boolean keptOnPrimary(String connectorId) {
        return manifests.find(connectorId).filter(ConnectorAttachRetries::kept).isPresent();
    }


    /** 정의 어긋남 점검과 같은 주기다. 검사에서는 {@code -} 로 끄고 본체를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.binding.drift-cron}")
    public void runScheduled() {
        retryMissing();
    }


    /**
     * 준비됐는데 기본 비서에 없는 연결을 한 번씩 다시 붙인다. 카탈로그를 읽지 못한 주기는 세지 않고 건너뛴다. 접근이 철회됐거나 기본 비서가 없는
     * 사용자도 건너뛴다. 한 연결의 실패는 다음 연결을 막지 않는다. 멈춘 연결에는 설치를 보내지 않고, 그사이 붙었으면 실패 기록만 지운다.
     *
     * @return 이번에 붙인 연결 수
     */
    public int retryMissing() {
        List<ConnectorConnection> ready = connections.findByStatus(ConnectionStatus.READY);
        final Map<String, ConnectorManifest> catalog;
        try {
            catalog = catalog();
        } catch (ApiException unavailable) {
            return 0;
        }
        int attached = 0;
        for (ConnectorConnection connection : ready) {
            ConnectorManifest manifest = catalog.get(connection.connectorId());
            try {
                if (retries.target(connection, connectorId -> ConnectorAttachRetries.kept(manifest))
                    .map(target -> attach(target.user(), target.primary(), manifest))
                    .filter(result -> result.status() == ConnectionAttachment.Status.ATTACHED).isPresent()) {
                    attached++;
                }
            } catch (RuntimeException ex) {
                ConnectorBindingInstalls.warn("attach-retry", connection.connectorId(), ex);
            }
        }
        reconcileCompanions(ready, catalog);
        return attached;
    }


    private void reconcileCompanions(List<ConnectorConnection> ready, Map<String, ConnectorManifest> catalog) {
        Set<Long> owners = new HashSet<>(bindings.findUserIdsByOrigin(BindingOrigin.COMPANION));
        ready.stream().filter(connection -> {
            ConnectorManifest manifest = catalog.get(connection.connectorId());
            return manifest != null && manifest.needsShell() && !manifest.companions().isEmpty();
        }).map(ConnectorConnection::userId).forEach(owners::add);
        for (Long owner : owners) {
            try {
                retries.activeOwner(owner).ifPresent(user -> reconcileCompanions(user, catalog));
            } catch (RuntimeException failure) {
                log.warn("동반 연결을 맞추지 못했다 error={}", failure.getClass().getSimpleName());
            }
        }
    }


    private void reconcileCompanions(CurrentUser user, Map<String, ConnectorManifest> catalog) {
        Map<String, Set<String>> hosts = companionHosts(catalog);
        List<ConnectorBinding> installed = bindings.findByConnectionUserIdAndOrigin(user.id(), BindingOrigin.COMPANION);
        if (hosts.isEmpty() && installed.isEmpty()) {
            return;
        }
        Map<String, ConnectorConnection> ready = connections.findByUserId(user.id()).stream()
            .filter(ConnectorBindingService::connectionReady)
            .collect(Collectors.toMap(ConnectorConnection::connectorId, Function.identity()));
        for (ConnectorBinding binding : installed) {
            String connectorId = binding.connection().connectorId();
            Set<String> hostIds = hosts.getOrDefault(connectorId, Set.of());
            try {
                bindingService.withdrawCompanion(user, binding.agent().code(), binding.id(), hostIds);
            } catch (RuntimeException failure) {
                log.warn("동반 연결을 거두지 못했다 connector={} error={}", connectorId, failure.getClass().getSimpleName());
            }
        }
        for (ConnectorConnection host : ready.values()) {
            ConnectorManifest manifest = catalog.get(host.connectorId());
            if (manifest == null || !manifest.needsShell() || manifest.companions().isEmpty()) {
                continue;
            }
            host.homeAgent().flatMap(id -> homeAgents.attachable(user, id))
                .ifPresent(agent -> attachCompanions(user, host, agent, manifest, ready, hosts));
        }
    }


    private void attachCompanions(
        CurrentUser user, ConnectorConnection host, Agent agent, ConnectorManifest manifest,
        Map<String, ConnectorConnection> ready, Map<String, Set<String>> hosts) {
        Map<Long, ConnectorBinding> onAgent = bindings.findByAgentId(agent.id()).stream()
            .collect(Collectors.toMap(binding -> binding.connection().id(), Function.identity()));
        for (ConnectorCompanion companion : manifest.companions()) {
            ConnectorConnection target = ready.get(companion.id());
            if (target == null || !hosts.containsKey(companion.id())) {
                continue;
            }
            ConnectorBinding current = onAgent.get(target.id());
            if (current != null && (current.origin() != BindingOrigin.COMPANION || !current.installStalled(clock.instant()))) {
                continue;
            }
            attachCompanion(user, agent, companion.id(), host.connectorId());
        }
    }


    /** 같은 연결을 기본 비서에 붙이거나 동반으로 붙이는 요청이 겹쳐도 실패를 한 번씩 센다. */
    private void attachCompanion(CurrentUser user, Agent agent, String connectorId, String hostId) {
        ReentrantLock lock = locks.computeIfAbsent(new Key(user.id(), connectorId), ignored -> new ReentrantLock());
        lock.lock();
        try {
            if (retries.companionStopped(user.id(), connectorId, agent.id())) {
                return;
            }
            bindingService.bindCompanion(user, agent.code(), connectorId, hostId);
            retries.forgetCompanion(user.id(), connectorId, agent.id());
        } catch (ApiException failure) {
            if (failure.code() != ErrorCode.CONNECTOR_NOT_CONNECTED && failure.code() != ErrorCode.AGENT_NOT_FOUND
                && failure.code() != ErrorCode.CONNECTOR_UNAVAILABLE) {
                recordCompanionFailure(user, agent, connectorId, failure.code());
            }
        } catch (RuntimeException failure) {
            ConnectorBindingInstalls.warn("attach-companion", connectorId, failure);
            recordCompanionFailure(user, agent, connectorId, ErrorCode.CONNECTOR_OPERATION_FAILED);
        } finally {
            lock.unlock();
        }
    }


    private void recordCompanionFailure(CurrentUser user, Agent agent, String connectorId, ErrorCode code) {
        AttachFailure failure = retries.failedCompanion(user.id(), connectorId, agent.id(), code.name());
        log.warn("동반 연결을 붙이지 못했다 connector={} code={} count={}", connectorId, code, failure.count());
    }


    private static Map<String, Set<String>> companionHosts(Map<String, ConnectorManifest> catalog) {
        Map<String, Set<String>> hosts = new HashMap<>();
        for (ConnectorManifest host : catalog.values()) {
            if (!host.needsShell()) {
                continue;
            }
            for (ConnectorCompanion companion : host.companions()) {
                ConnectorManifest target = catalog.get(companion.id());
                if (target != null && !target.singleBinding()) {
                    hosts.computeIfAbsent(companion.id(), ignored -> new HashSet<>()).add(host.id());
                }
            }
        }
        return hosts;
    }


    private Map<String, ConnectorManifest> catalog() {
        return manifests.read().stream()
            .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, second) -> first));
    }


    /** 기본 비서에 붙인다. 자리는 잠금 안에서 읽는다. 연결이 그사이 끊겼는지는 {@link ConnectorBindingService#bind} 가 다시 본다. */
    private ConnectionAttachment attach(CurrentUser user, Agent primary, ConnectorManifest manifest) {
        Key key = new Key(user.id(), manifest.id());
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        lock.lock();
        try {
            Place place = place(key, primary.id(), manifest.singleBinding());
            if (place == Place.NOT_READY) {
                return ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY);
            }
            if (place == Place.ATTACHED || place == Place.ELSEWHERE) {
                retries.forget(key.userId(), key.connectorId());
                return ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND);
            }
            Optional<AttachFailure> before = retries.stopped(key.userId(), key.connectorId());
            if (before.isPresent()) {
                return ConnectionAttachment.failed(before.get().reason());
            }
            if (place == Place.STALLED) {
                if (bindingService.resumeInstall(user, primary.code(), manifest).orElse(null) == ResyncOutcome.CALL_FAILED) {
                    return failed(key, ErrorCode.CONNECTOR_OPERATION_FAILED, manifest);
                }
            } else {
                bindingService.bindDefault(user, primary.code(), manifest.id());
            }
            retries.forget(key.userId(), key.connectorId());
            return ConnectionAttachment.attached(primary.code(), primary.name());
        } catch (ApiException failure) {
            return switch (failure.code()) {
                // 자리를 읽은 뒤 사용자가 연결을 끊었거나 다른 에이전트에 붙였다. 실패가 아니다.
                case CONNECTOR_NOT_CONNECTED -> ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY);
                case CONNECTOR_SINGLE_BINDING -> ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND);
                case CONNECTOR_UNAVAILABLE -> ConnectionAttachment.failed(failure.code().name());
                default -> failed(key, failure.code(), manifest);
            };
        } catch (RuntimeException failure) {
            ConnectorBindingInstalls.warn("attach", manifest.id(), failure);
            return failed(key, ErrorCode.CONNECTOR_OPERATION_FAILED, manifest);
        } finally {
            lock.unlock();
        }
    }


    private ConnectionAttachment failed(Key key, ErrorCode code, ConnectorManifest manifest) {
        AttachFailure failure = retries.failed(key.userId(), key.connectorId(), code.name(), manifest.singleBinding());
        log.warn("연결을 기본 비서에 붙이지 못했다 connector={} code={} count={}", key.connectorId(), code, failure.count());
        return ConnectionAttachment.failed(code.name());
    }


    private boolean ready(Key key) {
        return Boolean.TRUE.equals(transactions.execute(status -> readyConnection(key).isPresent()));
    }


    private Optional<ConnectorConnection> readyConnection(Key key) {
        return connections.findByUserIdAndConnectorId(key.userId(), key.connectorId())
            .filter(found -> found.status() == ConnectionStatus.READY && found.valuesStored());
    }


    /** 지금 붙어 있는가. 첫 설치 호출이 실패해 멈춘 줄은 붙은 것으로 보지 않는다. */
    private boolean attached(CurrentUser user, Key key, boolean anyAgent) {
        Long primaryId = primaryAgents.of(user).map(Agent::id).orElse(null);
        return Boolean.TRUE.equals(transactions.execute(status -> readyConnection(key)
            .map(connection -> bindings.findByConnectionId(connection.id()).stream()
                .filter(binding -> anyAgent || binding.agent().id().equals(primaryId))
                .anyMatch(binding -> !binding.installStalled(clock.instant())))
            .orElse(false)));
    }


    private Place place(Key key, Long primaryId, boolean singleBinding) {
        return transactions.execute(status -> readyConnection(key).map(connection -> {
            List<ConnectorBinding> bound = bindings.findByConnectionId(connection.id());
            Optional<ConnectorBinding> own = bound.stream().filter(binding -> binding.agent().id().equals(primaryId)).findFirst();
            if (own.isPresent()) {
                return own.get().installStalled(clock.instant()) ? Place.STALLED : Place.ATTACHED;
            }
            return singleBinding && !bound.isEmpty() ? Place.ELSEWHERE : Place.MISSING;
        }).orElse(Place.NOT_READY));
    }
}
