package com.bifos.assistant.connector.filesend.application.service;

import com.bifos.assistant.connector.filesend.application.FileSends;
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Connection;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Status;
import com.bifos.assistant.mcp.tool.file.application.port.SelfFileMail;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** 비서의 {@code file_space_send} 가 단추와 같은 {@link FileSends} 로 보내게 하고, 보낼 연결을 고르고 까닭을 도구의 상태로 바꾼다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileSelfSends implements SelfFileMail {
    private final FileSends sends;


    @Override
    public SelfFileMailOutcome send(long userId, long fileId, @Nullable String connectorId, String attempt) {
        try {
            List<Connection> connections = sends.knownTargets(userId).stream().map(FileSelfSends::connection).toList();
            if (connections.isEmpty()) {
                return SelfFileMailOutcome.of(Status.NOT_CONNECTED);
            }
            List<Connection> chosen = connectorId == null ? connections
                : connections.stream().filter(connection -> connection.id().equals(connectorId)).toList();
            if (chosen.size() != 1) {
                return new SelfFileMailOutcome(Status.CHOOSE_CONNECTION, false, null, null, connections);
            }
            FileSent sent = sends.send(userId, chosen.getFirst().id(), fileId, attempt);
            return new SelfFileMailOutcome(sent.confirmed() ? Status.SENT : Status.UNKNOWN, sent.repeated(), sent.fileName(), sent.address(), List.of());
        } catch (ApiException ex) {
            return SelfFileMailOutcome.of(statusOf(ex));
        } catch (ConnectorExecutionUnknown ex) {
            return SelfFileMailOutcome.of(Status.UNKNOWN);
        } catch (RuntimeException ex) {
            // 보내기를 시작한 뒤의 실패는 FileSends 가 결과로 준다. 여기까지 온 것은 보내기 전의 실패다
            log.warn("file self send failed userId={} exceptionClass={}", userId, ex.getClass().getSimpleName());
            return SelfFileMailOutcome.of(Status.UNAVAILABLE);
        }
    }


    private static Status statusOf(ApiException ex) {
        return switch (ex.code()) {
            case ARTIFACT_NOT_FOUND -> Status.NOT_FOUND;
            case VALIDATION_FAILED -> Status.REFUSED;
            case FILE_SEND_TOO_LARGE -> Status.TOO_LARGE;
            case CONNECTOR_NOT_FOUND -> Status.NOT_CONNECTED;
            case CONNECTOR_CREDENTIAL_REJECTED, CONNECTOR_FORBIDDEN -> Status.RECONNECT;
            default -> Status.UNAVAILABLE;
        };
    }


    private static Connection connection(FileSendTargetView target) {
        return new Connection(target.connectorId(), target.label());
    }
}
