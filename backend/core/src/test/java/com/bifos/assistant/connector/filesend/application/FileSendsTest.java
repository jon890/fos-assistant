package com.bifos.assistant.connector.filesend.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultContent;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultEntry;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.connector.connection.application.ConnectorCallLimiter;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorVerifier;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.domain.ConnectorFileSend;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.contract.connectors.FileSendPreviewView;
import com.bifos.assistant.shared.contract.connectors.FileSendResultView;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class FileSendsTest {
    private static final long USER = 7L;
    private static final long OTHER = 8L;
    private static final long FILE = 31L;
    private static final String NOTES = "demo-notes";
    private static final String ADDRESS = "member@example.com";
    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final Instant REVISION = Instant.parse("2026-12-25T00:00:00Z");

    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final ConnectorManifests manifests = mock(ConnectorManifests.class);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorVerifier verifier = mock(ConnectorVerifier.class);
    private final ConnectorCallLimiter limiter = mock(ConnectorCallLimiter.class);
    private final ArtifactVaultService vault = mock(ArtifactVaultService.class);
    private final ArtifactVaultFinder finder = mock(ArtifactVaultFinder.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = mock(Clock.class);
    private final ConnectorConnection connection = mock(ConnectorConnection.class);
    private final ConnectorManifest manifest = mock(ConnectorManifest.class);
    private final byte[] body = {1, 2, 3};
    private final FileSends sends = new FileSends(
        connections, manifests, catalog, verifier, limiter, vault, finder, new FileSendTickets(clock), events);


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(limiter.call(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(connection.id()).thenReturn(5L);
        when(connection.updatedAt()).thenReturn(REVISION);
        when(connection.connectorId()).thenReturn(NOTES);
        when(connection.status()).thenReturn(ConnectionStatus.READY);
        when(connections.findByUserIdAndStatus(USER, ConnectionStatus.READY)).thenReturn(List.of(connection));
        when(connections.findByUserIdAndConnectorId(USER, NOTES)).thenReturn(Optional.of(connection));
        when(connections.findByUserIdAndConnectorId(OTHER, NOTES)).thenReturn(Optional.of(connection));
        when(manifest.id()).thenReturn(NOTES);
        when(manifest.fileSend()).thenReturn(new ConnectorFileSend("내 메모로 보내기", 3, "email"));
        when(catalog.manifests()).thenReturn(List.of(manifest));
        when(manifests.find(NOTES)).thenReturn(Optional.of(manifest));
        when(verifier.ownAddress(connection, manifest)).thenReturn(ADDRESS);
        vaulted(1);
        when(vault.read(USER, FILE)).thenReturn(new ArtifactVaultContent("확인서.pdf", "application/pdf", false, body));
        ApiException missing = new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "missing");
        when(finder.one(OTHER, FILE)).thenThrow(missing);
        when(vault.read(OTHER, FILE)).thenThrow(missing);
    }


    @Test
    @DisplayName("파일 보내기를 선언한 플러그인을 연결한 사용자에게만 보내기 단추를 준다")
    void targetsNeedReadyConnectionAndDeclaration() {
        assertThat(sends.targets(USER)).containsExactly(new FileSendTargetView(NOTES, "내 메모로 보내기", 3L));

        when(manifest.fileSend()).thenReturn(null);
        assertThat(sends.targets(USER)).isEmpty();
        assertThat(sends.targets(OTHER)).isEmpty();

        when(catalog.manifests()).thenThrow(new IllegalStateException("catalog"));
        assertThat(sends.targets(USER)).as("플러그인 목록을 읽지 못해도 대화 화면은 열린다").isEmpty();
    }


    @Test
    @DisplayName("확인 창에는 본인 주소와 파일 이름, 크기를 보이고 아직 보내지 않는다")
    void previewShowsAddressAndFileWithoutSending() {
        FileSendPreviewView preview = preview();

        assertThat(preview.address()).isEqualTo(ADDRESS);
        assertThat(preview.fileName()).isEqualTo("확인서.pdf");
        assertThat(preview.byteSize()).isEqualTo(3L);
        verifyNotSent();
    }


    @Test
    @DisplayName("확인한 파일을 한 번 보내고, 같은 확인으로 다시 누르면 보내지 않는다")
    void ticketSendsOnce() {
        UUID ticket = preview().ticket();

        assertThat(sends.send(USER, ticket)).isEqualTo(new FileSendResultView(true, ADDRESS));
        assertCode(() -> sends.send(USER, ticket), ErrorCode.FILE_SEND_EXPIRED);

        verify(verifier, times(1)).sendFile(connection, manifest, ADDRESS, "확인서.pdf", "application/pdf", body);
        verify(events).publishEvent(new ConnectionUsed(5L, REVISION));
    }


    @Test
    @DisplayName("남의 파일은 확인 창을 열 수 없고, 남의 확인으로 보낼 수도 없다")
    void otherUsersFileAndTicketAreRefused() {
        assertCode(() -> sends.preview(OTHER, NOTES, FILE), ErrorCode.ARTIFACT_NOT_FOUND);
        UUID ticket = preview().ticket();
        assertCode(() -> sends.send(OTHER, ticket), ErrorCode.FILE_SEND_EXPIRED);
        verifyNotSent();

        assertThat(sends.send(USER, ticket).confirmed()).as("남이 눌러도 본인의 확인은 남는다").isTrue();
    }


    @Test
    @DisplayName("보냈는지 모르면 보냈다고 하지 않고 다시 보내지도 않는다")
    void unknownOutcomeIsNotReportedAsSent() {
        doThrow(new ConnectorExecutionUnknown()).when(verifier).sendFile(any(), any(), any(), any(), any(), any());
        UUID ticket = preview().ticket();

        assertThat(sends.send(USER, ticket)).isEqualTo(new FileSendResultView(false, ADDRESS));

        verify(verifier, times(1)).sendFile(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }


    @Test
    @DisplayName("확인한 뒤 연결한 계정이 바뀌거나 5분이 지나면 보내지 않고 다시 확인하게 한다")
    void changedAccountOrExpiredTicketIsRefused() {
        UUID changed = preview().ticket();
        when(verifier.ownAddress(connection, manifest)).thenReturn("another@example.com");
        assertCode(() -> sends.send(USER, changed), ErrorCode.FILE_SEND_EXPIRED);

        UUID late = preview().ticket();
        when(clock.instant()).thenReturn(NOW.plus(Duration.ofMinutes(5)));
        assertCode(() -> sends.send(USER, late), ErrorCode.FILE_SEND_EXPIRED);
        verifyNotSent();
    }


    @Test
    @DisplayName("서버가 주소를 확인한 뒤 보내기 전에 계정이 바뀌면 플러그인의 거절을 보냈다고 하지 않는다")
    void accountChangedAfterCheckIsNotSent() {
        doThrow(new ApiException(ErrorCode.CONNECTOR_FORBIDDEN, "changed"))
            .when(verifier).sendFile(any(), any(), eq(ADDRESS), any(), any(), any());
        UUID ticket = preview().ticket();

        assertCode(() -> sends.send(USER, ticket), ErrorCode.CONNECTOR_FORBIDDEN);

        verifyNoInteractions(events);
    }


    @Test
    @DisplayName("크기 상한을 넘는 파일과 여러 파일 묶음, 끊긴 연결은 보내기 전에 거절한다")
    void refusesBeforeSending() {
        when(manifest.fileSend()).thenReturn(new ConnectorFileSend("내 메모로 보내기", 2, "email"));
        assertCode(this::preview, ErrorCode.FILE_SEND_TOO_LARGE);
        vaulted(2);
        assertCode(this::preview, ErrorCode.VALIDATION_FAILED);
        vaulted(1);
        when(connection.status()).thenReturn(ConnectionStatus.DISCONNECTED);
        assertCode(this::preview, ErrorCode.CONNECTOR_NOT_FOUND);
        verify(verifier, never()).ownAddress(any(), any());
        verifyNotSent();
    }


    private FileSendPreviewView preview() {
        return sends.preview(USER, NOTES, FILE);
    }


    private void vaulted(int files) {
        when(finder.one(USER, FILE)).thenReturn(new ArtifactVaultEntry(
            new ArtifactVaultItem(FILE, "확인서.pdf", 3, files, NOW, null, null), null, null, false));
    }


    private void verifyNotSent() {
        verify(verifier, never()).sendFile(any(), any(), any(), any(), any(), any());
    }


    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
}
