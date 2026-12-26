package com.bifos.assistant.testsupport;

import com.bifos.assistant.shared.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 두 요청을 같은 순간에 시작하고 각자의 결과를 모은다. 한쪽이 실패해도 다른 쪽의 결과를 함께 보인다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TogetherCalls {

    /** 예외 없이 끝난 요청의 결과다. */
    public static final String DONE = "DONE";

    private static final long WAIT_SECONDS = 20;


    /** 요청마다 {@link #DONE}, {@code ApiException} 의 오류 코드, 그 밖의 예외 이름과 글 가운데 하나를 넣은 순서대로 돌려준다. */
    public static List<String> outcomes(Runnable first, Runnable second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<String> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<String>> running = new ArrayList<>();
            for (Runnable call : List.of(first, second)) {
                running.add(pool.submit(() -> {
                    start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return outcome(call);
                }));
            }
            for (Future<String> one : running) {
                outcomes.add(one.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
        return outcomes;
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
