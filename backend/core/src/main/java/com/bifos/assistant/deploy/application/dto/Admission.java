package com.bifos.assistant.deploy.application.dto;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 받지 않기 갈래를 통과한 시작 하나다. 그 시작이 끊길 일의 다른 원본(turn 잠금, 실행 줄)에 잡히거나 실패로 끝나면 닫는다. 두 번 닫아도 한 번만 센다.
 */
public final class Admission implements AutoCloseable {
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Runnable release;


    /** @param release 처음 닫을 때 한 번 부른다. {@code DeployIntake} 가 입장권 수를 줄인다 */
    public Admission(Runnable release) {
        this.release = release;
    }


    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            release.run();
        }
    }
}
