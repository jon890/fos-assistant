package com.bifos.assistant.testsupport;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.acp.infra.AcpLauncher;
import com.bifos.assistant.acp.infra.AcpTransport;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ACP 로 말하는 가짜 런타임이다. 프로세스 대신 스레드와 파이프로 돌고, 2026-11-28 ZeroClaw 0.9.0 실측에서 본 프레임 모양으로 답한다.
 *
 * <p>prompt 마다 {@link Scenario} 가 돈다. 세션은 「디스크」 에 남아 프로세스를 다시 띄운 뒤에도 불러온다.
 */
public class FakeAcpAgent implements AcpLauncher {

    /** 불러오려는 세션이 없을 때 답하는 오류 코드다. */
    private static final int NOT_FOUND = -32002;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final List<Running> processes = new CopyOnWriteArrayList<>();
    private final Set<String> storedSessions = ConcurrentHashMap.newKeySet();
    private final List<JsonNode> received = new CopyOnWriteArrayList<>();
    private final List<String> launchedUnits = new CopyOnWriteArrayList<>();
    private final AtomicInteger sessionNumbers = new AtomicInteger();
    private volatile boolean imageCapable;
    private volatile boolean loadCapable = true;
    private volatile boolean silentOnStart;
    private volatile boolean failOnStart;
    private volatile Scenario scenario = turn -> turn.chunk("답").end("end_turn");


    /** prompt 한 번에 런타임이 하는 일이다. prompt 의 답을 돌려준다. */
    public interface Scenario {

        JsonNode run(Turn turn) throws Exception;
    }

    /** JSON-RPC 오류로 답하게 한다. */
    public static final class Failure extends Exception {

        private final int code;


        public Failure(int code, String message) {
            super(message);
            this.code = code;
        }
    }


    public void reset() {
        processes.forEach(Running::kill);
        processes.clear();
        storedSessions.clear();
        received.clear();
        launchedUnits.clear();
        sessionNumbers.set(0);
        imageCapable = false;
        loadCapable = true;
        silentOnStart = false;
        failOnStart = false;
        scenario = turn -> turn.chunk("답").end("end_turn");
    }


    public void scenario(Scenario scenario) {
        this.scenario = scenario;
    }


    public void imageCapable(boolean imageCapable) {
        this.imageCapable = imageCapable;
    }


    /** 켜면 initialize 에 답하지 않는다. 로그인 입력을 기다리며 멈춘 런타임을 흉내 낸다. */
    public void silentOnStart(boolean silentOnStart) {
        this.silentOnStart = silentOnStart;
    }


    /** 켜면 initialize 에 오류로 답하고 프로세스는 살아 있다. */
    public void failOnStart(boolean failOnStart) {
        this.failOnStart = failOnStart;
    }


    /** 아직 끝나지 않은 프로세스 수다. */
    public long aliveProcesses() {
        return processes.stream().filter(process -> !process.toClient.closed).count();
    }


    public void loadCapable(boolean loadCapable) {
        this.loadCapable = loadCapable;
    }


    /** 도는 프로세스를 모두 죽인다. 세션은 남는다. */
    public void killAll() {
        processes.forEach(Running::kill);
    }


    /** 세션 저장까지 잃게 한다. 다음에 불러오면 실패한다. */
    public void forgetSessions() {
        storedSessions.clear();
    }


    public List<String> launchedUnits() {
        return List.copyOf(launchedUnits);
    }


    /** 그 메서드로 받은 요청과 알림의 params 다. */
    public List<JsonNode> received(String method) {
        return received.stream()
            .filter(frame -> method.equals(frame.path("method").asString("")))
            .map(frame -> frame.path("params"))
            .toList();
    }


    @Override
    public AcpTransport launch(AcpProperties.Launch launch, String unit) {
        launchedUnits.add(unit);
        Running running = new Running();
        processes.add(running);
        Thread.ofPlatform().daemon().name("fake-acp-" + unit).start(running::serve);
        return new AcpTransport(running.toClient.in, running.fromClient.out, running::kill);
    }


    /**
     * 메모리 안의 한 방향 바이트 통로다. 큐로 기다려, 읽는 가상 스레드가 운반 스레드를 붙잡지 않는다. 코어가 적은 CI 에서 OS 파이프를
     * 읽는 가상 스레드 여럿이 운반 스레드를 모두 붙잡아 멈춘 적이 있다.
     */
    private static final class Channel {

        private static final byte[] END = new byte[0];

        private final LinkedBlockingQueue<byte[]> chunks = new LinkedBlockingQueue<>();
        private volatile boolean closed;

        private final InputStream in = new InputStream() {
            private byte[] current = END;
            private int position;


            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }


            @Override
            public int read(byte[] target, int offset, int length) throws IOException {
                while (position >= current.length) {
                    try {
                        current = chunks.take();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException(ex);
                    }
                    position = 0;
                    if (current == END) {
                        chunks.add(END);
                        return -1;
                    }
                }
                int count = Math.min(length, current.length - position);
                System.arraycopy(current, position, target, offset, count);
                position += count;
                return count;
            }
        };

        private final OutputStream out = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                write(new byte[] {(byte)value}, 0, 1);
            }


            @Override
            public void write(byte[] source, int offset, int length) throws IOException {
                if (closed) {
                    throw new IOException("closed");
                }
                if (length > 0) {
                    chunks.add(Arrays.copyOfRange(source, offset, offset + length));
                }
            }
        };


        private void close() {
            closed = true;
            chunks.add(END);
        }
    }

    /** 시나리오가 런타임 쪽에서 쓰는 손잡이다. */
    public final class Turn {

        private final Running process;
        private final String sessionId;
        private final JsonNode params;


        private Turn(Running process, JsonNode params) {
            this.process = process;
            this.sessionId = params.path("sessionId").asString("");
            this.params = params;
        }


        public JsonNode params() {
            return params;
        }


        public Turn chunk(String text) {
            ObjectNode update = mapper.createObjectNode().put("sessionUpdate", "agent_message_chunk");
            update.putObject("content").put("type", "text").put("text", text);
            return update(update);
        }


        public Turn toolCall(String toolCallId, String title, String query) {
            ObjectNode update = mapper.createObjectNode()
                .put("sessionUpdate", "tool_call").put("toolCallId", toolCallId).put("title", title)
                .put("kind", "search").put("status", "pending");
            update.putObject("rawInput").put("query", query);
            return update(update);
        }


        public Turn toolDone(String toolCallId, String status) {
            return update(mapper.createObjectNode()
                .put("sessionUpdate", "tool_call_update").put("toolCallId", toolCallId).put("status", status));
        }


        public Turn update(ObjectNode update) {
            ObjectNode params = mapper.createObjectNode().put("sessionId", sessionId);
            params.set("update", update);
            process.send(mapper.createObjectNode().put("jsonrpc", "2.0").put("method", "session/update")
                .set("params", params));
            return this;
        }


        /** 권한을 묻고 답을 기다린다. 선택지는 한 번 허용과 한 번 거절이다. */
        public JsonNode askPermission(String toolCallId, String title) throws Exception {
            ObjectNode params = mapper.createObjectNode().put("sessionId", sessionId);
            params.putObject("toolCall").put("toolCallId", toolCallId).put("title", title).put("status", "pending");
            params.putArray("options")
                .add(mapper.createObjectNode().put("optionId", "allow").put("name", "Allow").put("kind", "allow_once"))
                .add(mapper.createObjectNode().put("optionId", "reject").put("name", "Reject").put("kind", "reject_once"));
            return process.ask("session/request_permission", params).get(10, TimeUnit.SECONDS);
        }


        /** 중지 알림이 올 때까지 기다린다. */
        public Turn awaitCancel() throws Exception {
            process.cancelled.computeIfAbsent(sessionId, id -> new CompletableFuture<>()).get(10, TimeUnit.SECONDS);
            return this;
        }


        /** 프로세스가 죽는다. prompt 는 답 없이 끊긴다. */
        public JsonNode die() {
            process.kill();
            return null;
        }


        public JsonNode end(String stopReason) {
            return mapper.createObjectNode().put("stopReason", stopReason);
        }
    }

    private final class Running {

        private final Channel fromClient = new Channel();
        private final Channel toClient = new Channel();
        private final OutputStream out = toClient.out;
        private final Map<Long, CompletableFuture<JsonNode>> asked = new ConcurrentHashMap<>();
        private final Map<String, CompletableFuture<Void>> cancelled = new ConcurrentHashMap<>();
        private final AtomicInteger askIds = new AtomicInteger(1000);


        private void serve() {
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(fromClient.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    handle(mapper.readTree(line));
                }
            } catch (IOException | RuntimeException expected) {
                // 죽인 프로세스의 파이프가 닫혔다
            }
        }


        private void handle(JsonNode frame) {
            if (!frame.hasNonNull("method")) {
                CompletableFuture<JsonNode> future = asked.remove(frame.path("id").asLong());
                if (future != null) {
                    future.complete(frame.path("result"));
                }
                return;
            }
            received.add(frame);
            JsonNode params = frame.path("params");
            switch (frame.get("method").asString()) {
                case "initialize" -> {
                    if (silentOnStart) {
                        return;
                    }
                    if (failOnStart) {
                        respond(frame, null, new Failure(-32603, "not ready"));
                        return;
                    }
                    ObjectNode result = mapper.createObjectNode().put("protocolVersion", 1);
                    result.putObject("agentCapabilities").put("loadSession", loadCapable)
                        .putObject("promptCapabilities").put("image", imageCapable);
                    respond(frame, result, null);
                }
                case "session/new" -> {
                    String id = "session-" + sessionNumbers.incrementAndGet();
                    storedSessions.add(id);
                    respond(frame, mapper.createObjectNode().put("sessionId", id), null);
                }
                case "session/load" -> {
                    String id = params.path("sessionId").asString("");
                    if (storedSessions.contains(id)) {
                        // 실측한 런타임은 불러올 때 앞 대화를 되풀이해 보낸다
                        new Turn(this, params).chunk("앞 대화 되풀이");
                        respond(frame, mapper.nullNode(), null);
                    } else {
                        respond(frame, null, new Failure(NOT_FOUND, "session not found"));
                    }
                }
                case "session/prompt" -> Thread.ofPlatform().daemon().start(() -> {
                    try {
                        JsonNode result = scenario.run(new Turn(this, params));
                        if (result != null) {
                            respond(frame, result, null);
                        }
                    } catch (Failure failure) {
                        respond(frame, null, failure);
                    } catch (Exception ex) {
                        respond(frame, null, new Failure(-32603, ex.toString()));
                    }
                });
                case "session/cancel" -> cancelled
                    .computeIfAbsent(params.path("sessionId").asString(""), id -> new CompletableFuture<>())
                    .complete(null);
                default -> respond(frame, null, new Failure(-32601, "method not found"));
            }
        }


        private CompletableFuture<JsonNode> ask(String method, JsonNode params) {
            long id = askIds.incrementAndGet();
            CompletableFuture<JsonNode> future = new CompletableFuture<>();
            asked.put(id, future);
            ObjectNode frame = mapper.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
            frame.set("params", params);
            send(frame);
            return future;
        }


        private void respond(JsonNode request, JsonNode result, Failure failure) {
            if (!request.has("id")) {
                return;
            }
            ObjectNode frame = mapper.createObjectNode().put("jsonrpc", "2.0");
            frame.set("id", request.get("id"));
            if (failure == null) {
                frame.set("result", result);
            } else {
                frame.putObject("error").put("code", failure.code).put("message", failure.getMessage());
            }
            send(frame);
        }


        private synchronized void send(JsonNode frame) {
            try {
                out.write((mapper.writeValueAsString(frame) + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException | RuntimeException expected) {
                // 죽인 프로세스다
            }
        }


        private void kill() {
            toClient.close();
            fromClient.close();
        }
    }
}
