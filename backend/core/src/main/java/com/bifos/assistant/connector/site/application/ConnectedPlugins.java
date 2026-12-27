package com.bifos.assistant.connector.site.application;

import com.bifos.assistant.connector.connection.application.ConnectorAttachRetries;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연결 카드의 플러그인을 지금 쓸 수 있는지 연결과 바인딩으로 읽는다(docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 *
 * <p>쓰려던 에이전트에 붙어 있으면 그 바인딩이 정한다. 셸이 필요한 플러그인처럼 전문 에이전트에만 붙었으면 비서가 그 에이전트에 맡기므로, 붙은 곳
 * 가운데 하나라도 쓸 수 있으면 쓸 수 있는 것으로 본다. 도구 판정처럼 연결도 {@code READY} 여야 한다. 연결 확인이 실패하면 연결만 {@code PENDING} 이 되고 바인딩은 그대로다.
 */
@Component
@RequiredArgsConstructor
public class ConnectedPlugins {

    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final ConnectorAttachRetries retries;
    private final Clock clock;


    /** @param agentId 그 플러그인을 쓰려던 에이전트. 연결 카드를 띄운 실행의 에이전트다 */
    @Transactional(readOnly = true)
    public ConnectorReadiness readinessOf(Long userId, String connectorId, Long agentId) {
        Optional<ConnectorConnection> connected = connections.findByUserIdAndConnectorId(userId, connectorId)
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED);
        if (connected.isEmpty()) {
            return ConnectorReadiness.GONE;
        }
        List<ConnectorBinding> bound = bindings.findByConnectionId(connected.get().id()).stream().filter(binding -> !binding.agent().isDeleted()).toList();
        if (bound.isEmpty()) {
            return retries.gaveUp(userId, connectorId) ? ConnectorReadiness.FAILED : ConnectorReadiness.UNATTACHED;
        }
        List<ConnectorBinding> own = bound.stream().filter(binding -> Objects.equals(binding.agent().id(), agentId)).toList();
        List<ConnectorBinding> judged = own.isEmpty() ? bound : own;
        Instant now = clock.instant();
        if (judged.stream().anyMatch(binding -> binding.status() == BindingStatus.READY)) {
            return connected.get().status() == ConnectionStatus.READY ? ConnectorReadiness.USABLE : ConnectorReadiness.UNVERIFIED;
        }
        // 첫 설치가 실패했어도 서버가 다시 붙일 예정이면 준비하는 중이다. 연결 화면과 같은 기준이다
        return judged.stream().anyMatch(binding -> binding.preparing(now) || retries.scheduled(binding, now)) ? ConnectorReadiness.PREPARING : ConnectorReadiness.FAILED;
    }
}
