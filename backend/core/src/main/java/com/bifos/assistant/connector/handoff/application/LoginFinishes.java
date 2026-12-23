package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 원격 화면의 「다 했어요」 를 넘기기마다 하나만 돌리는 자리다(docs/features/browser/in-chat-login/design.md 의 「다 했어요를 한 번만 처리한다」). 마침은
 * 요청 밖에서 돌고, 도는 동안 다시 누른 요청은 새로 시작하지 않고 같은 답을 기다린다. 기다리는 상한을 넘긴 요청은 빈 값을 받고, 마침이 끝나면
 * {@code late} 가 그 답을 받는다.
 */
final class LoginFinishes {

    /** 한 요청이 마침을 기다리는 상한이다. 보통 판단(6초에서 10초)은 이 안에 끝나고, 넘으면 카드가 확인하는 중을 보인다. */
    static final Duration WAIT = Duration.ofSeconds(15);

    private final Map<UUID, Finish> running = new ConcurrentHashMap<>();


    /** 도는 마침 하나다. {@code late} 는 기다리다 돌아간 요청이 있는지다. */
    private record Finish(CompletableFuture<LoginCardState> answer, AtomicBoolean late) {
    }


    /** 그 넘기기의 마침이 도는가. */
    boolean running(UUID key) {
        return running.containsKey(key);
    }


    /**
     * 그 넘기기의 마침을 시작하거나 이미 도는 마침에 붙어 답을 기다린다. 마침이 던진 예외는 그대로 던진다.
     *
     * @param late 기다리다 돌아간 요청이 있을 때 끝난 답을 받는다. 마침이 실패했으면 부르지 않는다
     * @return 마침의 답. {@code wait} 안에 끝나지 않았으면 빈 값이고 마침은 계속 돈다
     */
    Optional<LoginCardState> join(BackgroundTasks tasks, UUID key, Duration wait, Supplier<LoginCardState> work, Consumer<LoginCardState> late) {
        Finish mine = new Finish(new CompletableFuture<>(), new AtomicBoolean());
        Finish shared = running.putIfAbsent(key, mine);
        if (shared == null) {
            shared = mine;
            try {
                tasks.start("login-card-done", () -> run(key, mine, work, late));
            } catch (RuntimeException ex) {
                running.remove(key, mine);
                mine.answer().completeExceptionally(ex);
            }
        }
        return await(shared, wait);
    }


    private void run(UUID key, Finish finish, Supplier<LoginCardState> work, Consumer<LoginCardState> late) {
        LoginCardState state;
        try {
            state = work.get();
        } catch (RuntimeException | Error ex) {
            running.remove(key, finish);
            finish.answer().completeExceptionally(ex);
            return;
        }
        // 답을 채우기 전에 자리를 비운다. 답을 받은 웹의 다음 읽기가 확인하는 중을 다시 받지 않게 한다
        running.remove(key, finish);
        finish.answer().complete(state);
        if (finish.late().get()) {
            late.accept(state);
        }
    }


    private static Optional<LoginCardState> await(Finish finish, Duration wait) {
        try {
            return Optional.of(finish.answer().get(wait.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException ex) {
            finish.late().set(true);
            // 표시를 남기기 직전에 끝났으면 마침이 표시를 못 봤을 수 있다. 이미 있는 답은 이 요청이 받는다
            return finish.answer().isDone() ? await(finish, Duration.ZERO) : Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            finish.late().set(true);
            return Optional.empty();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new IllegalStateException("login finish failed", ex.getCause());
        }
    }
}
