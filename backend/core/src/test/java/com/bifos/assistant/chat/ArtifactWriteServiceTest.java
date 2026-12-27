package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteResult;
import com.bifos.assistant.chat.artifact.application.ArtifactWriteService;
import com.bifos.assistant.chat.artifact.application.ChatArtifactWriter;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.artifact.config.ArtifactProperties;
import com.bifos.assistant.chat.artifact.infra.ArtifactSourceFetcher;
import com.bifos.assistant.chat.artifact.config.ArtifactSourceProperties;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

/** 결과물 본문 요청이 대화 주인 확인 뒤에만 저장소에 닿는지 확인한다. */
class ArtifactWriteServiceTest {

    private static final CurrentUser USER = new CurrentUser(1L, "dad@example.com", "아빠", 1L, UserRole.ADMIN);


    @Test
    @DisplayName("본인 대화의 HTML 본문을 UTF 8 크기로 저장한다")
    void savesOwnHtmlBodyWithUtf8Size() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        when(conversation.id()).thenReturn(42L);
        when(store.write(42L, "test/index.html", "한글".getBytes(StandardCharsets.UTF_8)))
            .thenReturn(6L);

        ArtifactWriteResult result = new ArtifactWriteService(access, store, fetcher(), mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class))
            .write(USER, 7L, new ArtifactWriteRequest(publicId, "test/index.html", "한글", null, null, null));

        assertThat(result).isEqualTo(new ArtifactWriteResult("test/index.html", 6L));
    }


    @Test
    @DisplayName("빈 본문과 정확히 5MiB 본문은 받고 한글로 초과하면 저장하지 않는다")
    void acceptsEmptyAndExactly5MiBBodyButRejectsKoreanOverflow() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        when(conversation.id()).thenReturn(42L);
        when(store.write(42L, "a.css", new byte[0])).thenReturn(0L);
        byte[] exactLimit = new byte[5 * 1024 * 1024];
        when(store.write(42L, "b.css", exactLimit)).thenReturn((long)exactLimit.length);
        ArtifactWriteService service = new ArtifactWriteService(access, store, fetcher(), mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class));

        assertThat(service.write(USER, 7L, new ArtifactWriteRequest(publicId, "a.css", "", null, null, null))
            .byteSize())
                .isZero();
        assertThat(service.write(
            USER,
            7L,
            new ArtifactWriteRequest(
                publicId, "b.css", new String(exactLimit, StandardCharsets.ISO_8859_1), null, null, null))
            .byteSize())
                .isEqualTo(exactLimit.length);
        assertThatThrownBy(() -> service.write(
            USER, 7L, new ArtifactWriteRequest(publicId, "c.css", "가".repeat((5 * 1024 * 1024 / 3) + 1), null, null, null)))
                .isInstanceOfSatisfying(
                    ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("없는 대화는 저장소를 부르지 않는다")
    void doesNotCallStoreForMissingConversation() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "missing"));

        assertThatThrownBy(() -> new ArtifactWriteService(access, store, fetcher(), mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class))
            .write(
                USER,
                7L,
                new ArtifactWriteRequest(publicId, "a.png", null, "https://images.example.com/a.png", null, null)))
                    .isInstanceOfSatisfying(
                        ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));

        verifyNoInteractions(store);
    }


    @Test
    @DisplayName("URL 방식과 HTML CSS 밖의 본문은 저장하지 않는다")
    void rejectsUrlMethodAndBodiesOutsideHtmlCss() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        ArtifactWriteService service = new ArtifactWriteService(access, store, fetcher(), mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class));

        assertThatThrownBy(() -> service.write(
            USER, 7L, new ArtifactWriteRequest(publicId, "a.html", "본문", "https://example.com/a.html", null, null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.write(USER, 7L, new ArtifactWriteRequest(publicId, "a.svg", "본문", null, null, null)))
            .isInstanceOf(ApiException.class);

        verify(access, Mockito.times(2)).requireOwn(USER, publicId);
        verifyNoInteractions(store);
    }


    @Test
    @DisplayName("render draft의 스티커 URL을 그대로 내려받아 본인 대화에 저장한다")
    void writesUnmodifiedRenderDraftStickerUrlToOwnConversation() throws Exception {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        when(conversation.id()).thenReturn(42L);
        byte[] image = {1, 2, 3};
        when(store.write(42L, "a.png", image)).thenReturn(3L);
        ArtifactSourceFetcher source = new ArtifactSourceFetcher(
            new ArtifactSourceProperties(List.of("storep-phinf.pstatic.net"), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")},
            (address, host, uri, connect, read, cancellation) -> {
                assertThat(host).isEqualTo("storep-phinf.pstatic.net");
                assertThat(uri.toString()).isEqualTo(
                    "https://storep-phinf.pstatic.net/ogq_abc123/original_4.png?type=p100_100");
                return new PinnedResponse(
                    200,
                    Map.of("content-type", "image/png", "content-length", "3"),
                    new ByteArrayInputStream(image));
            });

        assertThat(new ArtifactWriteService(access, store, source, mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class))
            .write(
                USER,
                7L,
                new ArtifactWriteRequest(publicId, "a.png", null,
                    "https://storep-phinf.pstatic.net/ogq_abc123/original_4.png?type=p100_100", null, null)))
                        .isEqualTo(new ArtifactWriteResult("a.png", 3L));
    }


    @Test
    @DisplayName("URL 경로가 대화 폴더를 벗어나면 DNS 전에 거절한다")
    void rejectsUrlPathEscapingConversationFolderBeforeDns() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        ArtifactSourceFetcher source = new ArtifactSourceFetcher(
            new ArtifactSourceProperties(List.of("images.example.com"), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            host -> {
                throw new AssertionError("DNS must not run");
            },
            (address, host, uri, connect, read, cancellation) -> {
                throw new AssertionError("transport must not run");
            });

        assertThatThrownBy(() -> new ArtifactWriteService(access, store, source, mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class))
            .write(
                USER,
                7L,
                new ArtifactWriteRequest(
                    publicId, "../a.png", null, "https://images.example.com/a.png", null, null)))
                        .isInstanceOfSatisfying(
                            ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(store);
    }


    @Test
    @DisplayName("접근할 수 없는 대화의 URL은 DNS 조회와 파일 쓰기를 하지 않는다")
    void skipsDnsAndFileWriteForUrlOfInaccessibleConversation() {
        ConversationAccess access = mock(ConversationAccess.class);
        ArtifactStore store = mock(ArtifactStore.class);
        AtomicInteger dnsCalls = new AtomicInteger();
        ArtifactSourceFetcher source = new ArtifactSourceFetcher(
            new ArtifactSourceProperties(List.of("images.example.com"), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            host -> {
                dnsCalls.incrementAndGet();
                throw new AssertionError("DNS must not run");
            },
            (address, host, uri, connect, read, cancellation) -> {
                throw new AssertionError("transport must not run");
            });
        ArtifactWriteService service = new ArtifactWriteService(access, store, source, mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class));

        for (UUID publicId : List.of(UUID.randomUUID(), UUID.randomUUID())) {
            when(access.requireOwn(USER, publicId))
                .thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "missing"));
            assertThatThrownBy(() -> service.write(
                USER,
                7L,
                new ArtifactWriteRequest(publicId, "a.png", null, "https://images.example.com/a.png", null, null)))
                    .isInstanceOfSatisfying(
                        ApiException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        }

        assertThat(dnsCalls).hasValue(0);
        verifyNoInteractions(store);
    }


    @Test
    @DisplayName("URL 다운로드가 실패하면 기존 파일을 보존한다")
    void keepsExistingFileWhenUrlDownloadFails(@TempDir Path root) throws Exception {
        ConversationAccess access = mock(ConversationAccess.class);
        Conversation conversation = mock(Conversation.class);
        UUID publicId = UUID.randomUUID();
        when(access.requireOwn(USER, publicId)).thenReturn(conversation);
        when(conversation.id()).thenReturn(42L);
        ArtifactStore store = new ArtifactStore(new ArtifactProperties(root.toString(), "/agent/artifacts", 30, 20_971_520L));
        store.write(42L, "a.png", new byte[] {1, 2, 3});
        ArtifactSourceFetcher source = new ArtifactSourceFetcher(
            new ArtifactSourceProperties(List.of("images.example.com"), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")},
            (address, host, uri, connect, read, cancellation) -> {
                throw new IOException("download failed");
            });

        assertThatThrownBy(() -> new ArtifactWriteService(access, store, source, mock(ArtifactVaultMeta.class), mock(ChatArtifactWriter.class))
            .write(
                USER,
                7L,
                new ArtifactWriteRequest(publicId, "a.png", null, "https://images.example.com/a.png", null, null)))
                    .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        assertThat(Files.readAllBytes(root.resolve("42/a.png"))).containsExactly(1, 2, 3);
        try (var files = Files.list(root.resolve("42"))) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactly("a.png");
        }
    }


    private static ArtifactSourceFetcher fetcher() {
        return new ArtifactSourceFetcher(
            new ArtifactSourceProperties(List.of(), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30)),
            host -> new InetAddress[0],
            (address, host, source, connectTimeout, readTimeout, cancellation) -> {
                throw new IOException("unused");
            });
    }
}
