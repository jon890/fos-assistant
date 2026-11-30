package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 자식 프로세스를 띄워 표준 오류를 읽고 종료를 로그에 남기는지 본다. */
class ProcessAcpLauncherTest {

    private final AcpObservationLogs logs = new AcpObservationLogs(AcpProcessWatch.class);
    private final List<Thread> started = new CopyOnWriteArrayList<>();
    private final BackgroundTasks tasks = new BackgroundTasks() {
        private final VirtualThreadBackgroundTasks delegate = new VirtualThreadBackgroundTasks();


        @Override
        public Thread start(String name, Runnable task) {
            Thread thread = delegate.start(name, task);
            started.add(thread);
            return thread;
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return delegate.unstarted(name, task);
        }
    };


    @AfterEach
    void tearDown() {
        logs.close();
    }


    @Test
    @DisplayName("런타임 프로세스가 표준 오류에 쓰고 스스로 끝나면 종료 코드와 줄 수를 WARN 으로 남긴다")
    void warnsWhenProcessExitsOnItsOwn() throws Exception {
        AcpTransport transport = new ProcessAcpLauncher(tasks)
            .launch(launch("echo boom >&2; echo again >&2; exit 3"), "user-1");

        joinWatchers();

        assertThat(logs.messages(Level.WARN)).containsExactly(
            "ACP 런타임 프로세스가 스스로 끝났다 unit=user-1 exitCode=3 stderrLines=2");
        assertThat(logs.messages(Level.DEBUG)).anyMatch(line -> line.endsWith("stderrTail=boom\nagain"));
        transport.destroy().run();
    }


    @Test
    @DisplayName("연결을 읽던 중 런타임이 스스로 끝나면 연결이 닫히며 프로세스를 치워도 WARN 으로 남긴다")
    void warnsWhenProcessExitsWhileConnected() throws Exception {
        AcpTransport transport = new ProcessAcpLauncher(tasks).launch(launch("echo boom >&2; exit 4"), "user-1");
        AcpConnection connection = new AcpConnection(transport, JsonMapper.builder().build(), new AcpListener() {
            @Override
            public void onNotification(String method, JsonNode params) {
            }


            @Override
            public JsonNode onRequest(String method, JsonNode params) {
                return null;
            }


            @Override
            public void onClosed() {
            }
        });

        connection.readLoop();
        joinWatchers();

        assertThat(logs.at(Level.INFO)).isEmpty();
        assertThat(logs.messages(Level.WARN)).containsExactly(
            "ACP 런타임 프로세스가 스스로 끝났다 unit=user-1 exitCode=4 stderrLines=1");
    }


    @Test
    @DisplayName("우리가 끝낸 런타임 프로세스는 WARN 을 남기지 않는다")
    void infoWhenWeStopTheProcess() throws Exception {
        AcpTransport transport = new ProcessAcpLauncher(tasks).launch(launch("exec /bin/cat"), "user-1");

        transport.destroy().run();
        joinWatchers();

        assertThat(logs.at(Level.WARN)).isEmpty();
        assertThat(logs.messages(Level.INFO)).singleElement().asString()
            .startsWith("ACP 런타임 프로세스를 끝냈다 unit=user-1 exitCode=");
    }


    private void joinWatchers() throws InterruptedException {
        assertThat(started).hasSize(1);
        for (Thread thread : started) {
            thread.join(10_000);
            assertThat(thread.isAlive()).isFalse();
        }
    }


    private static AcpProperties.Launch launch(String script) {
        return new AcpProperties.Launch(List.of("/bin/sh", "-c", script), null, null, null, false, null);
    }
}
