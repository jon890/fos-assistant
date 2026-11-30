package com.bifos.assistant.shared.concurrent;

import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.slf4j.MDC;

/**
 * 작업을 맡긴 스레드의 로그 맥락(MDC)을 그 작업을 도는 스레드로 넘긴다.
 *
 * <p>요청 추적 번호는 요청 스레드의 MDC 에만 있다. 넘기지 않으면 그 요청이 띄운 turn 과 SSE 송신의 로그에 번호가 빠져, 같은
 * 요청의 로그를 이어 볼 수 없다. 키 이름에 기대지 않고 맥락 전체를 복사한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CallerLogContext {

    /** 지금 스레드의 MDC 를 떠 두고, {@code task} 가 도는 동안만 그 값을 둔다. 끝나면 돌던 스레드의 원래 값으로 되돌린다. */
    public static Runnable wrap(Runnable task) {
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            replace(captured);
            try {
                task.run();
            } finally {
                replace(previous);
            }
        };
    }


    private static void replace(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
