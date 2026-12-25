package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.connector.connection.application.dto.AttachFailure;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 저절로 붙이기의 연속 실패를 세고, 첫 설치가 실패한 바인딩을 서버가 스스로 다시 할 예정인지 정한다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>사용자 응답, 관리자 응답, {@code connector_list}, 관리자 알림이 모두 {@link #scheduled} 하나로 정한다. 다시 붙이는 일은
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
    private record Key(Long userId, String connectorId) {
    }


    /**
     * 첫 설치가 실패해 남은 이 바인딩에 서버가 설치를 다시 보낼 예정인가. {@link ConnectionAttachments#retryMissing} 이 다음 주기에 맡는
     * 줄, 곧 주인의 기본 비서에 붙은 보통 플러그인이고 연속 실패가 상한 전일 때 참이다. 부르는 쪽의 트랜잭션 안에서 부른다.
     *
     * <p>카탈로그를 읽지 못한 주기는 실패로 세지 않고 다음 주기로 넘기므로, 읽지 못했으면 다시 할 예정으로 본다.
     */
    public boolean scheduled(ConnectorBinding binding, Instant now) {
        if (!binding.installStalled(now)) {
            return false;
        }
        ConnectorConnection connection = binding.connection();
        return connection.status() == ConnectionStatus.READY && connection.valuesStored()
            && stopped(connection.userId(), connection.connectorId()).isEmpty()
            && primaryAgents.ownersPrimaryIds(List.of(binding.agent())).contains(binding.agent().id())
            && users.findById(connection.userId()).filter(owner -> !access.revoked(owner.email())).isPresent()
            && keptOnPrimary(connection.connectorId());
    }


    /** 상한까지 실패해 멈춘 기록이다. 없거나 아직 더 붙여 볼 연결이면 빈 값이다. */
    Optional<AttachFailure> stopped(Long userId, String connectorId) {
        return Optional.ofNullable(failures.get(new Key(userId, connectorId))).filter(failure -> failure.count() >= FAILURE_LIMIT);
    }


    /** 연속 실패를 하나 더 센다. */
    AttachFailure failed(Long userId, String connectorId, String reason, boolean anyAgent) {
        return failures.merge(new Key(userId, connectorId), new AttachFailure(1, reason, anyAgent),
            (before, next) -> new AttachFailure(before.count() + 1, next.reason(), next.anyAgent()));
    }


    /** 예약이 다시 붙이지 않는 실패다. 바로 멈춘 것으로 적는다. */
    void stop(Long userId, String connectorId, String reason) {
        failures.put(new Key(userId, connectorId), new AttachFailure(FAILURE_LIMIT, reason, true));
    }


    void forget(Long userId, String connectorId) {
        failures.remove(new Key(userId, connectorId));
    }


    /** 그 기록이 그대로일 때만 지운다. 그사이 새로 센 실패는 남긴다. */
    void forget(Long userId, String connectorId, AttachFailure seen) {
        failures.remove(new Key(userId, connectorId), seen);
    }


    private boolean keptOnPrimary(String connectorId) {
        final Optional<ConnectorManifest> manifest;
        try {
            manifest = catalog.find(connectorId);
        } catch (RuntimeException unavailable) {
            return true;
        }
        return manifest.filter(found -> !found.needsShell()).isPresent();
    }
}
