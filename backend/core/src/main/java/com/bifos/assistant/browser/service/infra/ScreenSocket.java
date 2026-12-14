package com.bifos.assistant.browser.service.infra;

import com.bifos.assistant.browser.domain.BrowserRemoteScreen.Channel;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.domain.ScreenCipher;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 메시지 조각을 한도 안에서 모으고, 쓰기는 앞 쓰기가 끝난 뒤에만 시작한다. */
final class ScreenSocket implements WebSocket.Listener, Channel {
    private static final JsonMapper JSON = JsonMapper.builder(
        JsonFactory.builder().disable(TokenStreamFactory.Feature.CHARSET_DETECTION).build()).build();
    private static final int MAX_EVENT = 4 * 1024 * 1024;
    private static final int MAX_PENDING = 128;
    private byte[] fragments = new byte[16 * 1024];
    private int length;
    private final ScreenCipher inbound;
    private final ScreenCipher outbound;
    private final Consumer<JsonNode> receive;
    private final Runnable lost;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean aborted;
    private final AtomicInteger pending = new AtomicInteger();
    private final WebSocket socket;
    private CompletableFuture<WebSocket> tail;


    ScreenSocket(HttpClient client, ServiceRequest request, byte[] key, Consumer<JsonNode> receive, Runnable lost) {
        String nonce = request.headers().get(ServiceSignature.NONCE);
        ServiceOperation operation = request.uri().getPath().equals(ServiceOperation.LOGIN_WATCH.path())
            ? ServiceOperation.LOGIN_WATCH : ServiceOperation.SCREEN_STREAM;
        inbound = new ScreenCipher(key, nonce, "response", operation);
        outbound = new ScreenCipher(key, nonce, "request", operation);
        this.receive = receive;
        this.lost = lost;
        WebSocket.Builder builder = client.newWebSocketBuilder().connectTimeout(request.timeout());
        request.headers().forEach(builder::header);
        socket = builder.buildAsync(request.uri(), this).join();
        tail = CompletableFuture.completedFuture(socket);
        socket.request(1);
    }


    @Override
    public void onOpen(WebSocket webSocket) {
        // 생성자가 연결을 저장하고 나서 첫 메시지를 요청한다.
    }


    @Override
    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
        try {
            if (data.remaining() > MAX_EVENT - length) {
                throw new IllegalArgumentException("oversized screen event");
            }
            // 리스너는 조각을 차례로 받는다. 연결마다 버퍼를 하나만 키우고 매번 메시지 전체를 다시 복사하지 않는다.
            int size = length + data.remaining();
            if (size > fragments.length) {
                fragments = Arrays.copyOf(fragments, Math.min(MAX_EVENT, Math.max(size, fragments.length * 2)));
            }
            data.get(fragments, length, data.remaining());
            length = size;
            if (last) {
                byte[] plain = inbound.open(fragments, length);
                length = 0;
                try {
                    receive.accept(JSON.readTree(plain));
                } finally {
                    Arrays.fill(plain, (byte)0);
                }
            }
            webSocket.request(1);
        } catch (RuntimeException ex) {
            fail(webSocket);
        }
        return null;
    }


    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence text, boolean last) {
        fail(webSocket);
        return null;
    }


    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int status, String reason) {
        fail(webSocket);
        return null;
    }


    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        fail(webSocket);
    }


    private void fail(WebSocket webSocket) {
        if (closed.compareAndSet(false, true)) {
            aborted = true;
            webSocket.abort();
            lost.run();
        }
    }


    @Override
    public synchronized void send(Map<String, ?> message) {
        if (closed.get() || pending.get() >= MAX_PENDING) {
            throw new IllegalStateException("screen socket unavailable");
        }
        enqueue(message);
    }


    private void enqueue(Map<String, ?> message) {
        byte[] bytes = outbound.seal(JSON.writeValueAsBytes(message));
        if (bytes.length > 65536) {
            throw new IllegalArgumentException("oversized screen request");
        }
        pending.incrementAndGet();
        tail = tail.thenCompose(ws -> {
            if (aborted) {
                throw new IllegalStateException("screen socket closed");
            }
            return ws.sendBinary(ByteBuffer.wrap(bytes), true);
        })
            .orTimeout(1, TimeUnit.SECONDS);
        tail.whenComplete((ws, error) -> {
            pending.decrementAndGet();
            if (error != null) {
                fail(socket);
            }
        });
    }


    @Override
    public synchronized void close(String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (reason == null || pending.get() > 0) {
            aborted = true;
            socket.abort();
            return;
        }
        enqueue(Map.of("type", "close", "reason", reason));
        tail.thenCompose(ws -> ws.sendClose(WebSocket.NORMAL_CLOSURE, ""))
            .orTimeout(1, TimeUnit.SECONDS).whenComplete((ws, error) -> socket.abort());
    }
}
