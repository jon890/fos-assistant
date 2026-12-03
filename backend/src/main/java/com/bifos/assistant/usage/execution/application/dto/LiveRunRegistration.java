package com.bifos.assistant.usage.execution.application.dto;

/**
 * {@code LiveRunEvents} 에 맡긴 받을 곳이다. 닫으면 거둔다. 같은 실행에 새로 맡긴 곳은 거두지 않는다.
 *
 * @param release 받을 곳을 거두는 일
 */
public record LiveRunRegistration(Runnable release) implements AutoCloseable {
    @Override
    public void close() {
        release.run();
    }
}
