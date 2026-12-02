package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorBindingInstalls;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.secret.application.dto.SecretMigrationCounts;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Exported;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Purged;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Source;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hermes 쪽 보관 파일과 옛 {@code .env} 사본의 연결 값을 암호문 칸으로 옮긴다(docs/features/platform/user-secret-store/design.md 의
 * 「배포 때 옮기기」).
 *
 * <p>기동 뒤 한 번 돌고, 남은 대상이 있으면 다음 주기에 다시 돈다. 연결마다 대시보드에서 값을 받아 주인 행을 잠근 트랜잭션에서 감싸고 다시
 * 풀어 대조한다. 커밋한 뒤에야 대시보드에 지우기와 정의 바꾸기를 시킨다. 옮기지 못한 연결은 "다시 연결 필요" 로 두고 파일은 남긴다. 한 연결의
 * 실패는 다음 연결을 막지 않는다. 로그에는 플러그인 id 와 수만 남긴다.
 */
@Slf4j
@Component
public class ConnectorSecretMigration {
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorBindingService bindingService;
    private final ConnectorSecretStore secrets;
    private final ConnectorBindingInstalls installs;
    private final HermesConnectorSecretsClient dashboard;
    private final HermesConnectorClient connector;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();


    /** 연결 하나의 결과다. */
    private enum Outcome {
        /** 값을 감싸 쓰고 Hermes 쪽을 지웠다. */
        MOVED,
        /** 암호문이 이미 있었고 대조한 뒤 Hermes 쪽을 지웠다. */
        ALREADY,
        /** 값을 옮기지 못해 다시 연결 필요로 두었다. */
        MISMATCH,
        /** 이번 주기에 끝내지 못했다. 다음 주기에 다시 한다. */
        SKIPPED
    }

    /** 감싼 값을 다시 풀어 받은 값과 맞지 않았다. 트랜잭션을 되돌린다. */
    private static final class SealMismatch extends RuntimeException {
        SealMismatch() {
            super("sealed connector values do not match", null, false, false);
        }
    }


    public ConnectorSecretMigration(
        ConnectorConnectionRepository connections,
        ConnectorBindingRepository bindings,
        ConnectorBindingService bindingService,
        ConnectorSecretStore secrets,
        ConnectorBindingInstalls installs,
        HermesConnectorSecretsClient dashboard,
        HermesConnectorClient connector,
        PlatformTransactionManager transactionManager,
        Clock clock) {
        this.connections = connections;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.secrets = secrets;
        this.installs = installs;
        this.dashboard = dashboard;
        this.connector = connector;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }


    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "${assistant.connector.secrets.migrate-cron}")
    public void runScheduled() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기 주기를 끝내지 못했다: {}", ex.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }


    /** 한 주기를 돈다. 대상이 없으면 로그를 남기지 않는다. */
    public SecretMigrationCounts runOnce() {
        List<Long> candidates = transactions.execute(status -> connections.findMigrationCandidates(ConnectionStatus.DISCONNECTED));
        if (candidates == null || candidates.isEmpty()) {
            return new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0);
        }
        final Map<String, ConnectorManifest> manifests;
        try {
            manifests = ConnectorManifests.read(connector).stream()
                .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, second) -> first));
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기: 카탈로그를 읽지 못해 건너뛴다: {}", ex.getClass().getSimpleName());
            return new SecretMigrationCounts(0, 0, 0, candidates.size(), candidates.size(), 0, 0);
        }
        int[] counts = new int[Outcome.values().length];
        int[] files = new int[2];
        int targets = 0;
        for (Long id : candidates) {
            Optional<ConnectorConnection> found = transactions.execute(status -> connections.findById(id));
            ConnectorManifest manifest = found.map(connection -> manifests.get(connection.connectorId())).orElse(null);
            if (manifest == null || !manifest.holdsValues()) {
                continue;
            }
            targets++;
            // 로컬인지 원격인지 알려 주지 않는 옛 대시보드면 정의를 바꿀 수 없어 옮기지 않는다.
            Outcome outcome = manifest.transportKnown() ? migrate(found.get(), manifest, files) : Outcome.SKIPPED;
            counts[outcome.ordinal()]++;
        }
        if (targets == 0) {
            return new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0);
        }
        int done = counts[Outcome.MOVED.ordinal()] + counts[Outcome.ALREADY.ordinal()];
        SecretMigrationCounts result = new SecretMigrationCounts(counts[Outcome.MOVED.ordinal()], counts[Outcome.ALREADY.ordinal()], counts[Outcome.MISMATCH.ordinal()],
            targets - done, counts[Outcome.SKIPPED.ordinal()], files[0], files[1]);
        log.info("연결 값 옮기기: 옮김 {}, 이미 옮김 {}, 대조 실패 {}, 남음 {}, 건너뜀 {}, 지운 파일 {}, 정의 바꿈 {}",
            result.moved(), result.already(), result.mismatch(), result.remaining(), result.skipped(), result.purged(), result.redefined());
        if (result.redefined() > 0) {
            log.warn("연결 값 옮기기가 바인딩 정의를 바꿨다. gateway 재시작이 필요하다");
        }
        return result;
    }


    /**
     * 연결 하나를 옮긴다.
     *
     * @param files 지운 파일 수와 정의를 바꾼 profile 수를 더해 간다
     */
    private Outcome migrate(ConnectorConnection connection, ConnectorManifest manifest, int[] files) {
        List<String> profiles = transactions.execute(status -> bindings.findByConnectionId(connection.id()).stream()
            .map(binding -> binding.agent().hermesProfile()).distinct().sorted().toList());
        final Exported exported;
        try {
            exported = dashboard.export(connection.vault(), manifest.id(), profiles);
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기: {} 의 값을 받지 못해 다음 주기에 다시 한다: {}", manifest.id(), DashboardCallFailed.describe(ex));
            return Outcome.SKIPPED;
        }
        Optional<Outcome> sealed;
        try {
            sealed = transactions.execute(status -> seal(connection.id(), connection.userId(), exported));
        } catch (SealMismatch ex) {
            // 감싼 값을 다시 풀어 받은 값과 맞지 않았다. 트랜잭션이 되돌려져 암호문이 남지 않았다.
            sealed = Optional.of(Outcome.MISMATCH);
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기: {} 의 값을 감싸지 못해 다음 주기에 다시 한다: {}", manifest.id(), ex.getClass().getSimpleName());
            return Outcome.SKIPPED;
        }
        if (sealed == null || sealed.isEmpty()) {
            return Outcome.SKIPPED;
        }
        if (sealed.get() == Outcome.MISMATCH) {
            transactions.executeWithoutResult(status -> markReconnect(connection.id(), connection.userId()));
            return Outcome.MISMATCH;
        }
        if (!purge(connection, manifest, profiles, files)) {
            return Outcome.SKIPPED;
        }
        transactions.executeWithoutResult(status -> finish(connection.id(), connection.userId()));
        return sealed.get();
    }


    /**
     * 주인 행을 잠그고 값을 감싸 쓴 뒤 다시 풀어 대조한다. 대조가 틀리면 되돌린다.
     *
     * @return 감싸 썼으면 {@link Outcome#MOVED}, 이미 있던 암호문과 맞으면 {@link Outcome#ALREADY}, 옮길 값이 없거나 틀리면
     * {@link Outcome#MISMATCH}. 그 사이 해제됐으면 빈 값이다
     */
    private Optional<Outcome> seal(long connectionId, long userId, Exported exported) {
        bindingService.lockOwner(userId);
        Optional<ConnectorConnection> current = connections.findById(connectionId)
            .filter(found -> found.status() != ConnectionStatus.DISCONNECTED);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        Optional<Map<String, String>> existing = secrets.open(current.get());
        boolean carried = exported.source() == Source.VAULT || exported.source() == Source.ENV;
        if (existing.isPresent()) {
            // 앞 주기가 파일을 지운 뒤 멈췄으면 받은 값이 없다. 남은 지우기와 정의 바꾸기만 한다.
            if (exported.source() == Source.NONE || (carried && existing.get().equals(exported.values()))) {
                return Optional.of(Outcome.ALREADY);
            }
            return Optional.of(Outcome.MISMATCH);
        }
        if (!carried) {
            return Optional.of(Outcome.MISMATCH);
        }
        secrets.seal(current.get(), exported.values());
        if (!secrets.open(current.get()).map(exported.values()::equals).orElse(false)) {
            throw new SealMismatch();
        }
        return Optional.of(Outcome.MOVED);
    }


    /**
     * 대시보드에 Hermes 쪽 값을 지우게 한다. 로컬 플러그인은 정의를 중계 정의로 바꾸고 보관 파일과 사본을 지운다. 원격 플러그인은 보관 파일만
     * 지운다. 원격 사본은 PR3 이 중계로 바꿀 때까지 둔다.
     *
     * @return 지우기를 마쳤는가. 거짓이면 파일이 남아 다음 주기가 다시 한다
     */
    private boolean purge(ConnectorConnection connection, ConnectorManifest manifest, List<String> profiles, int[] files) {
        try {
            if (manifest.remote()) {
                files[0] += connector.deleteVault(connection.vault()) ? 1 : 0;
                return true;
            }
            Optional<String> url = installs.valuesUrl();
            if (url.isEmpty()) {
                log.warn("연결 값 옮기기: 값 받기 주소 설정이 없어 {} 의 정의를 바꾸지 않는다", manifest.id());
                return false;
            }
            List<Purged> purged = dashboard.purge(connection.vault(), manifest.id(), url.get(), profiles);
            files[0]++;
            List<String> restart = purged.stream().filter(Purged::restartRequired).map(Purged::profile).toList();
            files[1] += restart.size();
            if (!restart.isEmpty()) {
                transactions.executeWithoutResult(status -> waitRestart(connection.id(), connection.userId(), restart));
            }
            return true;
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기: {} 의 Hermes 쪽 값을 지우지 못해 다음 주기에 다시 한다: {}", manifest.id(), DashboardCallFailed.describe(ex));
            return false;
        }
    }


    /**
     * 정의를 바꾼 바인딩은 지금 재설치와 같이 재시작 대기로 둔다. 재시작 전에는 옛 프로세스가 돌아 표식을 받을 중계가 없다. 판정이 재시작 대기
     * 바인딩의 호출을 막는다(설계 DECISION16).
     */
    private void waitRestart(long connectionId, long userId, List<String> profiles) {
        bindingService.lockOwner(userId);
        Instant now = clock.instant();
        for (ConnectorBinding binding : bindings.findByConnectionId(connectionId)) {
            if (profiles.contains(binding.agent().hermesProfile())) {
                binding.installed(true, now);
                bindings.save(binding);
            }
        }
    }


    /** 지우기까지 마쳤다. 옮기기가 둔 "다시 연결 필요" 였으면 표시를 지우고 쓸 수 있는 연결로 돌린다(스펙 DECISION19). */
    private void finish(long connectionId, long userId) {
        bindingService.lockOwner(userId);
        connections.findById(connectionId).filter(found -> found.status() != ConnectionStatus.DISCONNECTED).ifPresent(connection -> {
            connection.vaultMigrated();
            if (!connection.fields().auth().usesOAuth() && connection.fields().auth().reconnectRequired()) {
                connection.reconnectResolved();
                connection.ready(clock.instant());
            }
            connections.save(connection);
        });
    }


    /** 옮기지 못했다. 다시 연결할 때까지 판정이 그 연결의 호출을 막는다. 파일은 남긴다(스펙 DECISION18). */
    private void markReconnect(long connectionId, long userId) {
        bindingService.lockOwner(userId);
        connections.findById(connectionId)
            .filter(found -> found.status() != ConnectionStatus.DISCONNECTED && !found.fields().auth().reconnectRequired())
            .ifPresent(connection -> {
                connection.reconnectRequired(clock.instant());
                connections.save(connection);
            });
    }
}
