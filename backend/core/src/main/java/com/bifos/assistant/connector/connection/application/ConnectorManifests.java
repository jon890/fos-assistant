package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.shared.config.RemovedConnectors;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;

/**
 * 카탈로그가 낸 manifest 가운데 Control Plane 이 받는 것을 고른다.
 *
 * <p>화면 경로와 도구 호출 판정 경로가 같은 조건을 쓴다. 조건이 갈리면 화면에는 없는 커넥터의 호출을 판정하거나 그
 * 반대가 된다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectorManifests {
    /** 대시보드가 예전 목록을 보내도 접수와 재설치는 열리지 않는다. */
    public static final String RETIRING = retiringId();


    /** 제거한 플러그인의 오래된 선언과 호출은 다시 받아들이지 않는다. */
    public static boolean unavailable(String connectorId) {
        return RETIRING.equals(connectorId) || RemovedConnectors.contains(connectorId);
    }


    private static String retiringId() {
        try {
            String id = new ClassPathResource("connector/retiring.txt").getContentAsString(StandardCharsets.UTF_8).strip();
            if (id.isBlank()) {
                throw new IllegalStateException("접수를 종료할 플러그인 이름이 없습니다.");
            }
            return id;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    /**
     * 카탈로그를 요청마다 다시 읽고 받는 manifest 만 남긴다. 운영자가 목록을 바꾸면 화면에 바로 보여야 하기 때문이다.
     *
     * @throws com.bifos.assistant.shared.error.ApiException {@code CONNECTOR_UNAVAILABLE}. 카탈로그를 읽지 못했을 때
     */
    public static List<ConnectorManifest> read(HermesConnectorClient connector) {
        final List<ConnectorManifest> manifests;
        try {
            manifests = connector.readCatalog();
        } catch (RuntimeException ex) {
            log.warn("connector catalog read failed: {}", ex.getClass().getSimpleName());
            throw ConnectorErrors.unavailable();
        }
        return manifests.stream().filter(ConnectorManifests::accepted).toList();
    }


    /** 그 번호의 manifest 다. 카탈로그에 없거나 받지 않는 선언이면 빈 값이다. */
    public static Optional<ConnectorManifest> find(HermesConnectorClient connector, String connectorId) {
        return read(connector).stream()
            .filter(manifest -> manifest.id().equals(connectorId))
            .findFirst();
    }


    /**
     * 도구 정책이 하한보다 느슨한 커넥터는 받지 않는다.
     */
    static boolean accepted(ConnectorManifest manifest) {
        if (unavailable(manifest.id())) {
            return false;
        }
        if (!ConnectorToolPolicies.valid(manifest)) {
            log.warn("connector {} declares a tool policy that cannot be judged", manifest.id());
            return false;
        }
        return true;
    }
}
