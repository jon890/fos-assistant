package com.bifos.assistant.acp.infra;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;

/**
 * 런타임 프로세스 하나의 표준 오류를 끝까지 읽고, 프로세스가 끝나면 종료 코드를 로그에 남긴다.
 *
 * <p>표준 오류에는 프롬프트나 토큰이 적힐 수 있다. 그래서 끝부분만 크기를 제한해 메모리에 들고, WARN 과 INFO 에는 종료 코드와 줄 수만
 * 남긴다. 내용은 DEBUG 에만 남긴다. 읽지 않고 두면 파이프가 차서 런타임이 표준 오류에 쓰다 멈추므로 버리는 줄도 끝까지 읽는다.
 */
@Slf4j
final class AcpProcessWatch implements Runnable {

    /** 들고 있는 끝부분의 최대 줄 수다. */
    static final int TAIL_LINES = 20;
    /** 들고 있는 끝부분의 최대 글자 수다. 한 줄이 이보다 길면 앞부분만 남긴다. */
    static final int TAIL_CHARS = 2048;

    private final String unit;
    private final InputStream stderr;
    /** 프로세스가 끝날 때까지 기다려 종료 코드를 준다. */
    private final Callable<Integer> exitCode;
    private final BooleanSupplier stoppedByUs;
    private final Deque<String> tail = new ArrayDeque<>();
    private int tailChars;
    private long lines;


    AcpProcessWatch(String unit, InputStream stderr, Callable<Integer> exitCode, BooleanSupplier stoppedByUs) {
        this.unit = unit;
        this.stderr = stderr;
        this.exitCode = exitCode;
        this.stoppedByUs = stoppedByUs;
    }


    @Override
    public void run() {
        drain();
        int code;
        try {
            code = exitCode.call();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.debug("ACP 런타임 프로세스의 종료를 기다리다 멈췄다 unit={}", unit);
            return;
        } catch (Exception ex) {
            log.warn("ACP 런타임 프로세스의 종료 코드를 읽지 못했다 unit={} cause={}", unit, AcpFailures.summary(ex));
            return;
        }
        if (stoppedByUs.getAsBoolean()) {
            log.info("ACP 런타임 프로세스를 끝냈다 unit={} exitCode={} stderrLines={}", unit, code, lines);
        } else {
            log.warn("ACP 런타임 프로세스가 스스로 끝났다 unit={} exitCode={} stderrLines={}", unit, code, lines);
        }
        if (lines > 0 && log.isDebugEnabled()) {
            log.debug("ACP 런타임 표준 오류의 끝부분 unit={} stderrTail={}", unit, String.join("\n", tail));
        }
    }


    /** 줄을 직접 나눠 읽는다. 줄바꿈 없이 길게 이어지는 출력도 한 줄에 {@link #TAIL_CHARS} 까지만 들고 있는다. */
    private void drain() {
        try (Reader reader = new InputStreamReader(stderr, StandardCharsets.UTF_8)) {
            StringBuilder line = new StringBuilder();
            boolean pending = false;
            int read;
            while ((read = reader.read()) >= 0) {
                if (read == '\n') {
                    keep(line);
                    pending = false;
                    continue;
                }
                pending = true;
                if (read != '\r' && line.length() < TAIL_CHARS) {
                    line.append((char)read);
                }
            }
            if (pending) {
                keep(line);
            }
        } catch (IOException ex) {
            // 우리가 프로세스를 끝내면 파이프가 닫혀 여기로 온다. 읽은 데까지로 종료를 기록한다
            log.debug("ACP 런타임 표준 오류를 더 읽지 못했다 unit={} cause={}", unit, AcpFailures.summary(ex));
        }
    }


    private void keep(StringBuilder line) {
        lines++;
        tail.addLast(line.toString());
        tailChars += line.length();
        line.setLength(0);
        while (tail.size() > TAIL_LINES || tail.size() > 1 && tailChars > TAIL_CHARS) {
            tailChars -= tail.removeFirst().length();
        }
    }
}
