package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.secret.application.dto.CredentialGrant;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 허용 판정에 줄 값 표식을 고른다(docs/features/platform/user-secret-store/design.md 의 「값 표식」).
 *
 * <p>허용이고, 그 플러그인이 칸이나 단추 연결을 선언했고, 연결 값이 암호문 칸에 있을 때만 준다. 칸 없는 플러그인은 표식 없이 지금처럼
 * 통과한다. 판정 조건과 순서는 바꾸지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorPolicyCredentials {
    private final ConnectorActionRepository actions;
    private final ConnectorConnectionRepository connections;
    private final ConnectorCatalogCache catalog;
    private final ConnectorCredentials credentials;


    /**
     * @param profileName 토큰이 증명한 profile
     * @param rootSessionId 서명을 확인한 루트 session
     * @param sessionId 서명을 확인한, 도구를 부른 session
     * @param toolCallId 서명을 확인한 도구 호출 id
     * @return 줄 표식. 줄 것이 없으면 빈 값이다
     */
    public Optional<String> issue(
        ConnectorPolicyAnswer answer, String profileName, String rootSessionId, String sessionId, String toolCallId) {
        if (!answer.allowed() || answer.decisionId() == null) {
            return Optional.empty();
        }
        Optional<ConnectorAction> action = actions.findById(answer.decisionId()).filter(ConnectorAction::passed);
        if (action.isEmpty()) {
            return Optional.empty();
        }
        String connectorId = action.get().connectorId();
        Optional<ConnectorConnection> connection = connections.findByUserIdAndConnectorId(action.get().userId(), connectorId)
            .filter(found -> found.secretsSealed() != null);
        if (connection.isEmpty() || !takesTicket(connectorId)) {
            return Optional.empty();
        }
        return Optional.of(credentials.issue(new CredentialGrant(
            answer.decisionId(), connection.get().id(), connectorId, action.get().userId(), profileName, rootSessionId, sessionId,
            toolCallId)));
    }


    /** 칸이나 단추 연결을 선언했거나 중계로 붙는가. 중계는 지킬 값이 없는 플러그인의 호출도 표식으로 주인의 실행인지 본다. 카탈로그를 읽지 못하면 표식을 주지 않는다. 그 호출은 실행기가 표식 없음으로 실패한다. */
    private boolean takesTicket(String connectorId) {
        try {
            return catalog.find(connectorId).map(manifest -> manifest.holdsValues() || manifest.relayed()).orElse(false);
        } catch (RuntimeException ex) {
            log.warn("connector {} credential catalog read failed: {}", connectorId, ex.getClass().getSimpleName());
            return false;
        }
    }
}
