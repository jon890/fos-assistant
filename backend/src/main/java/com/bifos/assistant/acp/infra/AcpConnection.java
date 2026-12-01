package com.bifos.assistant.acp.infra;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 런타임 프로세스 하나와 JSON-RPC 2.0 을 줄 단위로 주고받는다.
 *
 * <p>ACP 는 양쪽이 모두 요청을 보낸다. 우리가 보낸 요청의 답은 번호로 짝짓고, 런타임이 보낸 알림과 요청은 {@link AcpListener} 에게
 * 넘긴다. 읽는 스레드는 하나이고 듣는 쪽은 그 스레드에서 돈다.
 */
@Slf4j
final class AcpConnection {

    private static final int METHOD_NOT_FOUND = -32601;

    private final AcpTransport transport;
    private final JsonMapper mapper;
    private final AcpListener listener;
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    /** 가상 스레드가 프로세스 입력에 쓰다 막혀도 운반 스레드를 붙잡지 않게 monitor 대신 잠금을 쓴다. */
    private final ReentrantLock writing = new ReentrantLock();


    AcpConnection(AcpTransport transport, JsonMapper mapper, AcpListener listener) {
        this.transport = transport;
        this.mapper = mapper;
        this.listener = listener;
    }


    boolean alive() {
        return !closed.get();
    }


    /** 요청을 보낸다. 답이 오면 끝나고, 런타임이 오류로 답했거나 연결이 닫히면 {@link AcpException} 으로 끝난다. */
    CompletableFuture<JsonNode> request(String method, JsonNode params) {
        long id = ids.incrementAndGet();
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pending.put(id, future);
        ObjectNode frame = frame(method, params);
        frame.put("id", id);
        if (!write(frame) && pending.remove(id) != null) {
            future.completeExceptionally(new AcpException(null, "the runtime connection is closed"));
        }
        return future;
    }


    void notify(String method, JsonNode params) {
        write(frame(method, params));
    }


    /** 읽기를 끝낼 때까지 돈다. 부르는 쪽이 스레드를 정한다. */
    void readLoop() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(transport.fromAgent(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                dispatch(line);
            }
            if (!closed.get()) {
                // 런타임이 표준 출력을 닫았다. 프로세스의 종료 코드는 ProcessAcpLauncher 의 감시가 남긴다
                log.info("ACP 런타임이 출력을 닫았다(EOF) pending={}", pending.size());
            }
        } catch (IOException ex) {
            if (closed.get()) {
                // 우리가 닫아 프로세스를 끝내면 읽던 파이프가 닫혀 여기로 온다
                log.debug("닫은 ACP 연결의 읽기를 끝낸다 cause={}", AcpFailures.summary(ex));
            } else {
                log.warn("ACP 연결을 읽다가 끊겼다 pending={} cause={}", pending.size(), AcpFailures.summary(ex));
            }
        } catch (RuntimeException ex) {
            // 받은 메시지를 처리하다 난 우리 쪽 오류다. 메시지에 런타임이 보낸 내용이 섞일 수 있어 위치만 남긴다
            log.warn("ACP 메시지를 처리하다 읽기를 멈췄다 pending={} cause={}", pending.size(), AcpFailures.summary(ex));
            close();
        } finally {
            close(transport.ended());
        }
    }


    /** 우리가 연결을 닫는다. 프로세스도 끝낸다. */
    void close() {
        close(transport.destroy());
    }


    private void close(Runnable stopProcess) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        stopProcess.run();
        AcpException gone = new AcpException(null, "the runtime connection is closed");
        pending.values().forEach(future -> future.completeExceptionally(gone));
        pending.clear();
        listener.onClosed();
    }


    private void dispatch(String line) {
        JsonNode message;
        try {
            message = mapper.readTree(line);
        } catch (RuntimeException ex) {
            // 런타임이 표준 출력에 섞어 쓴 로그 줄이다. 내용은 남기지 않는다
            log.debug("JSON 이 아닌 줄을 버린다 length={}", line.length());
            return;
        }
        if (message == null || !message.isObject()) {
            return;
        }
        if (message.hasNonNull("method")) {
            String method = message.get("method").asString();
            if (message.has("id")) {
                reply(message.get("id"), method, message.path("params"));
            } else {
                listener.onNotification(method, message.path("params"));
            }
            return;
        }
        CompletableFuture<JsonNode> future = message.path("id").isNumber() ? pending.remove(message.get("id").asLong()) : null;
        if (future == null) {
            return;
        }
        JsonNode error = message.get("error");
        if (error != null && !error.isNull()) {
            future.completeExceptionally(new AcpException(
                error.path("code").isNumber() ? error.get("code").asInt() : null, error.path("message").asString("")));
        } else {
            future.complete(message.path("result"));
        }
    }


    private void reply(JsonNode id, String method, JsonNode params) {
        ObjectNode frame = mapper.createObjectNode().put("jsonrpc", "2.0");
        frame.set("id", id);
        JsonNode result = listener.onRequest(method, params);
        if (result == null) {
            frame.putObject("error").put("code", METHOD_NOT_FOUND).put("message", "method not supported");
        } else {
            frame.set("result", result);
        }
        write(frame);
    }


    private ObjectNode frame(String method, JsonNode params) {
        ObjectNode frame = mapper.createObjectNode().put("jsonrpc", "2.0").put("method", method);
        frame.set("params", params);
        return frame;
    }


    private boolean write(ObjectNode frame) {
        if (closed.get()) {
            return false;
        }
        try {
            byte[] bytes = (mapper.writeValueAsString(frame) + "\n").getBytes(StandardCharsets.UTF_8);
            writing.lock();
            try {
                transport.toAgent().write(bytes);
                transport.toAgent().flush();
            } finally {
                writing.unlock();
            }
            return true;
        } catch (IOException | RuntimeException ex) {
            log.warn("ACP 연결에 쓰지 못했다 method={} cause={}", frame.path("method").asString(""), AcpFailures.summary(ex));
            // 런타임이 입력을 닫았거나 프로세스가 끝났다. 우리가 끝낸 것으로 기록하지 않는다
            close(transport.ended());
            return false;
        }
    }
}
