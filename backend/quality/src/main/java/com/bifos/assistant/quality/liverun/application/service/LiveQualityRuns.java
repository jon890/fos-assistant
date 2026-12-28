package com.bifos.assistant.quality.liverun.application.service;

import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 배포 뒤 확인, 평가, 시나리오의 실행기를 띄우고 이 서버에서 아직 도는 수를 센다.
 *
 * <p>평가 DB 를 잃어도 실행기는 Hermes 의 답을 기다리는 동안 계속 돈다. 그때 줄을 끊긴 것으로 닫고 대화를 비우면 도는 대화가 지워지고 다음 평가가 겹친다. 실행기는 다음에
 * 평가 DB 를 쓸 때 멈추므로 {@code EvalStartup} 이 이 수가 0 이 된 뒤에 다시 붙는다.
 */
@Component
@RequiredArgsConstructor
public class LiveQualityRuns {

    private final BackgroundTasks background;
    private final AtomicInteger live = new AtomicInteger();


    /** 실행기를 띄운다. 스레드가 돌기 전부터 끝날 때까지 도는 것으로 센다. */
    public void start(String name, Runnable runner) {
        live.incrementAndGet();
        try {
            background.start(name, () -> {
                try {
                    runner.run();
                } finally {
                    live.decrementAndGet();
                }
            });
        } catch (RuntimeException ex) {
            live.decrementAndGet();
            throw ex;
        }
    }


    /** 이 서버에서 도는 실행기가 있는가. */
    public boolean any() {
        return live.get() > 0;
    }
}
