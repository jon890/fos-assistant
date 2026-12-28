package com.bifos.assistant.connector.secret.application.support;

import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.concurrent.CallerLogContext;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 중계가 보낸 쓰기를 기다리는 기한이다. 토큰 받기부터 답의 본문을 다 읽는 것까지를 한 기한으로 묶는다.
 *
 * <p>Hermes 의 도구 호출 제한(기본 300초)보다 짧아야 한다. Hermes 가 먼저 끊으면 "다시 부르지 않는다" 는 안내가 비서에게 닿지 않는다.
 */
@Component
public class RelayWriteDeadline {
    private static final Duration HERMES_TOOL_LIMIT = Duration.ofSeconds(300);

    private final BackgroundTasks tasks;
    private final Duration limit;


    public RelayWriteDeadline(BackgroundTasks tasks, @Value("${assistant.connector.relay-write-limit}") Duration limit) {
        if (!limit.isPositive() || limit.compareTo(HERMES_TOOL_LIMIT) >= 0) {
            throw new IllegalStateException("assistant.connector.relay-write-limit must be positive and shorter than " + HERMES_TOOL_LIMIT + ": " + limit);
        }
        this.tasks = tasks;
        this.limit = limit;
    }


    /** 쓰기를 한 번 보내고 답을 준다. 통신이 끊기거나 기한이 지나면 빈 값이고 다시 보내지 않는다. */
    public <T> Optional<T> send(Callable<T> write) throws InterruptedException {
        FutureTask<T> task = new FutureTask<>(write);
        tasks.start("connector-relay-write", CallerLogContext.wrap(task));
        try {
            return Optional.of(task.get(limit.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException ex) {
            return Optional.empty();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof IOException || ex.getCause() instanceof InterruptedException) {
                return Optional.empty();
            }
            if (ex.getCause() instanceof RuntimeException failure) {
                // 감싸면 중계의 처리를 지나쳐 메시지에 든 헤더 값이 로그에 남을 수 있다.
                throw failure;
            }
            throw new IllegalStateException("쓰기를 보내지 못했다", ex.getCause());
        } finally {
            // 끝난 일에는 아무 일도 하지 않는다. 기다리다 그만두면 열린 연결을 끊는다.
            task.cancel(true);
        }
    }
}
