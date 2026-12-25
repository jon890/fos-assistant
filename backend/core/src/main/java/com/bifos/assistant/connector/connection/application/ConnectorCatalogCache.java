package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 도구 호출 판정이 쓰는 카탈로그를 잠시 메모리에 둔다(ADR-049).
 *
 * <p>판정은 도구 호출마다 오므로 그때마다 대시보드를 읽지 않는다. 연결 화면의 플러그인 목록은 이 값을 쓰지 않고 요청마다 다시 읽는다.
 * 운영자가 목록을 바꾼 것이 그 화면에는 바로 보여야 하기 때문이다. 플러그인과 도구의 이름({@code ConnectorNameLookup},
 * {@code ConnectorToolNameLookup}), 대화의 연결 카드, 값의 사본이 남는지({@link ConnectionSecretCopies})는 이 값을 쓴다. 보관 시간만큼 늦어도 위험이 없다. 상태는 JVM 메모리에 둔다. Control Plane 이 한 대라는
 * 전제다.
 */
@Slf4j
@Component
public class ConnectorCatalogCache {
    private final HermesConnectorClient connector;
    private final LiveProperties<ConnectorPolicyProperties> properties;
    private final Clock clock;

    private List<ConnectorManifest> manifests = List.of();
    private Instant readAt;
    private RuntimeException failure;
    private Instant failedAt;


    // 검사가 시각을 고정할 수 있게 Clock 을 받는 생성자를 따로 둔다.
    @Autowired
    public ConnectorCatalogCache(
        HermesConnectorClient connector, LiveProperties<ConnectorPolicyProperties> properties) {
        this(connector, properties, Clock.systemUTC());
    }


    public ConnectorCatalogCache(
        HermesConnectorClient connector, LiveProperties<ConnectorPolicyProperties> properties, Clock clock) {
        this.connector = connector;
        this.properties = properties;
        this.clock = clock;
    }


    /**
     * 그 번호의 manifest 다. 카탈로그에 없거나 Control Plane 이 받지 않는 선언이면 빈 값이다.
     *
     * <p>마지막으로 읽은 지 보관 시간이 지났으면 다시 읽는다. 읽다가 난 예외는 그대로 던지고 옛 값으로 답하지 않는다.
     * 옛 정책으로 판정하면 운영자가 막은 도구가 통과할 수 있다. 여럿이 동시에 와도 한 번만 읽도록 잠근다.
     *
     * <p>읽기 실패는 잠시 기억한다. 그동안은 대시보드를 다시 부르지 않고 그 예외를 바로 던진다. 대시보드가 응답하지
     * 않을 때 판정마다 잠금을 쥔 채 응답 시간 한도까지 기다리면 뒤의 판정이 줄줄이 밀린다.
     */
    public Optional<ConnectorManifest> find(String connectorId) {
        return manifests().stream()
            .filter(manifest -> manifest.id().equals(connectorId))
            .findFirst();
    }


    /** 지금 받는 manifest 전부다. {@link #find} 와 같은 보관 시간과 실패 규칙을 따른다. */
    public synchronized List<ConnectorManifest> manifests() {
        Instant now = Instant.now(clock);
        ConnectorPolicyProperties settings = properties.current();
        if (readAt == null || !now.isBefore(readAt.plus(settings.catalogTtl()))) {
            if (failure != null && now.isBefore(failedAt.plus(settings.catalogFailureTtl()))) {
                throw failure;
            }
            try {
                manifests = connector.readCatalog().stream()
                    .filter(ConnectorManifests::accepted)
                    .toList();
            } catch (RuntimeException ex) {
                // 성공할 때까지 이어지는 실패는 DEBUG 로 내려 첫 실패만 WARN 으로 남긴다. 원격 응답이 섞일 수 있어 종류만 남긴다.
                if (failure == null) {
                    log.warn("플러그인 카탈로그를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
                } else {
                    log.debug("플러그인 카탈로그를 여전히 읽지 못했다 kind={}", ex.getClass().getSimpleName());
                }
                failure = ex;
                failedAt = now;
                throw ex;
            }
            failure = null;
            readAt = now;
        }
        return manifests;
    }
}
