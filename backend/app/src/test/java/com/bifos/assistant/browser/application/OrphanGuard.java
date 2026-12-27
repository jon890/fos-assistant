package com.bifos.assistant.browser.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 테스트 JVM 이 정리하지 못하고 끝나도 띄운 프로세스가 남지 않게 지키는 작은 프로세스다.
 *
 * <p>JVM 이 강제로 꺼지면 {@code @AfterEach} 와 종료 훅이 돌지 않는다. 이 프로세스는 JVM 이 쥔 pipe 를 읽다가 그 pipe 가 끊기면 아직 적혀 있는
 * 프로세스를 강제로 끝낸다. 정상으로 끝난 것은 {@link #drop} 으로 빼, 번호를 물려받은 다른 프로세스를 끄지 않는다.
 */
final class OrphanGuard implements AutoCloseable {

    private static final String SCRIPT = """
        pids=" "
        while read -r action pid; do
          case "$action" in
            add) pids="$pids$pid " ;;
            drop) case "$pids" in *" $pid "*) pids="${pids%%" $pid "*} ${pids#*" $pid "}" ;; esac ;;
          esac
        done
        for pid in $pids; do kill -9 "$pid"; done
        """;

    private final Process guard;


    OrphanGuard() {
        try {
            guard = new ProcessBuilder(List.of("sh", "-c", SCRIPT)).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    void add(Process process) {
        tell("add " + process.pid());
    }


    /** 끝난 것을 확인한 프로세스를 뺀다. */
    void drop(Process process) {
        tell("drop " + process.pid());
    }


    private synchronized void tell(String line) {
        try {
            guard.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            guard.getOutputStream().flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    /** pipe 를 닫는다. 아직 빼지 않은 프로세스가 있으면 끝난다. */
    @Override
    public synchronized void close() {
        try {
            guard.getOutputStream().close();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
