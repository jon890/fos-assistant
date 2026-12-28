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
import com.bifos.assistant.connector.filesend.application.dto.FileSendKey;
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.connector.filesend.application.support.FileSendOnce;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 「내 파일」 의 파일 하나를 사용자가 연결한 계정 자신에게 보낸다(docs/features/browser/browser-files/design.md 의 "본인에게 보내기").
 *
 * <p>받는 사람과 내용은 요청으로 받지 않는다. 단추({@code FileSendController})와 비서의 도구({@code FileSelfSends})가 함께 쓰고, 같은 보내기를 되풀이하면
 * 한 번만 보낸다. 파일 이름과 주소는 로그에 남기지 않는다.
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
    private final FileSendOnce once;
    private final ApplicationEventPublisher events;


    /** 파일을 본인에게 보낼 수 있는 사용자의 연결이다. 대화를 열 때마다 불리므로 보관한 카탈로그를 읽고, 읽지 못하면 단추를 주지 않는다. */
    public List<FileSendTargetView> targets(long userId) {
        return targets(userId, this::declared);
    }


    /** {@link #targets} 와 같지만 카탈로그를 읽지 못하면 예외를 던진다. 비서가 연결이 없다고 잘못 말하지 않게 한다. */
    public List<FileSendTargetView> knownTargets(long userId) {
        return targets(userId, catalog::manifests);
    }


    /**
     * 요청자의 파일 하나를 연결한 계정에서 방금 읽은 주소로 한 번 보낸다.
     *
     * @param attempt 되풀이한 요청을 가리는 값. 값과 연결, 파일이 같으면 보내지 않고 앞선 결과를 준다
     * @throws ApiException 보내지 않은 것이 분명하다. 같은 값으로 다시 부르면 보낸다
     */
    public FileSent send(long userId, String connectorId, long fileId, String attempt) {
        return once.send(new FileSendKey(userId, attempt, connectorId, fileId), () -> sendNow(userId, connectorId, fileId));
    }


    private List<FileSendTargetView> targets(long userId, Supplier<List<ConnectorManifest>> manifestsRead) {
        List<ConnectorConnection> ready = connections.findByUserIdAndStatus(userId, ConnectionStatus.READY);
        if (ready.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorManifest> sending = manifestsRead.get().stream().filter(manifest -> manifest.fileSend() != null)
            .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, ignored) -> first));
        return ready.stream().map(ConnectorConnection::connectorId).filter(sending::containsKey).map(sending::get)
            .map(manifest -> new FileSendTargetView(manifest.id(), manifest.fileSend().label(), manifest.fileSend().maxBytes()))
            .toList();
    }


    private FileSent sendNow(long userId, String connectorId, long fileId) {
        ArtifactVaultContent file = file(userId, fileId);
        ConnectorConnection connection = connection(userId, connectorId);
        ConnectorManifest manifest = manifest(connectorId);
        requireSize(manifest, file);
        return limiter.call(userId, () -> {
            String address = verifier.ownAddress(connection, manifest);
            boolean confirmed = delivered(connection, manifest, address, file);
            if (confirmed) {
                used(connection);
            }
            return new FileSent(confirmed, false, address, file.name());
        });
    }


    /** 보낸 것을 확인했는가. 보내기를 시작한 뒤의 알 수 없는 실패는 거절이 아니라 보냈는지 모르는 것이다. */
    private boolean delivered(ConnectorConnection connection, ConnectorManifest manifest, String address, ArtifactVaultContent file) {
        try {
            verifier.sendFile(connection, manifest, address, file.name(), file.contentType(), file.body());
            return true;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("파일을 보냈는지 확인하지 못했다 connectionId={} reason={}", connection.id(), ex.getClass().getSimpleName());
            return false;
        }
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
}
