package com.bifos.assistant.connector.filesend.application;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultContent;
import com.bifos.assistant.connector.connection.application.ConnectorCallLimiter;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorVerifier;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.filesend.application.dto.FileSendTicket;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.contract.connectors.FileSendPreviewView;
import com.bifos.assistant.shared.contract.connectors.FileSendResultView;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 「내 파일」 의 파일 하나를 사용자가 연결한 계정 자신에게 보낸다(docs/features/browser/browser-files/design.md 의 "본인에게 보내기").
 *
 * <p>받는 사람과 내용은 요청으로 받지 않는다. 보낼 때마다 확인 창의 표가 있어야 하고 표는 한 번만 쓴다. 파일 이름과 주소는 로그에 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileSends {
    private final ConnectorConnectionRepository connections;
    private final ConnectorManifests manifests;
    private final ConnectorCatalogCache catalog;
    private final ConnectorVerifier verifier;
    private final ConnectorCallLimiter limiter;
    private final ArtifactVaultService vault;
    private final ArtifactVaultFinder finder;
    private final FileSendTickets tickets;
    private final ApplicationEventPublisher events;


    /** 파일을 본인에게 보낼 수 있는 사용자의 연결이다. 대화를 열 때마다 불리므로 보관한 카탈로그를 읽고, 읽지 못하면 단추를 주지 않는다. */
    public List<FileSendTargetView> targets(long userId) {
        List<ConnectorConnection> ready = connections.findByUserIdAndStatus(userId, ConnectionStatus.READY);
        if (ready.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorManifest> sending = declared().stream().filter(manifest -> manifest.fileSend() != null)
            .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, ignored) -> first));
        return ready.stream().map(ConnectorConnection::connectorId).filter(sending::containsKey).map(sending::get)
            .map(manifest -> new FileSendTargetView(manifest.id(), manifest.fileSend().label(), manifest.fileSend().maxBytes()))
            .toList();
    }


    /** 확인 창에 보일 것과 보내기 표 하나를 만든다. 아직 보내지 않는다. */
    public FileSendPreviewView preview(long userId, String connectorId, long fileId) {
        ArtifactVaultContent file = file(userId, fileId);
        ConnectorConnection connection = connection(userId, connectorId);
        ConnectorManifest manifest = manifest(connectorId);
        requireSize(manifest, file);
        String address = limiter.call(userId, () -> verifier.ownAddress(connection, manifest));
        UUID ticket = tickets.issue(userId, connection.id(), connectorId, fileId, address);
        return new FileSendPreviewView(ticket, address, file.name(), (long)file.body().length);
    }


    /** 확인한 파일을 한 번 보낸다. 표를 먼저 없애므로 실패해도 같은 표로 다시 보내지 못한다. */
    public FileSendResultView send(long userId, UUID ticketId) {
        FileSendTicket ticket = tickets.redeem(userId, ticketId).orElseThrow(FileSends::expired);
        ArtifactVaultContent file = file(userId, ticket.fileId());
        ConnectorConnection connection = connection(userId, ticket.connectorId());
        ConnectorManifest manifest = manifest(ticket.connectorId());
        requireSize(manifest, file);
        if (connection.id() != ticket.connectionId()) {
            throw expired();
        }
        return limiter.call(userId, () -> {
            if (!ticket.address().equals(verifier.ownAddress(connection, manifest))) {
                throw expired();
            }
            try {
                verifier.sendFile(connection, manifest, ticket.address(), file.name(), file.contentType(), file.body());
            } catch (ConnectorExecutionUnknown ex) {
                return new FileSendResultView(false, ticket.address());
            }
            used(connection);
            return new FileSendResultView(true, ticket.address());
        });
    }


    private List<ConnectorManifest> declared() {
        try {
            return catalog.manifests();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }


    private ArtifactVaultContent file(long userId, long fileId) {
        if (finder.one(userId, fileId).item().fileCount() > 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a bundle cannot be sent as one file");
        }
        return vault.read(userId, fileId);
    }


    private ConnectorConnection connection(long userId, String connectorId) {
        return connections.findByUserIdAndConnectorId(userId, connectorId)
            .filter(found -> found.status() == ConnectionStatus.READY)
            .orElseThrow(FileSends::notFound);
    }


    private ConnectorManifest manifest(String connectorId) {
        return manifests.find(connectorId).filter(found -> found.fileSend() != null).orElseThrow(FileSends::notFound);
    }


    private static void requireSize(ConnectorManifest manifest, ArtifactVaultContent file) {
        if (file.body().length > manifest.fileSend().maxBytes()) {
            throw new ApiException(ErrorCode.FILE_SEND_TOO_LARGE, "the file is too large to send");
        }
    }


    /** 이미 보낸 뒤이므로 알림이 실패해도 결과를 바꾸지 않는다. */
    private void used(ConnectorConnection connection) {
        try {
            events.publishEvent(new ConnectionUsed(connection.id(), connection.updatedAt()));
        } catch (RuntimeException ex) {
            log.warn("파일 보내기가 연결을 쓴 것을 알리지 못했다 connectionId={} reason={}", connection.id(), ex.getClass().getSimpleName());
        }
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "no such connector");
    }


    private static ApiException expired() {
        return new ApiException(ErrorCode.FILE_SEND_EXPIRED, "the confirmation has expired");
    }
}
