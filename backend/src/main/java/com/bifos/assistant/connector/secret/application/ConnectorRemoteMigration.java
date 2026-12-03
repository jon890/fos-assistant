package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Purged;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 칸 있는 원격 플러그인 연결의 옮기기 갈래다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」 의 옮기기 줄과 「배포 때
 * 옮기기」). {@link ConnectorSecretMigration} 이 값을 감싸고 대조한 뒤 부른다.
 *
 * <p>원격 바인딩을 중계 정의로 바꾸기 전에 중계가 답할 마지막 목록({@code relay_tools})을 먼저 쓴다. 값 없는 목록 요청을 거절하는 원격 서버면 중계가
 * 답할 목록이 없어 도구가 끊기기 때문이다. 목록을 받지 못하면 바꾸지 않고 옛 정의와 사본으로 둔 채 다음 주기에 다시 한다. 로그에는 플러그인 id 와
 * 까닭 낱말만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorRemoteMigration {
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorBindingService bindingService;
    private final ConnectorSecretStore secrets;
    private final ConnectorRelayProbe probe;
    private final ConnectorRelayTokens relays;
    private final HermesConnectorSecretsClient dashboard;
    private final TransactionTemplate transactions;


    /**
     * 그 연결의 마지막 목록이 없으면 암호문의 값으로 원격 서버에 붙어 받고, 주인 행을 잠근 채 쓴다. 이미 있으면 다시 받지 않는다.
     *
     * <p>목록을 처음 쓰면 {@code vault_stored} 도 참이 된다({@link ConnectorConnection#recordRelayTools}). 그 뒤로는 바인딩 설치가 중계 주소로
     * 가고, 원격 purge 가 실패해도 이 연결이 옮기기 후보로 다시 뽑힌다. 트랜잭션 밖에서 부른다.
     *
     * @return 목록이 있어 원격 purge 로 갈 수 있는가. 거짓이면 이번 주기를 건너뛴다
     */
    boolean prepare(long connectionId, long userId, ConnectorManifest manifest) {
        Optional<ConnectorConnection> found = transactions.execute(status -> active(connectionId));
        if (found == null || found.isEmpty()) {
            return false;
        }
        if (found.get().relayTools() != null) {
            return true;
        }
        final Optional<Map<String, String>> values;
        try {
            values = secrets.open(connectionId, userId);
        } catch (IllegalStateException ex) {
            log.warn("연결 값 옮기기: {} 의 암호문을 풀지 못해 중계로 바꾸지 않는다: {}", manifest.id(), ex.getClass().getSimpleName());
            return false;
        }
        Optional<String> snapshot = values.flatMap(opened -> probe.snapshot(manifest.id(), manifest.remoteServer(), opened));
        if (snapshot.isEmpty()) {
            log.warn("연결 값 옮기기: {} 의 원격 서버 목록을 받지 못해 다음 주기에 다시 한다", manifest.id());
            return false;
        }
        Boolean recorded = transactions.execute(status -> {
            bindingService.lockOwner(userId);
            Optional<ConnectorConnection> current = active(connectionId);
            current.filter(connection -> connection.relayTools() == null).ifPresent(connection -> {
                connection.recordRelayTools(snapshot.get());
                connections.save(connection);
            });
            return current.isPresent();
        });
        return Boolean.TRUE.equals(recorded);
    }


    /**
     * 그 profile 들의 원격 바인딩을 중계 정의로 바꾸고 {@code .env} 사본과 남은 보관 파일을 지우게 한다. 중계 주소는 profile 마다 그 profile 의
     * 가장 작은 바인딩 번호로 만든다. 그 사이 떼어 바인딩이 없는 profile 은 보내지 않는다.
     *
     * @throws IllegalStateException 중계 주소를 만들 수 없다(브라우저 중계 설정이나 서명 비밀이 없다). 다음 주기에 다시 한다
     */
    List<Purged> purge(ConnectorConnection connection, ConnectorManifest manifest, List<String> profiles) {
        Map<String, Long> owners = transactions.execute(status -> firstBindings(connection.id(), profiles));
        Map<String, String> relayUrls = new TreeMap<>();
        for (Map.Entry<String, Long> owner : owners == null ? Map.<String, Long>of().entrySet() : owners.entrySet()) {
            relayUrls.put(owner.getKey(), relays.relayUrl(owner.getValue())
                .orElseThrow(() -> new IllegalStateException("relay url is not configured")));
        }
        return dashboard.purgeRemote(connection.vault(), manifest.id(), relayUrls, new ArrayList<>(relayUrls.keySet()));
    }


    /** 그 profile 마다 가장 작은 바인딩 번호다. 트랜잭션 안에서 부른다. */
    private Map<String, Long> firstBindings(long connectionId, List<String> profiles) {
        Map<String, Long> owners = new TreeMap<>();
        bindings.findByConnectionId(connectionId).stream()
            .filter(binding -> profiles.contains(binding.agent().hermesProfile()))
            .sorted(Comparator.comparing(ConnectorBinding::id))
            .forEach(binding -> owners.putIfAbsent(binding.agent().hermesProfile(), binding.id()));
        return owners;
    }


    private Optional<ConnectorConnection> active(long connectionId) {
        return connections.findById(connectionId).filter(found -> found.status() != ConnectionStatus.DISCONNECTED);
    }
}
