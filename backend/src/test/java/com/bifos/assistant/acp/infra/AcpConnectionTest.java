package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 런타임과의 연결이 끝나는 길마다 원인이 로그에 남는지 본다. */
class AcpConnectionTest {

    private final AcpObservationLogs logs = new AcpObservationLogs(AcpConnection.class);
    private final JsonMapper mapper = JsonMapper.builder().build();


    @AfterEach
    void tearDown() {
        logs.close();
    }


    @Test
    @DisplayName("런타임이 출력을 닫으면 EOF 와 기다리던 요청 수를 INFO 로 남기고 연결을 닫는다")
    void logsEndOfStream() {
        AcpConnection connection = connection(new ByteArrayInputStream(new byte[0]), listener(false));

        connection.readLoop();

        assertThat(logs.messages(Level.INFO)).containsExactly("ACP 런타임이 출력을 닫았다(EOF) pending=0");
        assertThat(connection.alive()).isFalse();
    }


    @Test
    @DisplayName("받은 메시지를 처리하다 오류가 나면 예외의 위치를 WARN 으로 남기고 메시지는 남기지 않는다")
    void logsListenerFailureWithLocation() {
        byte[] line = "{\"jsonrpc\":\"2.0\",\"method\":\"session/update\",\"params\":{}}\n".getBytes(StandardCharsets.UTF_8);
        AcpConnection connection = connection(new ByteArrayInputStream(line), listener(true));

        connection.readLoop();

        assertThat(logs.messages(Level.WARN)).singleElement().asString()
            .startsWith("ACP 메시지를 처리하다 읽기를 멈췄다 pending=0 cause=IllegalStateException@AcpConnectionTest.java:")
            .doesNotContain("secret");
        assertThat(connection.alive()).isFalse();
    }


    @Test
    @DisplayName("열린 연결의 읽기가 끊기면 예외 종류를 WARN 으로 남긴다")
    void logsReadFailure() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("token=secret");
            }
        };
        AcpConnection connection = connection(broken, listener(false));

        connection.readLoop();

        assertThat(logs.messages(Level.WARN)).singleElement().asString()
            .startsWith("ACP 연결을 읽다가 끊겼다 pending=0 cause=IOException")
            .doesNotContain("secret");
    }


    @Test
    @DisplayName("런타임이 출력을 닫아 끝난 연결은 우리가 끝낸 것으로 프로세스를 치우지 않는다")
    void endsWithoutMarkingStoppedByUs() {
        AtomicInteger destroyed = new AtomicInteger();
        AtomicInteger ended = new AtomicInteger();
        AcpConnection connection = new AcpConnection(new AcpTransport(new ByteArrayInputStream(new byte[0]),
            new ByteArrayOutputStream(), destroyed::incrementAndGet, ended::incrementAndGet), mapper, listener(false));

        connection.readLoop();
        connection.close();

        assertThat(ended).hasValue(1);
        assertThat(destroyed).hasValue(0);
    }


    @Test
    @DisplayName("런타임 입력에 쓰지 못하면 보내던 메서드와 예외 종류를 WARN 으로 남기고 런타임이 끝난 것으로 닫는다")
    void logsWriteFailure() {
        AtomicInteger destroyed = new AtomicInteger();
        AtomicInteger ended = new AtomicInteger();
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw new IOException("token=secret");
            }
        };
        AcpConnection connection = new AcpConnection(new AcpTransport(new ByteArrayInputStream(new byte[0]), broken,
            destroyed::incrementAndGet, ended::incrementAndGet), mapper, listener(false));

        connection.notify("session/cancel", mapper.createObjectNode());

        assertThat(logs.messages(Level.WARN)).singleElement().asString()
            .startsWith("ACP 연결에 쓰지 못했다 method=session/cancel cause=IOException")
            .doesNotContain("secret");
        assertThat(connection.alive()).isFalse();
        assertThat(ended).hasValue(1);
        assertThat(destroyed).hasValue(0);
    }


    private AcpConnection connection(InputStream fromAgent, AcpListener listener) {
        return new AcpConnection(new AcpTransport(fromAgent, new ByteArrayOutputStream(), () -> {
        }), mapper, listener);
    }


    private static AcpListener listener(boolean failOnNotification) {
        return new AcpListener() {
            @Override
            public void onNotification(String method, JsonNode params) {
                if (failOnNotification) {
                    throw new IllegalStateException("token=secret");
                }
            }


            @Override
            public JsonNode onRequest(String method, JsonNode params) {
                return null;
            }


            @Override
            public void onClosed() {
            }
        };
    }
}
