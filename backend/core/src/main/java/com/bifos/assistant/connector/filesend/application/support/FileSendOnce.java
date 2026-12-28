package com.bifos.assistant.connector.filesend.application.support;

import com.bifos.assistant.connector.filesend.application.dto.FileSendKey;
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 같은 보내기를 한 번만 하게 한다. 되풀이하거나 겹친 요청은 보내지 않고 처음 보낸 결과를 함께 받는다.
 *
 * <p>보냈는지 모르는 결과도 기억해 다시 보내지 않는다. 예외로 끝나면 보내지 않은 것이 분명하므로 잊고, 다시 부르면 보낸다.
 * JVM 메모리에 둔다. Control Plane 이 한 대이고, 다시 뜨면 그 전의 보내기를 기억하지 못한다.
 */
@Component
public class FileSendOnce {
    static final Duration REMEMBERED = Duration.ofDays(1);

    private final Map<FileSendKey, Attempt> attempts = new ConcurrentHashMap<>();
    private final Clock clock;


    // 검사가 시각을 고정할 수 있게 Clock 을 받는 생성자를 따로 둔다.
    @Autowired
    public FileSendOnce() {
        this(Clock.systemUTC());
    }


    public FileSendOnce(Clock clock) {
        this.clock = clock;
    }


    /**
     * 처음 온 열쇠면 {@code send} 를 부르고, 아니면 앞선 결과를 기다려 되풀이라고 표시해 준다.
     *
     * @param send 보냈는지 모르면 예외가 아니라 {@code confirmed} 가 거짓인 결과를 준다. 예외는 보내지 않은 것이 분명할 때만 던진다
     */
    public FileSent send(FileSendKey key, Supplier<FileSent> send) {
        Instant now = Instant.now(clock);
        attempts.values().removeIf(attempt -> attempt.result().isDone() && !now.isBefore(attempt.startedAt().plus(REMEMBERED)));
        Attempt mine = new Attempt(new CompletableFuture<>(), now);
        Attempt earlier = attempts.putIfAbsent(key, mine);
        if (earlier != null) {
            return joined(earlier);
        }
        try {
            mine.result().complete(send.get());
        } catch (RuntimeException ex) {
            attempts.remove(key, mine);
            mine.result().completeExceptionally(ex);
            throw ex;
        } finally {
            // Error 로 끝나도 기다리는 요청이 매달리지 않게 한다. 보냈는지 모르므로 열쇠는 남긴다
            mine.result().completeExceptionally(new ConnectorExecutionUnknown());
        }
        return mine.result().join();
    }


    private static FileSent joined(Attempt attempt) {
        try {
            return attempt.result().join().again();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw ex;
        }
    }


    private record Attempt(CompletableFuture<FileSent> result, Instant startedAt) {
    }
}
