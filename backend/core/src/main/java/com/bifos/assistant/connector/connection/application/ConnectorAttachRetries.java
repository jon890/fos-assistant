package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.connector.connection.application.dto.AttachFailure;
import com.bifos.assistant.connector.connection.application.dto.AttachTarget;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 저절로 붙이기의 연속 실패를 세고, 첫 설치가 실패한 바인딩을 서버가 스스로 다시 할 예정인지 정한다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>동반 연결의 실패는 담당 에이전트별로 세므로 기본 비서에 붙이는 시도나 다른 담당의 시도에 영향을 주지 않는다.
 *
 * <p>사용자 응답, 관리자 응답, {@code connector_list}, 관리자 알림이 모두 {@code scheduled} 하나로 정한다. 다시 붙이는 일은
 * {@link ConnectionAttachments} 가 하고, 이 빈은 그 기록만 갖는다. 바인딩 서비스가 {@link ConnectionAttachments} 를 거꾸로 부르지 않게
 * 나눴다. 기록은 JVM 메모리다. Control Plane 한 대 전제이고, 다시 띄우면 처음부터 센다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorAttachRetries {
    /** 연속 실패가 이 횟수에 이르면 사용자가 「연결 다시 확인」 을 누를 때까지 다시 붙이지 않는다. */
    static final int FAILURE_LIMIT = 3;

    private final PrimaryAgents primaryAgents;
    private final ConnectorCatalogCache catalog;
    private final AppUserRepository users;
    private final SignInRevocation access;
    private final ConcurrentMap<Key, AttachFailure> failures = new ConcurrentHashMap<>();


    /** 한 사용자는 플러그인마다 연결이 하나다. */
    private record Key(Long userId, String connectorId, Long companionAgentId) {

        private Key(Long userId, String connectorId) {
            this(userId, connectorId, null);
        }
    }


    /**
     * 첫 설치에 실패한 바인딩을 예약에서 재시도하는가. 기본 비서의 줄은 {@link #target} 의 조건과 실패 상한을 보고, 담당 비서의
     * 동반 연결은 연결 준비 상태와 담당 비서별 실패 상한을 본다. 카탈로그를 새로 읽을 수 있어 사용자나 에이전트를 잠근 채 부르지 않는다.
     */
    public boolean scheduled(ConnectorBinding binding, Instant now) {
        return scheduled(binding, now, connectorId -> keptConnectors().test(connectorId));
    }


    /**
     * 카탈로그를 먼저 읽어 둔 곳이 잠금 안에서 부르는 {@link #scheduled(ConnectorBinding, Instant)} 다.
     *
     * @param kept 서버가 기본 비서에 붙여 두는 플러그인인가. {@link #keptConnectors} 나 {@link #kept} 로 만든다
     */
    boolean scheduled(ConnectorBinding binding, Instant now, Predicate<String> kept) {
        ConnectorConnection connection = binding.connection();
        if (!binding.installStalled(now)) {
            return false;
        }
        if (binding.origin() == BindingOrigin.COMPANION) {
            return ConnectorBindingService.connectionReady(connection)
                && !companionStopped(connection.userId(), connection.connectorId(), binding.agent().id())
                && activeOwner(connection.userId()).isPresent();
        }
        return stopped(connection.userId(), connection.connectorId()).isEmpty()
            && target(connection, kept).filter(target -> target.primary().id().equals(binding.agent().id())).isPresent();
    }


    /**
     * 서버가 이 연결을 저절로 붙이고 다시 붙일 자리다. 다시 붙이는 예약과 {@link #scheduled} 가 함께 쓴다. 준비된 연결이고, 기본 비서에 붙여
     * 두는 플러그인이고, 주인의 접근이 철회되지 않았고, 기본 비서가 있을 때만 있다.
     */
    Optional<AttachTarget> target(ConnectorConnection connection, Predicate<String> kept) {
        if (connection.status() != ConnectionStatus.READY || !connection.valuesStored() || !kept.test(connection.connectorId())) {
            return Optional.empty();
        }
        return activeOwner(connection.userId())
            .flatMap(user -> primaryAgents.of(user).map(primary -> new AttachTarget(user, primary)));
    }


    Optional<CurrentUser> activeOwner(Long userId) {
        return users.findById(userId)
            .filter(owner -> !access.revoked(owner.email()))
            .map(owner -> new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role()));
    }


    /** 서버가 기본 비서에 붙여 두는 플러그인인가. 카탈로그에서 빠졌거나(null) 독립 기능이면 거짓이다. */
    static boolean kept(ConnectorManifest manifest) {
        return manifest != null && !manifest.needsShell();
    }


    /**
     * 카탈로그를 지금 한 번 읽어, 잠금 안에서 외부 호출 없이 물을 수 있는 {@link #kept} 로 만든다. 카탈로그를 읽지 못한 주기는 실패로 세지
     * 않고 다음 주기로 넘기므로, 읽지 못했으면 늘 참이다.
     */
    Predicate<String> keptConnectors() {
        try {
            return catalog.manifests().stream().filter(ConnectorAttachRetries::kept).map(ConnectorManifest::id)
                .collect(Collectors.toUnmodifiableSet())::contains;
        } catch (RuntimeException unavailable) {
            return connectorId -> true;
        }
    }


    /** 상한까지 실패해 멈춘 기록이다. 없거나 아직 더 붙여 볼 연결이면 빈 값이다. */
    Optional<AttachFailure> stopped(Long userId, String connectorId) {
        return stopped(new Key(userId, connectorId));
    }


    private Optional<AttachFailure> stopped(Key key) {
        return Optional.ofNullable(failures.get(key)).filter(failure -> failure.count() >= FAILURE_LIMIT);
    }


    boolean companionStopped(Long userId, String connectorId, Long agentId) {
        return stopped(new Key(userId, connectorId, agentId)).isPresent();
    }


    /** 붙이지 못해 서버가 더 시도하지 않기로 한 연결인가. 다시 띄우면 기록이 없어 거짓이다. 부르는 쪽이 붙은 줄이 없는지 먼저 본다. */
    public boolean gaveUp(Long userId, String connectorId) {
        return stopped(userId, connectorId).isPresent();
    }


    /** 연속 실패를 하나 더 센다. */
    AttachFailure failed(Long userId, String connectorId, String reason, boolean anyAgent) {
        return failed(new Key(userId, connectorId), reason, anyAgent);
    }


    AttachFailure failedCompanion(Long userId, String connectorId, Long agentId, String reason) {
        return failed(new Key(userId, connectorId, agentId), reason, false);
    }


    private AttachFailure failed(Key key, String reason, boolean anyAgent) {
        return failures.merge(key, new AttachFailure(1, reason, anyAgent),
            (before, next) -> new AttachFailure(before.count() + 1, next.reason(), next.anyAgent()));
    }


    /** 예약이 다시 붙이지 않는 실패다. 바로 멈춘 것으로 적는다. */
    void stop(Long userId, String connectorId, String reason) {
        failures.put(new Key(userId, connectorId), new AttachFailure(FAILURE_LIMIT, reason, true));
    }


    void forget(Long userId, String connectorId) {
        failures.remove(new Key(userId, connectorId));
    }


    void forgetCompanion(Long userId, String connectorId, Long agentId) {
        failures.remove(new Key(userId, connectorId, agentId));
    }


    /** 사용자가 연결을 다시 확인하면 그 연결의 담당별 실패도 비운다. */
    void forgetCompanions(Long userId, String connectorId) {
        failures.keySet().removeIf(key -> key.companionAgentId() != null
            && key.userId().equals(userId) && key.connectorId().equals(connectorId));
    }


    /** 그 기록이 그대로일 때만 지운다. 그사이 새로 센 실패는 남긴다. */
    void forget(Long userId, String connectorId, AttachFailure seen) {
        failures.remove(new Key(userId, connectorId), seen);
    }
}
