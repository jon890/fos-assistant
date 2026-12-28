package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 연결 값의 사본이 에이전트 설정에도 남는가를 정한다(docs/features/connectors/connection-explain/spec.md 의 「지키는 방법 문장」).
 *
 * <p>로컬 플러그인과 Control Plane 중계로 붙는 원격 플러그인은 암호문 하나만 갖는다. 중계하지 못하는 원격 플러그인과, 중계 목록을 받기 전의 옛
 * 원격 연결은 붙일 때 값의 사본을 에이전트 profile 에 둔다({@link ConnectorBindingInstalls}).
 *
 * <p>카탈로그 캐시로 본다. 선언을 알 수 없으면 사본이 있다고 답한다. 지키지 못할 수 있는 약속을 화면이 보이지 않게 하려는 것이다.
 */
@Service
@RequiredArgsConstructor
public class ConnectionSecretCopies {
    private final ConnectorCatalogCache catalog;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;


    public boolean copied(CurrentUser user, String connectorId) {
        final Optional<ConnectorManifest> manifest;
        try {
            manifest = catalog.find(connectorId);
        } catch (RuntimeException ex) {
            // 읽기 실패는 캐시가 이미 로그로 남긴다
            return true;
        }
        return manifest.map(found -> found.copiesValues()
            || found.relayed() && found.holdsValues() && mayHoldOldCopy(user, connectorId)).orElse(true);
    }


    /** 중계 목록은 중계 설치가 성공하기 전에 저장된다. 그래서 반영을 확인하지 못한 바인딩이 하나라도 있으면 옛 사본이 남았을 수 있다고 본다. */
    private boolean mayHoldOldCopy(CurrentUser user, String connectorId) {
        return connections.findByUserIdAndConnectorId(user.id(), connectorId)
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED && connection.valuesStored())
            .filter(connection -> connection.relayTools() == null || bindings.findByConnectionId(connection.id()).stream()
                .anyMatch(binding -> binding.status() != BindingStatus.READY))
            .isPresent();
    }
}
