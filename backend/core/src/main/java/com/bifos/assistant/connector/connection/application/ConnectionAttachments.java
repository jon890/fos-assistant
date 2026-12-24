package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * <p>기본 비서에 없는 연결은 정의 어긋남 점검과 같은 주기로 다시 붙인다. 연속 실패 횟수와 까닭은 이 빈의 필드(JVM 메모리)다. Control Plane
 * 한 대 전제이고, 다시 띄우면 처음부터 센다. 붙이기는 외부 호출이라 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectionAttachments {
    /** 연속 실패가 이 횟수에 이르면 사용자가 「연결 다시 확인」 을 누를 때까지 다시 붙이지 않는다. */
    static final int FAILURE_LIMIT = 3;

    private final SpecialistAgentCreator specialists;
    private final ConnectorBindingService bindingService;
    private final PrimaryAgents primaryAgents;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorManifests manifests;
    private final AppUserRepository users;
    private final SignInRevocation access;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** 사용자와 플러그인마다 붙이기를 한 줄로 세운다. 두 요청이 겹치거나 예약과 겹쳐도 한 번만 붙인다. */
    private final ConcurrentMap<Key, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ConcurrentMap<Key, Failure> failures = new ConcurrentHashMap<>();


    private record Key(Long userId, String connectorId) {
    }

    /** 연속 실패 횟수와 마지막 까닭(오류 코드 이름)이다. */
    private record Failure(int count, String reason) {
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
    public AutoSpecialistResult attachReady(CurrentUser user, String connectorId) {
        Key key = new Key(user.id(), connectorId);
        failures.remove(key);
        if (!ready(key)) {
            return AutoSpecialistResult.skipped(AutoSpecialistResult.NOT_READY);
        }
        final ConnectorManifest manifest;
        try {
            manifest = manifests.find(connectorId).orElseThrow(ConnectorErrors::notFound);
        } catch (ApiException failure) {
            return AutoSpecialistResult.failed(failure.code().name());
        }
        return manifest.needsShell() ? specialists.createIfUnbound(user, connectorId)
            : primaryAgents.of(user).map(primary -> attach(user, primary, manifest))
                .orElseGet(() -> AutoSpecialistResult.failed(ErrorCode.AGENT_NOT_FOUND.name()));
    }


    /** 다시 붙이기를 멈춘 연결이면 마지막 까닭을 담은 실패다. 연결 화면이 보인다. */
    public Optional<AutoSpecialistResult> stopped(CurrentUser user, String connectorId) {
        return Optional.ofNullable(failures.get(new Key(user.id(), connectorId)))
            .filter(failure -> failure.count() >= FAILURE_LIMIT)
            .map(failure -> AutoSpecialistResult.failed(failure.reason()));
    }


    /** 서버가 기본 비서에 붙여 두는 플러그인인가. 카탈로그에서 빠진 플러그인은 다시 붙이지 않으므로 거짓이다. */
    public boolean keptOnPrimary(String connectorId) {
        return manifests.find(connectorId).filter(manifest -> !manifest.needsShell()).isPresent();
    }


    /** 정의 어긋남 점검과 같은 주기다. 검사에서는 {@code -} 로 끄고 본체를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.binding.drift-cron}")
    public void runScheduled() {
        retryMissing();
    }


    /**
     * 준비됐는데 기본 비서에 없는 연결을 한 번씩 다시 붙인다. 카탈로그를 읽지 못한 주기는 세지 않고 건너뛴다. 접근이 철회됐거나 기본 비서가 없는
     * 사용자도 건너뛴다. 한 연결의 실패는 다음 연결을 막지 않는다.
     *
     * @return 이번에 붙인 연결 수
     */
    public int retryMissing() {
        List<Key> ready = transactions.execute(status -> connections.findByStatus(ConnectionStatus.READY).stream()
            .filter(ConnectorConnection::valuesStored)
            .map(connection -> new Key(connection.userId(), connection.connectorId()))
            .toList());
        if (ready.isEmpty()) {
            return 0;
        }
        final Map<String, ConnectorManifest> catalog;
        try {
            catalog = manifests.read().stream().collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, second) -> first));
        } catch (ApiException unavailable) {
            return 0;
        }
        int attached = 0;
        for (Key key : ready) {
            ConnectorManifest manifest = catalog.get(key.connectorId());
            Failure failure = failures.get(key);
            if (manifest == null || manifest.needsShell() || failure != null && failure.count() >= FAILURE_LIMIT) {
                continue;
            }
            try {
                if (retry(key, manifest)) {
                    attached++;
                }
            } catch (RuntimeException ex) {
                ConnectorBindingInstalls.warn("attach-retry", key.connectorId(), ex);
            }
        }
        return attached;
    }


    private boolean retry(Key key, ConnectorManifest manifest) {
        AppUser owner = users.findById(key.userId()).orElse(null);
        if (owner == null || access.revoked(owner.email())) {
            return false;
        }
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        return primaryAgents.of(user)
            .map(primary -> attach(user, primary, manifest).status() == AutoSpecialistResult.Status.ATTACHED)
            .orElse(false);
    }


    /** 기본 비서에 붙인다. 자리는 잠금 안에서 읽는다. 연결이 그사이 끊겼는지는 {@link ConnectorBindingService#bind} 가 다시 본다. */
    private AutoSpecialistResult attach(CurrentUser user, Agent primary, ConnectorManifest manifest) {
        Key key = new Key(user.id(), manifest.id());
        ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
        lock.lock();
        try {
            Place place = place(key, primary.id(), manifest.singleBinding());
            if (place == Place.NOT_READY) {
                return AutoSpecialistResult.skipped(AutoSpecialistResult.NOT_READY);
            }
            if (place == Place.ATTACHED || place == Place.ELSEWHERE) {
                failures.remove(key);
                return AutoSpecialistResult.skipped(AutoSpecialistResult.ALREADY_BOUND);
            }
            if (place == Place.STALLED) {
                if (bindingService.resumeInstall(user, primary.code(), manifest).orElse(null) == ResyncOutcome.CALL_FAILED) {
                    return failed(key, ErrorCode.CONNECTOR_OPERATION_FAILED);
                }
            } else {
                bindingService.bind(user, primary.code(), manifest.id());
            }
            failures.remove(key);
            return AutoSpecialistResult.attached(primary.code(), primary.name());
        } catch (ApiException failure) {
            return switch (failure.code()) {
                // 자리를 읽은 뒤 사용자가 연결을 끊었거나 다른 에이전트에 붙였다. 실패가 아니다.
                case CONNECTOR_NOT_CONNECTED -> AutoSpecialistResult.skipped(AutoSpecialistResult.NOT_READY);
                case CONNECTOR_SINGLE_BINDING -> AutoSpecialistResult.skipped(AutoSpecialistResult.ALREADY_BOUND);
                case CONNECTOR_UNAVAILABLE -> AutoSpecialistResult.failed(failure.code().name());
                default -> failed(key, failure.code());
            };
        } catch (RuntimeException failure) {
            ConnectorBindingInstalls.warn("attach", manifest.id(), failure);
            return failed(key, ErrorCode.CONNECTOR_OPERATION_FAILED);
        } finally {
            lock.unlock();
        }
    }


    private AutoSpecialistResult failed(Key key, ErrorCode code) {
        Failure failure = failures.merge(key, new Failure(1, code.name()), (before, next) -> new Failure(before.count() + 1, next.reason()));
        log.warn("연결을 기본 비서에 붙이지 못했다 connector={} code={} count={}", key.connectorId(), code, failure.count());
        return AutoSpecialistResult.failed(code.name());
    }


    private boolean ready(Key key) {
        return Boolean.TRUE.equals(transactions.execute(status -> readyConnection(key).isPresent()));
    }


    private Optional<ConnectorConnection> readyConnection(Key key) {
        return connections.findByUserIdAndConnectorId(key.userId(), key.connectorId())
            .filter(found -> found.status() == ConnectionStatus.READY && found.valuesStored());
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
