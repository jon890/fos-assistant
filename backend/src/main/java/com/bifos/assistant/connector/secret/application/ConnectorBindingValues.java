package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.application.port.ConnectionOAuth;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorRequestValues;
import com.bifos.assistant.hermes.application.port.ConnectorRequestValuesSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 실행 밖 호출의 본문에 넣을 연결 값을 바인딩으로 찾는다(docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」).
 *
 * <p>요청 하나 동안만 값을 쥔다. 값은 로그와 예외 메시지에 넣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorBindingValues implements ConnectorRequestValuesSource {
    private final ConnectorBindingRepository bindings;
    private final ConnectorSecretStore secrets;
    private final ConnectionOAuth oauth;
    private final ConnectorSecretWorkLogs workLogs;


    /** 암호문을 풀지 못하면 값 없이 보낸다. 중계 정의 바인딩은 대시보드가 값 없는 실행을 거절하고, 옮긴 연결의 보관 파일은 이미 없다. */
    @Override
    public Optional<ConnectorRequestValues> forBinding(String profile, String connectorId) {
        List<ConnectorConnection> bound = bindings.findBoundConnections(profile, connectorId);
        if (bound.size() != 1) {
            return Optional.empty();
        }
        ConnectorConnection connection = bound.get(0);
        if (!connection.valuesInBody()) {
            return Optional.empty();
        }
        // 값을 풀기 전에 값 없는 작업 기록을 남긴다. 남기지 못하면 값 없이 보낸다(ADR-20261203 / work-log)
        final Long workLog;
        try {
            workLog = workLogs.binding(connection.userId(), connectorId);
        } catch (RuntimeException ex) {
            log.warn("connector {} values were not logged for an out-of-run call connection={}", connectorId, connection.id());
            return Optional.empty();
        }
        final Optional<Map<String, String>> values;
        try {
            values = secrets.open(connection);
        } catch (IllegalStateException ex) {
            workLogs.finished(workLog, WorkLogResult.FAILED);
            log.warn("connector {} values could not be opened for an out-of-run call connection={}", connectorId, connection.id());
            return Optional.empty();
        }
        workLogs.finished(workLog, values.isPresent() ? WorkLogResult.DONE : WorkLogResult.FAILED);
        String tokenUrl = connection.fields().auth().usesOAuth() ? oauth.tokenUrl(connection.id()).orElse("") : null;
        return values.map(found -> new ConnectorRequestValues(found, tokenUrl));
    }
}
