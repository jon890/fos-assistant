package com.bifos.assistant.browser.service.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.domain.ScreenCipher;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ScreenSocketTest {
    private final WebSocket socket = mock(WebSocket.class);
    private final List<JsonNode> events = new ArrayList<>();
    private final Runnable lost = mock(Runnable.class);
    private ScreenSocket stream;


    @BeforeEach
    void connect() {
        HttpClient client = mock(HttpClient.class);
        WebSocket.Builder builder = mock(WebSocket.Builder.class);
        when(client.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(), any())).thenReturn(CompletableFuture.completedFuture(socket));
        var request = new ServiceRequest(URI.create("ws://browser.test/v1/screen.stream"), "GET",
            Map.of(ServiceSignature.NONCE, "sample"), new byte[0], Duration.ofSeconds(5));
        stream = new ScreenSocket(client, request, new byte[32], events::add, lost);
    }


    @Test
    @DisplayName("여러 조각을 합쳐 봉인을 확인하고 재사용된 메시지는 한 번만 끊는다")
    void verifiesBeforeDelivering() {
        byte[] bytes = new ScreenCipher(new byte[32], "sample", "response").seal("{\"type\":\"accepted\"}".getBytes(StandardCharsets.UTF_8));
        stream.onBinary(socket, ByteBuffer.wrap(bytes, 0, 5), false);
        assertThat(events).isEmpty();
        stream.onBinary(socket, ByteBuffer.wrap(bytes, 5, bytes.length - 5), true);
        stream.onBinary(socket, ByteBuffer.wrap(bytes), true);
        stream.onClose(socket, 1000, "");
        assertThat(events).extracting(event -> event.path("type").asString()).containsExactly("accepted");
        verify(socket).abort();
        verify(lost).run();
    }


    @Test
    @DisplayName("큰 그림이 여러 조각으로 온 뒤 짧은 메시지가 오면 각각의 길이만큼만 봉인을 확인한다")
    void reusesBufferAcrossFrames() {
        var sender = new ScreenCipher(new byte[32], "sample", "response");
        String data = "x".repeat(80000);
        byte[] frame = sender.seal(("{\"data\":\"" + data + "\"}").getBytes(StandardCharsets.UTF_8));
        for (int start = 0; start < frame.length;) {
            int length = Math.min(7000, frame.length - start);
            stream.onBinary(socket, ByteBuffer.wrap(frame, start, length), start + length == frame.length);
            start += length;
        }
        stream.onBinary(socket, ByteBuffer.wrap(sender.seal("{}".getBytes(StandardCharsets.UTF_8))), true);
        assertThat(events).hasSize(2);
        assertThat(events.getFirst().path("data").asString()).isEqualTo(data);
        assertThat(events.getLast().isEmpty()).isTrue();
    }


    @Test
    @DisplayName("한 조각의 한글 확인 창은 UTF-8 로 받고 다른 문자 인코딩의 메시지는 거절한다")
    void acceptsOnlyUtf8() {
        var sender = new ScreenCipher(new byte[32], "sample", "response");
        String message = "{\"message\":\"확인\"}";
        stream.onBinary(socket, ByteBuffer.wrap(sender.seal(message.getBytes(StandardCharsets.UTF_8))), true);
        stream.onBinary(socket, ByteBuffer.wrap(sender.seal(message.getBytes(StandardCharsets.UTF_16LE))), true);
        assertThat(events).extracting(event -> event.path("message").asString()).containsExactly("확인");
        verify(lost).run();
    }


    @Test
    @DisplayName("느린 연결의 쓰기 상한을 넘기면 새 입력을 거절하고 종료 뒤 대기 중이던 입력은 전송하지 않는다")
    void boundsPendingWrites() {
        var first = new CompletableFuture<WebSocket>();
        when(socket.sendBinary(any(), eq(true))).thenReturn(first);
        Map<String, String> input = Map.of("type", "input");
        for (int i = 0; i < 128; i++) {
            stream.send(input);
        }
        assertThatThrownBy(() -> stream.send(input)).isInstanceOf(IllegalStateException.class);
        stream.close("stopped");
        first.complete(socket);
        verify(socket).abort();
        verify(socket).sendBinary(any(), eq(true));
    }
}
