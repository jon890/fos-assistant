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

    /**
     * 지금 스레드의 MDC 를 떠 두고, {@code task} 가 도는 동안 그 값을 둔다. 정상으로 끝나면 돌던 스레드의 원래 값으로 되돌린다.
     *
     * <p>예외로 끝나면 되돌리지 않는다. 그 스레드의 잡히지 않은 예외 처리기가 같은 스레드에서 돌며 맡긴 쪽의 맥락으로 실패 줄을
     * 남기게 하려는 것이다. 띄운 가상 스레드는 다시 쓰지 않으므로 남은 값이 다른 작업에 새지 않는다.
     */
    public static Runnable wrap(Runnable task) {
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            replace(captured);
            task.run();
            replace(previous);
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
