package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AcpProcessWatchTest {

    private final AcpObservationLogs logs = new AcpObservationLogs(AcpProcessWatch.class);


    @AfterEach
    void tearDown() {
        logs.close();
    }


    @Test
    @DisplayName("런타임이 스스로 끝나면 WARN 에 종료 코드와 표준 오류 줄 수만 남기고 내용은 DEBUG 에만 남긴다")
    void warnsExitCodeAndKeepsStderrInDebug() {
        watch("first\ntoken=secret\n", 3, false).run();

        assertThat(logs.messages(Level.WARN)).containsExactly(
            "ACP 런타임 프로세스가 스스로 끝났다 unit=user-1 exitCode=3 stderrLines=2");
        assertThat(logs.messages(Level.DEBUG)).anyMatch(line -> line.endsWith("stderrTail=first\ntoken=secret"));
    }


    @Test
    @DisplayName("우리가 끝낸 프로세스는 WARN 이 아니라 INFO 로 남긴다")
    void infoWhenStoppedByUs() {
        watch("", 137, true).run();

        assertThat(logs.at(Level.WARN)).isEmpty();
        assertThat(logs.messages(Level.INFO)).containsExactly(
            "ACP 런타임 프로세스를 끝냈다 unit=user-1 exitCode=137 stderrLines=0");
        assertThat(logs.messages(Level.DEBUG)).isEmpty();
    }


    @Test
    @DisplayName("줄바꿈 없이 긴 표준 오류는 한 줄의 글자 수 한도까지만 들고 있는다")
    void boundsLongLine() {
        StringBuilder stderr = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            stderr.append("line-").append(i).append('\n');
        }
        stderr.append("x".repeat(AcpProcessWatch.TAIL_CHARS * 3));

        watch(stderr.toString(), 1, false).run();

        assertThat(logs.messages(Level.WARN)).containsExactly(
            "ACP 런타임 프로세스가 스스로 끝났다 unit=user-1 exitCode=1 stderrLines=6");
        String tail = logs.messages(Level.DEBUG).getFirst();
        assertThat(tail.substring(tail.indexOf("stderrTail=") + "stderrTail=".length()))
            .isEqualTo("x".repeat(AcpProcessWatch.TAIL_CHARS));
    }


    @Test
    @DisplayName("짧은 줄은 마지막 스무 줄만 들고 있는다")
    void keepsLastLines() {
        StringBuilder stderr = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            stderr.append("line-").append(i).append('\n');
        }

        watch(stderr.toString(), 1, false).run();

        String tail = logs.messages(Level.DEBUG).getFirst();
        assertThat(tail).contains("stderrTail=line-10\n").endsWith("line-29").doesNotContain("line-9\n");
    }


    private static AcpProcessWatch watch(String stderr, int exitCode, boolean stopped) {
        return new AcpProcessWatch(
            "user-1", new ByteArrayInputStream(stderr.getBytes(StandardCharsets.UTF_8)), () -> exitCode, () -> stopped);
    }
}
