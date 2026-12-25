package com.bifos.assistant.shared.concurrent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 운영의 {@link BackgroundTasks} 구현이다(ADR-20261007 / background-tasks).
 *
 * <p>직접 가상 스레드를 띄우던 때와 같은 동작이다. 스레드 이름과 스레드 수가 바뀌지 않는다.
 *
 * <p>띄운 스레드는 맡긴 쪽의 로그 맥락({@link CallerLogContext})을 이어받는다. 작업이 예외를 밖으로 던지면 스레드 이름과
 * 함께 ERROR 로 남긴다. 그대로 두면 가상 스레드의 기본 처리가 표준 오류에 스택만 찍어, 로그 수집기에서 수준과 로거로 찾을 수
 * 없다.
 */
@Component
@Slf4j
public class VirtualThreadBackgroundTasks implements BackgroundTasks {

    private static final Thread.UncaughtExceptionHandler LOG_UNCAUGHT = (thread, failure) -> log.error("background task failed thread={}", thread.getName(), failure);


    @Override
    public Thread start(String name, Runnable task) {
        return builder(name).start(CallerLogContext.wrap(task));
    }


    @Override
    public Thread unstarted(String name, Runnable task) {
        return builder(name).unstarted(CallerLogContext.wrap(task));
    }


    private static Thread.Builder builder(String name) {
        return Thread.ofVirtual().name(name).uncaughtExceptionHandler(LOG_UNCAUGHT);
    }
}
