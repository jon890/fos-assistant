package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorBindingInstalls;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.secret.application.dto.SecretMigrationCounts;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
 *
 * <p>단추 연결은 refresh token 도 OAuth 파일에서 암호문의 {@code oauth} 칸으로 옮긴다(설계 「PR2 단추 연결」). 옮기는 동안 그 연결의 토큰 갱신
 * 잠금을 쥐어 파일 갈래 갱신이 값을 바꾸지 않게 한다.
 *
 * <p>칸 있는 원격 플러그인 연결은 {@link ConnectorRemoteMigration} 이 마지막 목록을 먼저 쓰고 원격 바인딩을 중계 정의로 바꾼다. 사본으로 붙어
 * 암호문은 있고 {@code vault_stored} 가 거짓인 원격 연결도 마지막 목록이 비었으면 다시 뽑는다(설계 「배포 때 옮기기」). 기동 때는 대상이 없어도 수를
 * 남겨 운영이 남은 대상 0 을 확인하게 한다.
 */
@Slf4j
@Component
public class ConnectorSecretMigration {
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorBindingService bindingService;
    private final ConnectorSecretStore secrets;
    private final ConnectorBindingInstalls installs;
    private final ConnectorRemoteMigration remote;
    private final HermesConnectorSecretsClient dashboard;
    private final HermesConnectorClient connector;
    private final ConnectionOAuth oauth;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();

    /** 옮기는 사이 바인딩이 붙으면 정의 바꾸기를 다시 하는 최대 횟수다. 넘으면 다음 주기에 다시 한다. */
    private static final int PURGE_ROUNDS = 3;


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
        ConnectorRemoteMigration remote,
        HermesConnectorSecretsClient dashboard,
        HermesConnectorClient connector,
        ConnectionOAuth oauth,
        PlatformTransactionManager transactionManager,
        Clock clock) {
        this.connections = connections;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.secrets = secrets;
        this.installs = installs;
        this.remote = remote;
        this.dashboard = dashboard;
        this.connector = connector;
        this.oauth = oauth;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }


    /** 기동 뒤 한 번 돈다. 대상이 없어도 수를 남긴다. 운영이 이 줄로 남은 대상 0 을 확인한다. */
    @EventListener(ApplicationReadyEvent.class)
    public void runAtStartup() {
        run(true);
    }


    /** 예약 주기다. 대상이 있을 때만 수를 남긴다. */
    @Scheduled(cron = "${assistant.connector.secrets.migrate-cron}")
    public void runScheduled() {
        run(false);
    }


    private void run(boolean alwaysLog) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            runOnce(alwaysLog);
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기 주기를 끝내지 못했다: {}", ex.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }


    /** 한 주기를 돈다. 대상이 없으면 로그를 남기지 않는다. */
    public SecretMigrationCounts runOnce() {
        return runOnce(false);
    }


    /**
     * 한 주기를 돈다. 후보는 지금 후보 조회(Hermes 쪽 값이 남았거나 암호문 없음)와 마지막 목록이 빈 연결 조회를 합친 것이다. 뒤 조회는 로컬 연결도
     * 담아 카탈로그가 칸 있는 원격으로 내는 플러그인만 대상으로 고른다. 카탈로그에 없는 연결은 앞 조회에서 온 것만 "카탈로그 없음" 으로 센다. 뒤 조회만
     * 의 연결은 원격인지 알 수 없어 세지 않는다.
     *
     * @param alwaysLog 참이면 대상이 없어도 수를 남긴다
     */
    SecretMigrationCounts runOnce(boolean alwaysLog) {
        List<Long> stored = transactions.execute(status -> connections.findMigrationCandidates(ConnectionStatus.DISCONNECTED));
        List<Long> unrelayed = transactions.execute(status -> connections.findRelayCandidates(ConnectionStatus.DISCONNECTED));
        Set<Long> first = stored == null ? Set.of() : new LinkedHashSet<>(stored);
        Set<Long> candidates = new TreeSet<>(first);
        if (unrelayed != null) {
            candidates.addAll(unrelayed);
        }
        if (candidates.isEmpty()) {
            return report(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0), alwaysLog, false);
        }
        final Map<String, ConnectorManifest> manifests;
        try {
            manifests = ConnectorManifests.read(connector).stream()
                .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (left, right) -> left));
        } catch (RuntimeException ex) {
            log.warn("연결 값 옮기기: 카탈로그를 읽지 못해 건너뛴다: {}", ex.getClass().getSimpleName());
            // 뒤 조회만의 연결은 대상인지 알 수 없어 앞 조회의 수만 남은 대상으로 세고, 후보 모두를 건너뜀으로 센다. 남음이 0 이어도
            // 대상을 세지 못한 주기라 줄에 그 표시를 넣는다. 운영이 이 줄을 남은 대상 0 으로 읽지 않게 하려는 것이다.
            return report(new SecretMigrationCounts(0, 0, 0, first.size(), candidates.size(), 0, 0, 0), true, true);
        }
        int[] counts = new int[Outcome.values().length];
        int[] files = new int[2];
        int targets = 0;
        int catalogMissing = 0;
        for (Long id : candidates) {
            Optional<ConnectorConnection> found = transactions.execute(status -> connections.findById(id));
            if (found == null || found.isEmpty()) {
                continue;
            }
            ConnectorManifest manifest = manifests.get(found.get().connectorId());
            boolean storedCandidate = first.contains(id);
            if (manifest == null) {
                // 카탈로그에서 빠진 플러그인이다. Hermes 쪽 값이 남았을 수 있어 PR3c 앞 확인에서 빠지지 않게 따로 센다.
                catalogMissing += storedCandidate ? 1 : 0;
                continue;
            }
            // 칸 없는 플러그인도 대상이다. 보관 파일 정의는 PR2 실행기가 띄우지 않아 중계 정의로 바꿔야 한다.
            // 마지막 목록만 빈 연결은 칸 있는 원격 플러그인일 때만 대상이다. 로컬과 칸 없는 원격은 중계로 바꾸지 않는다.
            if (!storedCandidate && !manifest.relayed()) {
                continue;
            }
            targets++;
            // 로컬인지 원격인지 알려 주지 않는 옛 대시보드면 정의를 바꿀 수 없어 옮기지 않는다.
            ConnectorConnection connection = found.get();
            Outcome outcome = !manifest.transportKnown() ? Outcome.SKIPPED
                : connection.fields().auth().usesOAuth()
                    ? oauth.underRefreshLock(connection.id(), () -> migrate(connection, manifest, files))
                    : migrate(connection, manifest, files);
            counts[outcome.ordinal()]++;
        }
        int done = counts[Outcome.MOVED.ordinal()] + counts[Outcome.ALREADY.ordinal()];
        return report(new SecretMigrationCounts(counts[Outcome.MOVED.ordinal()], counts[Outcome.ALREADY.ordinal()],
            counts[Outcome.MISMATCH.ordinal()], targets - done, counts[Outcome.SKIPPED.ordinal()], catalogMissing, files[0], files[1]),
            alwaysLog, false);
    }


    /**
     * 수를 남긴다. 대상도 카탈로그 없음도 없으면 {@code alwaysLog} 일 때만 남긴다. 플러그인 id 와 값은 쓰지 않는다.
     *
     * @param catalogUnreadable 카탈로그를 읽지 못해 대상을 세지 못했다. 줄 끝에 그 표시를 붙인다
     */
    private static SecretMigrationCounts report(SecretMigrationCounts result, boolean alwaysLog, boolean catalogUnreadable) {
        boolean empty = result.moved() + result.already() + result.remaining() + result.catalogMissing() == 0;
        if (empty && !alwaysLog) {
            return result;
        }
        log.info("연결 값 옮기기: 옮김 {}, 이미 옮김 {}, 대조 실패 {}, 남음 {}, 건너뜀 {}, 카탈로그 없음 {}, 지운 파일 {}, 정의 바꿈 {}{}",
            result.moved(), result.already(), result.mismatch(), result.remaining(), result.skipped(), result.catalogMissing(),
            result.purged(), result.redefined(), catalogUnreadable ? ", 카탈로그 못 읽음" : "");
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
        List<String> profiles = transactions.execute(status -> profiles(connection.id()));
        final Exported exported;
        try {
            // 칸도 단추 연결도 없는 플러그인은 받을 값이 없다. 등록과 같이 빈 값을 감싼다.
            exported = manifest.holdsValues() ? dashboard.export(connection.vault(), manifest.id(), profiles) : null;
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
        // 옮기는 사이 붙은 바인딩은 처음 목록에 없어 보관 파일 방식으로 설치됐다. 완료 전에 다시 읽어 그 profile 까지 정의를 바꾼다.
        // 암호문이 이미 있었으면 앞 주기의 purge 가 정의를 바꾼 뒤 응답만 잃었을 수 있다. 그 답은 믿지 않고 모두 재시작 대기로 둔다.
        boolean uncertain = sealed.get() == Outcome.ALREADY;
        // 칸 있는 원격 연결은 중계가 답할 마지막 목록을 먼저 쓴다. 받지 못하면 옛 정의와 사본으로 둔 채 다음 주기에 다시 한다.
        if (manifest.relayed() && !remote.prepare(connection.id(), connection.userId(), manifest)) {
            return Outcome.SKIPPED;
        }
        List<String> covered = profiles;
        for (int round = 0; round < PURGE_ROUNDS; round++) {
            if (!purge(connection, manifest, covered, files, uncertain)) {
                return Outcome.SKIPPED;
            }
            List<String> purged = covered;
            List<String> current = transactions.execute(status -> finish(connection.id(), connection.userId(), manifest, purged));
            if (current == null || current.isEmpty()) {
                return sealed.get();
            }
            covered = current;
        }
        log.warn("연결 값 옮기기: {} 에 바인딩이 계속 붙어 다음 주기에 다시 한다", manifest.id());
        return Outcome.SKIPPED;
    }


    /**
     * 주인 행을 잠그고 값을 감싸 쓴 뒤 다시 풀어 대조한다. 대조가 틀리면 되돌린다.
     *
     * <p>단추 연결은 refresh token 도 함께 옮긴다. 암호문이 이미 있는데 {@code oauth} 칸이 없으면(칸 값만 옮긴 PR1 의 연결) 값은 그대로 두고
     * OAuth 파일의 refresh token 만 더해 쓴다. 이번 주기에 쓴 것이라 {@link Outcome#MOVED} 다. refresh token 을 찾을 곳이 없으면 그 연결은
     * 쓸 수 없어 {@link Outcome#MISMATCH} 다.
     *
     * @return 감싸 썼으면 {@link Outcome#MOVED}, 이번 주기에 쓸 것 없이 암호문이 이미 있으면 {@link Outcome#ALREADY}, 옮길 값이 없거나 대조가
     * 틀리면 {@link Outcome#MISMATCH}. 그 사이 해제됐으면 빈 값이다
     * @param exported 대시보드가 내준 값. 칸도 단추 연결도 없는 플러그인은 받지 않아 null 이고 빈 값을 감싼다
     */
    private Optional<Outcome> seal(long connectionId, long userId, Exported exported) {
        bindingService.lockOwner(userId);
        Optional<ConnectorConnection> current = connections.findById(connectionId)
            .filter(found -> found.status() != ConnectionStatus.DISCONNECTED);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        if (exported == null) {
            return Optional.of(secrets.openSecrets(current.get()).isPresent() ? Outcome.ALREADY
                : write(current.get(), new ConnectionSecrets(Map.of(), null)));
        }
        boolean button = current.get().fields().auth().usesOAuth();
        OAuthGrant exportedGrant = exported.oauth() == null ? null
            : new OAuthGrant(exported.oauth().provider(), exported.oauth().refreshToken(), exported.oauth().grantedScopes());
        Optional<ConnectionSecrets> existing = secrets.openSecrets(current.get());
        if (existing.isPresent()) {
            // 암호문이 있으면 그것이 원본이다. 확인 도구를 통과한 등록이나 앞 주기의 대조가 쓴 값이다. 받은 값이 다르면 옮기기 전에 다시
            // 등록해 Hermes 쪽 파일이 낡은 것이고, 앞 주기가 파일을 지운 뒤 멈췄으면 받은 값이 없다. 어느 쪽이든 남은 지우기와 정의 바꾸기만 한다.
            if (!button || existing.get().oauth() != null) {
                return Optional.of(Outcome.ALREADY);
            }
            if (exportedGrant == null) {
                return Optional.of(Outcome.MISMATCH);
            }
            return Optional.of(write(current.get(), existing.get().withOAuth(exportedGrant)));
        }
        if (exported.source() != Source.VAULT && exported.source() != Source.ENV) {
            return Optional.of(Outcome.MISMATCH);
        }
        if (button && exportedGrant == null) {
            return Optional.of(Outcome.MISMATCH);
        }
        return Optional.of(write(current.get(), new ConnectionSecrets(exported.values(), button ? exportedGrant : null)));
    }


    /** 감싸 쓰고 같은 트랜잭션에서 다시 풀어 대조한다. 다르면 되돌린다. */
    private Outcome write(ConnectorConnection connection, ConnectionSecrets wanted) {
        secrets.seal(connection, wanted.values(), wanted.oauth());
        ConnectionSecrets reopened = secrets.openSecrets(connection).orElse(null);
        if (reopened == null || !reopened.values().equals(wanted.values()) || !Objects.equals(reopened.oauth(), wanted.oauth())) {
            throw new SealMismatch();
        }
        return Outcome.MOVED;
    }


    /**
     * 대시보드에 Hermes 쪽 값을 지우게 한다. 로컬 플러그인은 정의를 값 받기 정의로, 칸 있는 원격 플러그인은 원격 바인딩을 중계 정의로 바꾸고 남은
     * 보관 파일과 사본을 지운다. 그 밖의 원격 플러그인(칸 없음, 카탈로그가 원격 선언을 내지 않음)은 중계로 바꾸지 않고 대시보드를 부르지 않는다.
     * 보관 파일만 지우던 경로는 대시보드에서 지웠고, 남은 파일은 대시보드 기동 때 세어 알린다(docs/features/platform/user-secret-store/design.md 의
     * 「PR3c 구현 개정」).
     *
     * @param uncertain 앞 주기가 이미 정의를 바꿨을 수 있다. 참이면 답의 {@code restart_required} 와 상관없이 모든 profile 을 재시작
     * 대기로 둔다. 바꾼 정의를 이미 바꾼 것으로 답하는 재시도가 재시작 대기를 빠뜨리지 않게 하려는 것이다
     * @return 지우기를 마쳤는가. 거짓이면 파일이 남아 다음 주기가 다시 한다
     */
    private boolean purge(ConnectorConnection connection, ConnectorManifest manifest, List<String> profiles, int[] files, boolean uncertain) {
        try {
            if (manifest.remote() && !manifest.relayed()) {
                return true;
            }
            final List<Purged> purged;
            if (manifest.relayed()) {
                purged = remote.purge(connection, manifest, profiles);
            } else {
                Optional<String> url = installs.valuesUrl();
                if (url.isEmpty()) {
                    log.warn("연결 값 옮기기: 값 받기 주소 설정이 없어 {} 의 정의를 바꾸지 않는다", manifest.id());
                    return false;
                }
                // refresh token 은 이미 암호문에 있다(단추 연결이면 seal 이 넣었다). 남은 OAuth 파일도 함께 지운다.
                purged = dashboard.purge(connection.vault(), manifest.id(), url.get(), profiles, true);
            }
            files[0]++;
            List<String> restart = uncertain ? profiles : purged.stream().filter(Purged::restartRequired).map(Purged::profile).toList();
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
     *
     * <p>옛 정의에서 남은 자동 반영 실패 표시는 지우고 대기 시각을 지금부터 센다. 재시작 감지와 운영 재시작 작업은 실패 표시가 있는 줄을
     * 빼므로, 표시가 남으면 재시작 뒤에도 아무도 다시 설치하지 않고 사용자 연결 확인도 재시작 대기로만 끝난다.
     */
    private void waitRestart(long connectionId, long userId, List<String> profiles) {
        bindingService.lockOwner(userId);
        Instant now = clock.instant();
        for (ConnectorBinding binding : bindings.findByConnectionId(connectionId)) {
            if (profiles.contains(binding.agent().hermesProfile())) {
                // 대기 전에 보낸 설치와 확인의 응답이 READY 로 이 대기를 지우지 않게 진행 중인 시도를 버린다(rule-68).
                binding.consumeInstall(binding.installAttemptId());
                binding.resumeAfterFailure(now);
                binding.installed(true, now);
                binding.trackWaiting(now);
                bindings.save(binding);
            }
        }
    }


    /**
     * 지우기까지 마쳤다. 옮기기가 둔 "다시 연결 필요" 였으면 표시를 지우고 쓸 수 있는 연결로 돌린다(스펙 DECISION19).
     *
     * <p>주인 행을 잠근 채 바인딩을 다시 읽는다. 바인딩 붙이기도 같은 잠금을 쓰므로, 여기서 완료한 뒤 붙는 바인딩은 값 받기 방식으로 설치된다.
     * 로컬이나 칸 있는 원격 플러그인에 정의를 바꾸지 않은 profile 이 생겼으면 완료하지 않는다. 마지막 목록을 쓰기 전에 붙은 원격 바인딩은 값
     * 사본으로 설치됐기 때문이다. 그 밖의 원격 플러그인은 중계로 바꾸지 않아 다시 볼 것이 없다.
     *
     * @param purged 정의를 바꾼 profile
     * @return 완료했거나 그 사이 해제됐으면 빈 목록, 아니면 정의를 다시 바꿀 지금의 profile 전체
     */
    private List<String> finish(long connectionId, long userId, ConnectorManifest manifest, List<String> purged) {
        bindingService.lockOwner(userId);
        Optional<ConnectorConnection> found = connections.findById(connectionId)
            .filter(current -> current.status() != ConnectionStatus.DISCONNECTED);
        if (found.isEmpty()) {
            return List.of();
        }
        if (!manifest.remote() || manifest.relayed()) {
            List<String> current = profiles(connectionId);
            if (!purged.containsAll(current)) {
                return current;
            }
        }
        ConnectorConnection connection = found.get();
        connection.vaultMigrated();
        if (!connection.fields().auth().usesOAuth() && connection.fields().auth().reconnectRequired()) {
            connection.reconnectResolved();
            connection.ready(clock.instant());
        }
        connections.save(connection);
        return List.of();
    }


    /** 암호문에 단추 연결의 refresh token 이 없는가. 풀지 못하면 표시하지 않는다(그 연결은 값 받기가 이미 막는다). */
    private boolean lacksRefreshToken(ConnectorConnection connection) {
        try {
            return secrets.openSecrets(connection).map(found -> found.oauth() == null).orElse(true);
        } catch (IllegalStateException ex) {
            return false;
        }
    }


    /** 그 연결이 붙은 profile 을 이름 순으로 읽는다. 트랜잭션 안에서 부른다. */
    private List<String> profiles(long connectionId) {
        return bindings.findByConnectionId(connectionId).stream()
            .map(binding -> binding.agent().hermesProfile()).distinct().sorted().toList();
    }


    /**
     * 옮기지 못했다. 다시 연결할 때까지 판정이 그 연결의 호출을 막는다. 파일은 남긴다(스펙 DECISION18).
     *
     * <p>대조와 이 표시 사이에 사용자가 다시 등록했을 수 있다. 같은 잠금 안에서 암호문이 여전히 없거나, 단추 연결인데 refresh token 이 여전히
     * 없을 때만 표시한다. 다시 등록한 연결은 다음 주기가 암호문을 원본으로 보고 남은 파일을 지운다. 단추 연결의 이 표시는 사용자가 단추로 다시
     * 연결해야 풀린다. 갱신 거절의 표시와 같은 칸이라 {@link #finish} 가 풀지 않는다.
     */
    private void markReconnect(long connectionId, long userId) {
        bindingService.lockOwner(userId);
        connections.findById(connectionId)
            .filter(found -> found.status() != ConnectionStatus.DISCONNECTED && !found.fields().auth().reconnectRequired())
            .filter(found -> found.secretsSealed() == null || (found.fields().auth().usesOAuth() && lacksRefreshToken(found)))
            .ifPresent(connection -> {
                connection.reconnectRequired(clock.instant());
                connections.save(connection);
            });
    }
}
