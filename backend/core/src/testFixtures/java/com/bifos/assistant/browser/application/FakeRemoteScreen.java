package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서비스의 수락과 첫 붙음, 조작 확인을 보내고 지연과 단절을 재현한다. */
public final class FakeRemoteScreen implements BrowserRemoteScreen {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    public final AtomicInteger closed = new AtomicInteger();
    public volatile Runnable lost;
    public volatile Consumer<JsonNode> receive;
    public boolean autoAck = true;
    public boolean failConnect;
    public boolean rejectInput;
    public boolean skipAccept;
    public boolean framePull;
    public Target connected;


    @Override
    public Connection connect(Target target, Consumer<JsonNode> events, Runnable disconnected) {
        if (failConnect) {
            return new Unreachable("ConnectException");
        }
        connected = target;
        receive = events;
        lost = disconnected;
        return new Connected(new Channel() {
            @Override
            public void send(Map<String, ?> message) {
                sent.add(JSON.valueToTree(message));
                if ("open".equals(message.get("type"))) {
                    if (!skipAccept) {
                        emit(framePull ? Map.of("type", "accepted", "framePull", 1) : Map.of("type", "accepted"));
                    }
                    attach(1, "T1");
                } else if ("input".equals(message.get("type")) && autoAck) {
                    ack((Long)message.get("seq"), rejectInput ? "failed" : "done");
                }
            }


            @Override
            public void close(String reason) {
                closed.incrementAndGet();
            }
        });
    }


    public void emit(Map<String, ?> message) {
        receive.accept(JSON.valueToTree(message));
    }


    public void attach(long generation, String tabId) {
        emit(Map.of("type", "attached", "generation", generation, "tabId", tabId,
            "title", "첫 탭", "url", "https://example.com/", "popup", generation > 1));
    }


    public void ack(long seq, String result) {
        emit(Map.of("type", "ack", "seq", seq, "result", result));
    }


    public void frame(long generation, String data) {
        emit(Map.of("type", "frame", "generation", generation, "data", data, "width", 640, "height", 480));
    }


    public List<JsonNode> messages(String type) {
        return sent.stream().filter(m -> type.equals(m.path("type").asString())).toList();
    }


    public List<JsonNode> inputs(String type) {
        return messages("input").stream().map(m -> m.path("input")).filter(m -> type.equals(m.path("type").asString())).toList();
    }
}
