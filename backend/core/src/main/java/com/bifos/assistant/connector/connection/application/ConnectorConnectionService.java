package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorErrors;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.application.port.ConnectionApprovals;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.infra.RelayToolStore;
import com.bifos.assistant.connector.connection.application.dto.ConnectorToolSummary;
import com.bifos.assistant.connector.connection.application.dto.AdminConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorBindingAttempt;
import com.bifos.assistant.connector.connection.application.dto.ConnectorCompanionSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorFieldSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOAuthSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOption;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorVerified;
import com.bifos.assistant.connector.connection.application.dto.ResyncOutcome;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.ConnectorOAuthFlowConflict;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorFieldOptions;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 커넥터 카탈로그와 사용자별 연결의 등록, 확인, 해제를 맡는다(ADR-20261204 / connector-generic-connection, ADR-20261204 / connector-binding).
 *
 * <p>연결은 사용자와 커넥터마다 하나이고 에이전트를 만들지 않는다. 칸 값의 원본은 연결 줄의 암호문 칸이고({@link ConnectorSecretStore}),
 * 에이전트에는 {@link ConnectorBindingService} 가 바인딩으로 붙인다. 값을 바꾸거나 해제하면 붙은 바인딩마다 그 profile 을 다시 쓰거나 뗀다.
 *
 * <p>서비스의 이름, env 이름, MCP 서버 이름을 갖지 않는다. 모두 대시보드가 내는 manifest 에서 꺼낸다. 카탈로그는 요청마다 다시 읽는다.
 * 운영자가 목록을 바꾸면 바로 반영되어야 하고 호출이 드물기 때문이다. 순서와 실패 처리는 {@code docs/features/connectors/connector/flow.md} 의 「설치와 실패 처리」 가 갖는다.
 */
@Service
public class ConnectorConnectionService {
    private static final String STEP_VAULT = "vault";
    private static final String STEP_DETACH = "detach";

    private final ConnectorConnectionRepository connections;
    private final RelayToolStore relayToolStore;
    private final ConnectorBindingRepository bindings;
    private final AppUserRepository users;
    private final ConnectorBindingService bindingService;
    private final ConnectorManifests connectorManifests;
    private final TransactionTemplate transactions;
    private final ConnectorCallLimiter limiter;
    private final ConnectionApprovals approvals;
    private final ConnectorVerifier verifier;
    private final ConnectionOAuth oauth;
    private final ConnectorSecretStore secrets;
    private final Clock clock;
    private final ConnectorAttachRetries retries;


    /**
     * 연결 확인의 앞 트랜잭션이 본 것이다. 확인 도구를 부를지 정한다.
     * @param vault 확인할 연결의 이름. 값이 암호문 칸에 없거나 해제된 연결이면 null 이고 확인 도구를 부르지 않는다
     * @param oauth 단추 연결이면 참이다. 확인 도구가 토큰 통로 주소를 받는다
     * @param relayTools 확인하기 전의 마지막 목록. 확인하는 사이 중계가 새로 썼는지 대조한다
     */
    private record Prepared(long connectionId, String vault, Instant revision, boolean oauth, String relayTools) {
    }

    /**
     * 트랜잭션 밖에서 확인한 결과다.
     * @param failure 확인하지 못한 까닭. 확인했거나 확인할 값이 없었으면 null
     * @param listed 표준 플러그인이 받은 도구 목록. 아니면 null
     * @param relayTools 칸 있는 원격 플러그인이 받은 마지막 목록. 아니면 null
     */
    private record CheckResult(boolean verified, ApiException failure, ListedTools listed, String relayTools) {
    }

    /** 커밋한 설치 입력과, 커밋한 뒤에 알릴 실패를 담은 연결 확인의 결과다. */
    private record Checked(List<ConnectorBindingAttempt> attempts, ApiException failure) {
    }


    // TransactionTemplate은 주입된 transaction manager로 만들고 시각은 주입된 Clock으로 정한다.
    @Autowired
    public ConnectorConnectionService(
        ConnectorConnectionRepository connections,
        ConnectorBindingRepository bindings,
        AppUserRepository users,
        ConnectorBindingService bindingService,
        ConnectorManifests connectorManifests,
        PlatformTransactionManager transactionManager,
        ConnectorCallLimiter limiter,
        ConnectionApprovals approvals,
        ConnectorVerifier verifier,
        ConnectionOAuth oauth,
        ConnectorSecretStore secrets,
        Clock clock,
        ConnectorAttachRetries retries,
        RelayToolStore relayToolStore) {
        this.connections = connections;
        this.relayToolStore = relayToolStore;
        this.bindings = bindings;
        this.users = users;
        this.bindingService = bindingService;
        this.connectorManifests = connectorManifests;
        this.transactions = new TransactionTemplate(transactionManager);
        this.limiter = limiter;
        this.approvals = approvals;
        this.verifier = verifier;
        this.oauth = oauth;
        this.secrets = secrets;
        this.clock = clock;
        this.retries = retries;
    }


    /**
     * 카탈로그의 커넥터와 그것에 대한 내 상태다. env 이름과 도구 이름은 여기서 빠진다.
     *
     * <p>카탈로그에서 빠졌지만 아직 해제하지 않은 내 연결은 쓸 수 없는 항목으로 뒤에 덧붙인다. 화면이 해제하러 들어갈 길을 남기기 위해서다.
     * 선언을 알 수 없으므로 이름은 커넥터 번호이고 칸은 비어 있다.
     */
    @Transactional(readOnly = true)
    public List<ConnectorSummary> catalog(CurrentUser user) {
        List<ConnectorManifest> manifests = connectorManifests.read();
        Map<String, ConnectorConnection> mine = connections.findByUserId(user.id()).stream()
            .collect(Collectors.toMap(ConnectorConnection::connectorId, connection -> connection));
        // 아래 반복이 mine 에서 항목을 빼므로 함께 쓸 플러그인의 이름과 연결 여부는 먼저 모은다.
        Map<String, String> titles = manifests.stream()
            .collect(Collectors.toMap(ConnectorManifest::id, ConnectorManifest::title));
        Set<String> connected = mine.values().stream()
            .filter(connection -> connection.status() == ConnectionStatus.READY)
            .map(ConnectorConnection::connectorId)
            .collect(Collectors.toSet());
        List<ConnectorSummary> result = new ArrayList<>();
        for (ConnectorManifest manifest : manifests) {
            ConnectorConnection connection = mine.remove(manifest.id());
            result.add(new ConnectorSummary(
                manifest.id(),
                manifest.title(),
                manifest.description(),
                manifest.appearance(),
                manifest.fields().stream().map(ConnectorFieldSummary::from).toList(),
                ConnectorToolSummary.listOf(manifest),
                connection == null ? ConnectionStatus.DISCONNECTED : connection.status(),
                true,
                connection == null ? List.of() : bindingService.boundAgents(connection),
                manifest.schema() == ConnectorToolPolicies.STANDARD_SCHEMA,
                manifest.singleBinding(),
                manifest.ownerBrowser(),
                ConnectorOAuthSummary.from(manifest.oauth(), manifest.oauth() != null && oauth.ready(manifest)),
                manifest.useCases(),
                manifest.startUseCase(),
                manifest.needsShell(),
                companions(manifest, titles, connected)));
        }
        mine.values().stream()
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED)
            .map(connection -> new ConnectorSummary(
                connection.connectorId(),
                connection.connectorId(),
                "",
                ConnectorAppearance.NONE,
                List.of(),
                List.of(),
                connection.status(),
                false,
                bindingService.boundAgents(connection)))
            .forEach(result::add);
        return List.copyOf(result);
    }


    /** 함께 연결하면 좋은 플러그인 가운데 카탈로그에 있는 것이다. 권유일 뿐이라 연결과 붙이기는 이 목록을 읽지 않는다. */
    private static List<ConnectorCompanionSummary> companions(
        ConnectorManifest manifest, Map<String, String> titles, Set<String> connected) {
        return manifest.companions().stream()
            .filter(companion -> titles.containsKey(companion.id()))
            .map(companion -> new ConnectorCompanionSummary(
                companion.id(), titles.get(companion.id()), companion.reason(), connected.contains(companion.id())))
            .toList();
    }


    /** 이미 연결 행이 있으면 카탈로그에서 빠진 커넥터도 읽는다. */
    @Transactional(readOnly = true)
    public ConnectionSnapshot read(CurrentUser user, String connectorId) {
        Optional<ConnectorConnection> connection = connections.findByUserIdAndConnectorId(user.id(), connectorId);
        if (connection.isPresent()) {
            return snapshot(connection.get());
        }
        requireManifest(connectorId);
        return new ConnectionSnapshot(
            connectorId, ConnectionStatus.DISCONNECTED, Map.of(), Map.of(), null, List.of(), 0);
    }


    /** 작성 중인 값으로 선택지 도구를 부른다. 아무것도 저장하지 않으므로 사용자 행을 잠그지 않는다. */
    public List<ConnectorOption> options(
        CurrentUser user, String connectorId, String fieldKey, Map<String, String> values) {
        return limiter.call(user.id(), () -> {
            ConnectorManifest manifest = requireManifest(connectorId);
            ConnectorFieldOptions options = manifest.fields().stream()
                .filter(field -> field.key().equals(fieldKey) && field.options() != null)
                .map(ConnectorField::options)
                .findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "this field has no options"));
            // 고르는 중이라 필수 칸이 아직 비어 있을 수 있다. 채운 칸의 형식만 본다.
            JsonNode result = verifier.option(user.id(), manifest, options.tool(), ConnectorValues.validated(manifest, values, false));
            return ConnectorOption.listFrom(result, options).orElseThrow(ConnectorErrors::unavailable);
        });
    }


    /**
     * 값을 등록하거나 교체한다. 입력 칸이 없는 커넥터는 빈 값을 받는다. 단추로 연결하는 원격 플러그인은 단추로만 연결하므로 거절한다.
     *
     * <p>확인 도구는 DB 트랜잭션 밖에서 먼저 부른다. 확인 도구가 없는 표준 플러그인은 그 자리에서 MCP 도구 목록을 받고, 저장할 때 받은
     * 도구와 읽기 표시를 함께 적는다(ADR-20261101 / plugin-without-assistant-json). 최대 10초가 걸려 그동안 DB 연결을 쥐지 않기 위해서다.
     * 통과한 뒤에만 트랜잭션을 열어 사용자 행을 잠그고 저장한다. 그 사이에 같은 사용자의 다른 요청이 끼어도 잠금 안에서 행을 다시 읽으므로 상태 전이는 순서대로 적용된다.
     *
     * <p>값을 쓰지 못하면 {@code PENDING} 을 커밋한 뒤에 실패를 알린다. 저장 거절은 아무것도 쓰지 않는다. 값을 쓴 뒤에는 연결이 붙은
     * 바인딩마다 설치를 다시 보낸다. 바인딩 하나가 실패해도 연결은 저장하고 그 바인딩만 {@code PENDING} 이다. 이 메서드에 {@code @Transactional} 을
     * 붙이지 않는다. 붙이면 확인 호출이 트랜잭션 안으로 들어간다.
     */
    public ConnectionSnapshot register(CurrentUser user, String connectorId, Map<String, String> values) {
        return limiter.call(user.id(), () -> {
            ConnectorManifest manifest = requireManifest(connectorId);
            if (manifest.remoteOAuth()) {
                // 토큰을 직접 넣을 칸이 없다. 빈 값으로 등록하면 부를 수 없는 연결이 생긴다.
                throw ConnectorErrors.invalid();
            }
            Map<String, String> accepted = ConnectorValues.validated(manifest, values, true);
            // 저장할 수 없으면 확인 도구를 부르기 전에 끝낸다. 아무것도 쓰지 않는다(스펙 REQ2).
            secrets.requireAvailable();
            String before = connections.findByUserIdAndConnectorId(user.id(), connectorId).map(ConnectorConnection::relayTools).orElse(null);
            ListedTools listed = verifier.values(user.id(), manifest, accepted);
            // 칸 있는 원격 플러그인은 중계가 값 없는 목록 요청을 거절당할 때 답할 마지막 목록을 받는다. 중계도 붙지 못하면 쓸 수 없는 연결이다.
            String relayTools = verifier.relayTools(manifest, accepted, null);
            return store(user, manifest, connection -> {
                connection.recordRelayTools(relayToolStore.save(connection.id(), manifest, before, relayTools));
                secrets.seal(connection, accepted);
                oauth.forget(connection);
            }, ConnectorValues.stored(manifest, accepted), listed, false);
        });
    }


    /**
     * 확인을 통과한 값을 잠금 안에서 반영하고 붙은 바인딩을 다시 설치한다. 붙여 넣기 등록과 단추 연결의 돌아오기가 함께 쓴다.
     *
     * @param write 값을 암호문 칸에(옛 대시보드면 보관 파일에) 쓰고 단추 연결은 대시보드 commit 을 한다. {@code ConnectorOAuthFlowConflict} 는
     * 나중 흐름이 이긴 것이라 그대로 나가고, 저장 거절({@code ApiException})은 되돌린다. 그 밖의 실패는 연결을 {@code PENDING} 으로 남긴다
     * @param vaultStored 보관 파일에 값을 썼는가. 거짓이어도 앞서 적은 표시는 해제할 때까지 남는다
     */
    public ConnectionSnapshot store(CurrentUser user, ConnectorManifest manifest, Consumer<ConnectorConnection> write,
        ConnectionFields fields, ListedTools listed, boolean vaultStored) {
        List<ConnectorBindingAttempt> started = bindingService.start(() -> apply(user, manifest, write, fields, listed, vaultStored));
        if (started == null) {
            throw new ConnectorOperationFailure();
        }
        started.forEach(bindingService::execute);
        return transactions.execute(status -> snapshot(requireConnection(user.id(), manifest.id(), true)));
    }


    /**
     * 잠금 안에서 보관 파일과 붙은 바인딩을 반영하고 저장한다. 트랜잭션 안에서만 부른다.
     *
     * @param listed 표준 플러그인이 받은 도구 목록. 표준 플러그인이 아니면 null
     * @return 커밋할 설치 입력. 보관 파일을 쓰지 못해 {@code PENDING} 만 남겼으면 null. 예외로 알리면 그 커밋이 되돌려진다
     */
    private List<ConnectorBindingAttempt> apply(CurrentUser user, ConnectorManifest manifest, Consumer<ConnectorConnection> write,
        ConnectionFields fields, ListedTools listed, boolean vaultStored) {
        AppUser owner = lock(user.id());
        Instant now = now();
        ConnectorConnection connection = connections
            .findByUserIdAndConnectorId(owner.id(), manifest.id())
            .orElseGet(() -> connections.save(ConnectorConnection.pending(owner.id(), manifest.id(), now)));
        // 다른 계정의 값으로 바꿀 수 있다. 앞선 값에 한 승인 요청과 상시 허락을 남기지 않는다(ADR-050).
        approvals.rejectPendingFor(connection, now);
        Optional<ConnectionSecrets> previous = readableSecrets(connection);
        try {
            write.accept(connection);
        } catch (ConnectorOAuthFlowConflict | ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            ConnectorVerifier.warn(STEP_VAULT, manifest.id(), ex);
            connection.pending(now);
            connections.save(connection);
            // 새 값을 감싼 뒤에 실패했으면 새 계정의 값이 PENDING 과 함께 커밋된다.
            startAccountIfChanged(connection, previous);
            return null;
        }
        connection.connected(fields, now, vaultStored);
        // 앞선 상시 허락은 위에서 모두 거뒀다. 새 값으로 받은 읽기 표시만 남는다.
        connection.recordListedTools(listed);
        connections.save(connection);
        startAccountIfChanged(connection, previous);
        return bindings.findByConnectionId(connection.id()).stream()
            .map(binding -> bindingService.reinstall(binding, manifest)).toList();
    }


    /**
     * 저장한 값이 앞 값과 똑같을 때만 같은 계정으로 본다. 서비스가 계정을 알려 주지 않아 새 토큰이나 새 로그인이 같은 계정의 것인지 알 수 없고,
     * 앞 계정의 사용을 새 계정의 것으로 보이지 않는 쪽을 고른다. 토큰을 저절로 갱신하는 길은 여기를 지나지 않는다.
     */
    private void startAccountIfChanged(ConnectorConnection connection, Optional<ConnectionSecrets> previous) {
        if (previous.isPresent() && previous.equals(readableSecrets(connection))) {
            return;
        }
        connections.startAccount(connection.id(), connection.updatedAt());
        connection.accountStarted(connection.updatedAt());
    }


    /** 지금 저장된 값이다. 풀지 못하면 비교할 수 없어 없는 것으로 본다. 등록은 막지 않는다. */
    private Optional<ConnectionSecrets> readableSecrets(ConnectorConnection connection) {
        try {
            return secrets.openSecrets(connection);
        } catch (IllegalStateException ex) {
            return Optional.empty();
        }
    }


    /**
     * 연결을 해제한다. 붙은 바인딩을 모두 뗀 뒤 단추 연결이면 서비스 쪽 허락 취소를 시도하고 암호문 칸을 비운다.
     *
     * <p>바인딩마다 떼기가 성공하면 그 행을 바로 지운다. 중간에 실패하면 연결을 {@code PENDING} 으로 커밋하고 연결 실패로 끝낸다. 남은 바인딩의
     * profile 에는 그 바인딩의 서버 정의가 남고, 다시 해제하면 남은 바인딩부터 뗀다. 카탈로그에서 빠진 커넥터도 대시보드가 소유 기록으로 서버와 env를 지운다.
     * 갱신이 바뀐 refresh token 을 쓰기 전에 옛 값으로 취소하지 않게, 갱신 잠금을 먼저 잡고 그 안에서 트랜잭션을 연다. 먼저 열면 갱신이 막 쓴 암호문을
     * 옛 읽기 스냅샷이 가린다. 이 메서드에 {@code @Transactional} 을 붙이지 않는다.
     */
    public ConnectionSnapshot disconnect(CurrentUser user, String connectorId) {
        Optional<ConnectorManifest> manifest = connectorManifests.find(connectorId);
        long id = requireConnection(user.id(), connectorId, manifest.isPresent()).id();
        return Optional.ofNullable(oauth.underRefreshLock(id, () -> transactions.execute(s -> disconnectLocked(user, connectorId, manifest))))
            .orElseThrow(ConnectorOperationFailure::new);
    }


    /** 잠금 안에서 해제한다. 실패하면 {@code PENDING} 을 커밋하도록 null 을 돌려준다. */
    private ConnectionSnapshot disconnectLocked(CurrentUser user, String connectorId, Optional<ConnectorManifest> manifest) {
        lock(user.id());
        ConnectorConnection connection = requireConnection(user.id(), connectorId, manifest.isPresent());
        Instant now = now();
        approvals.rejectPendingFor(connection, now);
        String step = STEP_DETACH;
        final ConnectionOAuthRevoke revoke;
        try {
            for (ConnectorBinding binding : bindings.findByConnectionId(connection.id())) {
                bindingService.detachForDisconnect(user, binding);
            }
            // 바인딩 떼기가 실패했을 때 허락만 사라지지 않게 모두 뗀 뒤에 취소한다. 취소가 실패해도 해제는 잇는다(스펙 REQ8).
            revoke = oauth.revoke(connection, manifest);
            step = STEP_VAULT;
            // Hermes 쪽에는 지울 값이 없다. 연결 값은 이 암호문 칸에만 있다(docs/features/platform/user-secret-store/design.md 의 「값 보관」).
            secrets.clear(connection);
        } catch (RuntimeException ex) {
            ConnectorVerifier.warn(step, connectorId, ex);
            connection.pending(now);
            connections.save(connection);
            return null;
        }
        oauth.forget(connection);
        connection.disconnected(now);
        return ConnectionSnapshot.from(connections.save(connection), List.of()).withOAuthRevoke(revoke);
    }


    /**
     * 보관 파일의 값으로 확인 도구를 부르고, 붙은 바인딩마다 설치와 반영을 맞춘다.
     *
     * <p>트랜잭션을 나눈다. 먼저 잠금 안에서 연결의 보관 파일 상태와 revision을 읽는다. 다음으로 트랜잭션 밖에서 확인 도구를 부른다. 단추 연결은 그 전에 토큰을 새로 받고, 받지 못하면 그 오류로 끝낸다. 최대 10초가 걸려 그동안 DB 연결과 사용자 잠금을 쥐지 않는다. 끝으로 다시
     * 잠그고 revision을 대조해 설치 시작을 커밋한 뒤 트랜잭션 밖에서 바인딩마다 설치를 맞춘다. 이 메서드에 {@code @Transactional} 을 붙이지 않는다.
     *
     * <p>확인 도구가 실패하면 연결을 {@code PENDING} 으로 커밋하고 공통 어휘의 오류로 끝낸다. 보관 파일이 없으면 확인할 값이 없다. 카탈로그에
     * 있는 커넥터면 연결을 {@code PENDING} 으로 커밋하고 {@code CONNECTOR_NOT_CONNECTED} 로 끝내 값을 다시 등록하게 한다. 바인딩의 외부 호출이
     * 실패하면 그 바인딩만 {@code PENDING} 으로 커밋하고 연결 실패로 끝낸다.
     */
    public ConnectionSnapshot check(CurrentUser user, String connectorId) {
        return limiter.call(user.id(), () -> {
            Optional<ConnectorManifest> manifest = connectorManifests.find(connectorId);
            Prepared prepared = transactions.execute(status -> prepare(user, connectorId, manifest.isPresent()));
            if (prepared == null) {
                throw new ConnectorOperationFailure();
            }
            CheckResult outcome = prepared.vault() == null || manifest.isEmpty()
                ? new CheckResult(false, null, null, null) : verify(user, manifest.get(), prepared);
            Checked checked = bindingService.start(() -> recordCheck(user, connectorId, manifest, prepared, outcome));
            if (checked == null) {
                throw new ConnectorOperationFailure();
            }
            if (checked.failure() != null) {
                throw checked.failure();
            }
            boolean failed = false;
            for (ConnectorBindingAttempt attempt : checked.attempts()) {
                failed |= bindingService.execute(attempt).orElse(null) == ResyncOutcome.CALL_FAILED;
            }
            if (failed) {
                throw new ConnectorOperationFailure();
            }
            return transactions.execute(status -> snapshot(requireConnection(user.id(), connectorId, manifest.isPresent())));
        });
    }


    /** 단추 연결이면 토큰을 먼저 새로 받는다(스펙 DECISION19). 받지 못하면 확인 도구를 부르지 않고 연결 상태도 여기서 더 바꾸지 않는다. */
    private CheckResult verify(CurrentUser user, ConnectorManifest manifest, Prepared prepared) {
        if (prepared.oauth()) {
            oauth.refreshForCheck(prepared.connectionId()).ifPresent(error -> {
                throw ConnectorErrors.of(error);
            });
        }
        ConnectorVerified result = verifier.sealed(user.id(), manifest, prepared.connectionId(), prepared.oauth());
        return new CheckResult(result.failure() == null, result.failure(), result.listed(), result.relayTools());
    }


    /** 연결 확인의 앞 트랜잭션이다. */
    private Prepared prepare(CurrentUser user, String connectorId, boolean known) {
        lock(user.id());
        ConnectorConnection connection = requireConnection(user.id(), connectorId, known);
        if (connection.status() == ConnectionStatus.DISCONNECTED) {
            return new Prepared(connection.id(), null, connection.updatedAt(), false, null);
        }
        // 암호문이 없으면 확인할 값이 없다. 보관 파일로 확인하던 옛 갈래는 지웠다(설계 「PR3 원격 중계」).
        return new Prepared(
            connection.id(), connection.valuesInBody() ? connection.vault() : null, connection.updatedAt(),
            connection.fields().auth().usesOAuth(), connection.relayTools());
    }


    /**
     * 연결 확인의 뒤 트랜잭션이다. 다시 잠그고 확인 결과를 적은 뒤 바인딩마다 설치를 맞춘다.
     *
     * <p>그 사이 해제됐으면 아무것도 바꾸지 않는다. 확인 도구가 실패했으면 바인딩은 건드리지 않는다. 보관 파일이 없으면 {@code PENDING} 으로 두고
     * {@code CONNECTOR_NOT_CONNECTED} 를 돌려준다. 카탈로그에서 빠진 커넥터는 확인할 수도 다시 등록할 수도 없어 보관 파일이 없어도 오류 없이 {@code PENDING} 이다.
     *
     * <p>표준 플러그인이 도구 목록을 받았으면 그 목록으로 바꾸고, 읽기 표시가 없거나 빠진 도구의 상시 허락을 같은 트랜잭션에서 거둔다.
     */
    private Checked recordCheck(
        CurrentUser user, String connectorId, Optional<ConnectorManifest> manifest, Prepared prepared, CheckResult result) {
        boolean verified = result.verified();
        ApiException verifyFailure = result.failure();
        lock(user.id());
        ConnectorConnection connection = requireConnection(user.id(), connectorId, manifest.isPresent());
        if (connection.status() == ConnectionStatus.DISCONNECTED || !connection.updatedAt().equals(prepared.revision())) {
            return new Checked(List.of(), null);
        }
        Instant now = now();
        if (verifyFailure != null) {
            connection.pending(now);
            return new Checked(List.of(), verifyFailure);
        }
        List<ConnectorBinding> bound = bindings.findByConnectionId(connection.id());
        if (manifest.isPresent() && !connection.valuesInBody()) {
            // 암호문 칸에 확인할 값이 없으니 다시 등록해야 쓸 수 있다.
            // 카탈로그에서 빠진 커넥터는 다시 등록할 수도 없어 아래의 PENDING 으로 오류 없이 끝낸다.
            connection.pending(now);
            return new Checked(
                List.of(),
                new ApiException(
                    ErrorCode.CONNECTOR_NOT_CONNECTED, "register the values of this connection again"));
        }
        if (verified) {
            connection.ready(now);
            if (result.relayTools() != null && manifest.isPresent()) {
                // 중계는 updated_at 을 바꾸지 않고 목록을 쓴다. 확인하는 사이 썼는지는 저장 함수가 앞의 목록으로 가린다.
                connection.recordRelayTools(
                    relayToolStore.save(connection.id(), manifest.get(), prepared.relayTools(), result.relayTools()));
            }
            if (result.listed() != null) {
                connection.recordListedTools(result.listed());
                approvals.revokeUnmarkedGrants(connection, result.listed(), now);
            }
        } else if (manifest.isEmpty()) {
            connection.pending(now);
        }
        connections.save(connection);
        List<ConnectorBindingAttempt> started = bound.stream()
            .map(binding -> bindingService.resync(binding, manifest, false)).toList();
        return new Checked(started, null);
    }


    /**
     * 관리자가 보는 같은 그룹 사용자의 바인딩들이다. 반영 완료는 바인딩마다 누른다.
     *
     * <p>없앤 플러그인의 바인딩은 다시 확인해도 반영할 수 없어 뺀다. 그 바인딩은 사용자가 연결을 해제할 때 지워진다. 선언 목록을 읽지 못했거나
     * 목록에서만 빠진 플러그인의 바인딩은 남긴다.
     */
    @Transactional(readOnly = true)
    public List<AdminConnectionSnapshot> listForAdmin(CurrentUser admin) {
        if (!admin.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "administrator access is required");
        }
        Map<Long, String> names = users.findAll().stream()
            .filter(user -> user.groupId().equals(admin.groupId()))
            .collect(Collectors.toMap(AppUser::id, AppUser::displayName));
        Instant now = now();
        return bindings.findByConnectionUserIdIn(List.copyOf(names.keySet())).stream()
            .filter(binding -> !ConnectorManifests.unavailable(binding.connection().connectorId()))
            .map(binding -> AdminConnectionSnapshot.from(
                binding, names.get(binding.connection().userId()), retries.scheduled(binding, now), now))
            .toList();
    }


    private ConnectionSnapshot snapshot(ConnectorConnection connection) {
        return ConnectionSnapshot.from(connection, bindingService.boundAgents(connection));
    }


    private ConnectorManifest requireManifest(String connectorId) {
        return connectorManifests.find(connectorId).orElseThrow(ConnectorErrors::notFound);
    }


    /** 연결 행이 없을 때, 아는 커넥터면 입력 오류이고 모르는 커넥터면 없는 커넥터다. */
    private ConnectorConnection requireConnection(Long userId, String connectorId, boolean known) {
        return connections
            .findByUserIdAndConnectorId(userId, connectorId)
            .orElseThrow(() -> known
                ? new ApiException(ErrorCode.VALIDATION_FAILED, "no connection for this connector")
                : ConnectorErrors.notFound());
    }


    private AppUser lock(Long userId) {
        return bindingService.lockOwner(userId);
    }


    private Instant now() {
        return Instant.now(clock);
    }
}
