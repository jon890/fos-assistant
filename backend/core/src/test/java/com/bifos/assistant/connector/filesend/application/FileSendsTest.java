package com.bifos.assistant.connector.filesend.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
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
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.connector.filesend.application.service.FileSelfSends;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSendArguments;
import com.bifos.assistant.mcp.tool.file.application.service.McpFileSpaceSendTool;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.connector.filesend.application.support.FileSendOnce;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.domain.ConnectorFileSend;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

class FileSendsTest {
    private static final long USER = 7L;
    private static final long OTHER = 8L;
    private static final long FILE = 31L;
    private static final String NOTES = "demo-notes";
    private static final String ADDRESS = "member@example.com";
    private static final String PRESS = "press-1";
    private static final FileSent SENT = new FileSent(true, false, ADDRESS, "확인서.pdf");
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
        connections, manifests, catalog, verifier, limiter, vault, finder, new FileSendOnce(clock), events);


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
    @DisplayName("파일 보내기를 선언한 플러그인을 연결한 사용자에게만 보내기 단추를 준다. 비서에게는 목록을 읽지 못한 것을 연결이 없다고 하지 않는다")
    void targetsNeedReadyConnectionAndDeclaration() {
        assertThat(sends.targets(USER)).containsExactly(new FileSendTargetView(NOTES, "내 메모로 보내기", 3L));

        when(manifest.fileSend()).thenReturn(null);
        assertThat(sends.targets(USER)).isEmpty();
        assertThat(sends.targets(OTHER)).isEmpty();

        when(catalog.manifests()).thenThrow(new IllegalStateException("catalog"));
        assertThat(sends.targets(USER)).as("플러그인 목록을 읽지 못해도 대화 화면은 열린다").isEmpty();
        assertThatThrownBy(() -> sends.knownTargets(USER)).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("같은 누르기가 되풀이되면 한 번만 보내고 앞선 결과를 주며, 새로 누르면 다시 보낸다")
    void repeatedRequestSendsOnce() {
        assertThat(send(PRESS)).isEqualTo(SENT);
        assertThat(send(PRESS)).as("이번에 새로 보내지 않았다고 표시한다").isEqualTo(SENT.again());

        verifySent(1);
        verify(events).publishEvent(new ConnectionUsed(5L, REVISION));

        send("press-2");
        verifySent(2);
    }


    @Test
    @DisplayName("보내는 중에 같은 요청이 겹쳐 오면 기다렸다가 같은 결과를 받고 한 번만 보낸다")
    void overlappingRequestWaitsForTheSameResult() throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> {
            sending.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(verifier).sendFile(any(), any(), any(), any(), any(), any());

        CompletableFuture<FileSent> first = CompletableFuture.supplyAsync(() -> send(PRESS));
        assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<FileSent> second = CompletableFuture.supplyAsync(() -> send(PRESS));
        release.countDown();

        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(SENT);
        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(SENT.again());
        verifySent(1);
    }


    @Test
    @DisplayName("남의 파일과 지운 파일은 같은 없음으로 거절하고 주소도 읽지 않는다")
    void otherUsersFileIsRefusedLikeMissing() {
        assertCode(() -> sends.send(OTHER, NOTES, FILE, PRESS), ErrorCode.ARTIFACT_NOT_FOUND);
        verify(verifier, never()).ownAddress(any(), any());
        verifySent(0);
    }


    @Test
    @DisplayName("보냈는지 모르면 보냈다고 하지 않고, 같은 요청이 다시 와도 다시 보내지 않는다")
    void unknownOutcomeIsNotReportedAsSentNorRetried() {
        doThrow(new ConnectorExecutionUnknown()).when(verifier).sendFile(any(), any(), any(), any(), any(), any());

        assertThat(send(PRESS)).isEqualTo(new FileSent(false, false, ADDRESS, "확인서.pdf"));
        assertThat(send(PRESS)).isEqualTo(new FileSent(false, true, ADDRESS, "확인서.pdf"));
        verifySent(1);

        doThrow(new IllegalStateException("broken answer")).when(verifier).sendFile(any(), any(), any(), any(), any(), any());
        assertThat(send("press-2").confirmed()).as("보내기를 시작한 뒤의 알 수 없는 실패도 모르는 것이다").isFalse();
        verifyNoInteractions(events);
    }


    @ParameterizedTest(name = "첫 결과를 모름={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("같은 질문의 두 실행이 비서 도구로 같은 파일을 보내면 메일은 한 번만 가고, 새 질문이면 다시 간다")
    void retriedQuestionMailsOnce(boolean unknown) {
        if (unknown) {
            doThrow(new ConnectorExecutionUnknown()).when(verifier).sendFile(any(), any(), any(), any(), any(), any());
        }
        ExecutionQuestions questions = mock(ExecutionQuestions.class);
        when(questions.messageIdOf(40L)).thenReturn(Optional.of(500L));
        when(questions.messageIdOf(60L)).thenReturn(Optional.of(500L));
        when(questions.messageIdOf(80L)).thenReturn(Optional.of(501L));
        AgentService agents = mock(AgentService.class);
        Agent agent = mock(Agent.class);
        when(agent.acceptsAttachmentsFrom(USER)).thenReturn(true);
        when(agents.findById(9L)).thenReturn(Optional.of(agent));
        McpFileSpaceSendTool tool = new McpFileSpaceSendTool(new FileSelfSends(sends), agents, mock(UnattendedOrigins.class), questions);

        String first = tool.call(callerOf(40L), new FileSpaceSendArguments("31", null)).text();
        String retried = tool.call(callerOf(60L), new FileSpaceSendArguments("31", null)).text();

        verifySent(1);
        assertThat(first).contains("\"confirmed\":" + !unknown, "\"already\":false");
        assertThat(retried).contains("\"confirmed\":" + !unknown, "\"already\":true");

        tool.call(callerOf(80L), new FileSpaceSendArguments("31", null));
        verifySent(2);
    }


    private static McpCaller callerOf(long rootId) {
        McpCaller caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
        when(caller.user().id()).thenReturn(USER);
        when(caller.originExecution().agentId()).thenReturn(9L);
        when(caller.originExecution().treeRootId()).thenReturn(rootId);
        return caller;
    }


    @Test
    @DisplayName("계정이 바뀌었으면 보내기 직전에 읽은 새 본인 주소로만 보낸다")
    void sendsToTheAddressReadRightBeforeSending() {
        send(PRESS);
        when(verifier.ownAddress(connection, manifest)).thenReturn("another@example.com");

        assertThat(send("press-2").address()).isEqualTo("another@example.com");

        verify(verifier).sendFile(connection, manifest, "another@example.com", "확인서.pdf", "application/pdf", body);
    }


    @Test
    @DisplayName("주소를 읽은 뒤 계정이 바뀌면 플러그인의 거절을 보냈다고 하지 않고, 보내지 않은 것이 분명하니 다시 부르면 보낸다")
    void accountChangedAfterCheckIsNotSent() {
        doThrow(new ApiException(ErrorCode.CONNECTOR_FORBIDDEN, "changed")).doNothing()
            .when(verifier).sendFile(any(), any(), eq(ADDRESS), any(), any(), any());

        assertCode(() -> send(PRESS), ErrorCode.CONNECTOR_FORBIDDEN);
        verifyNoInteractions(events);

        assertThat(send(PRESS)).isEqualTo(SENT);
    }


    @Test
    @DisplayName("하루가 지난 보내기는 잊는다")
    void forgetsAfterADay() {
        send(PRESS);
        when(clock.instant()).thenReturn(NOW.plus(Duration.ofDays(1)).minusSeconds(1));
        send(PRESS);
        verifySent(1);

        when(clock.instant()).thenReturn(NOW.plus(Duration.ofDays(1)));
        send(PRESS);
        verifySent(2);
    }


    @Test
    @DisplayName("상한과 같은 크기는 보내고, 넘는 파일과 여러 파일 묶음, 끊긴 연결은 보내기 전에 거절한다")
    void refusesBeforeSending() {
        when(manifest.fileSend()).thenReturn(new ConnectorFileSend("내 메모로 보내기", 2, "email"));
        assertCode(() -> send(PRESS), ErrorCode.FILE_SEND_TOO_LARGE);
        vaulted(2);
        assertCode(() -> send(PRESS), ErrorCode.VALIDATION_FAILED);
        vaulted(1);
        when(connection.status()).thenReturn(ConnectionStatus.DISCONNECTED);
        assertCode(() -> send(PRESS), ErrorCode.CONNECTOR_NOT_FOUND);
        verify(verifier, never()).ownAddress(any(), any());
        verifySent(0);

        when(connection.status()).thenReturn(ConnectionStatus.READY);
        when(manifest.fileSend()).thenReturn(new ConnectorFileSend("내 메모로 보내기", 3, "email"));
        assertThat(send(PRESS)).as("상한과 같은 크기").isEqualTo(SENT);
    }


    private FileSent send(String attempt) {
        return sends.send(USER, NOTES, FILE, attempt);
    }


    private void vaulted(int files) {
        when(finder.one(USER, FILE)).thenReturn(new ArtifactVaultEntry(
            new ArtifactVaultItem(FILE, "확인서.pdf", 3, files, NOW, null, null), null, null, false));
    }


    private void verifySent(int times) {
        verify(verifier, times(times)).sendFile(any(), any(), any(), any(), any(), any());
    }


    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
}
