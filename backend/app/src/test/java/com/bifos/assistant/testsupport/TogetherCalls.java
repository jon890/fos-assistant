package com.bifos.assistant.testsupport;

import com.bifos.assistant.shared.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 두 요청을 같은 순간에 시작하고 각자의 결과를 모은다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TogetherCalls {

    /** 예외 없이 끝난 요청의 결과다. */
    public static final String DONE = "DONE";

    private static final long WAIT_SECONDS = 20;


    /** 두 요청의 답을 넣은 순서대로 돌려준다. 한쪽이라도 실패하면 그 예외를 원인으로 담아 던진다. */
    public static <T> List<T> answers(Callable<T> first, Callable<T> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<T> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<T>> running = new ArrayList<>();
            for (Callable<T> call : List.of(first, second)) {
                running.add(pool.submit(() -> {
                    start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            for (Future<T> one : running) {
                answers.add(one.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
        return answers;
    }


    /**
     * 요청마다 {@link #DONE}, {@code ApiException} 의 오류 코드, 그 밖의 예외 이름과 글 가운데 하나를 넣은 순서대로 돌려준다. 한쪽이 실패해도 다른
     * 쪽의 결과를 함께 보인다.
     */
    public static List<String> outcomes(Runnable first, Runnable second) throws Exception {
        return answers(() -> outcome(first), () -> outcome(second));
    }


    private static String outcome(Runnable call) {
        try {
            call.run();
            return DONE;
        } catch (ApiException ex) {
            return ex.code().name();
        } catch (RuntimeException ex) {
            return ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
    }
}
