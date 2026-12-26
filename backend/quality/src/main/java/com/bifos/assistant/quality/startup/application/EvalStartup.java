package com.bifos.assistant.quality.startup.application;

import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 평가 DB 에 접속해 표를 만들어 둔다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」). 평가 결과는 아직 비서 DB 에 쓴다. 저장할 자리를 옮기는 PR 이
 * 접속한 뒤의 기동 처리를 여기에 더한다.
 *
 * <p>모두 요청과 기동 밖에서 한다. 평가 DB 가 없거나 느려도 비서 서버의 기동과 상태 검사는 기다리지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalStartup {

    private final EvalDatabase database;
    private final BackgroundTasks background;
    private final AtomicBoolean connecting = new AtomicBoolean();
    /** 같은 실패를 되풀이해 적지 않는다. */
    private volatile boolean reported;


    @EventListener(ApplicationReadyEvent.class)
    void afterStart() {
        if (!database.configured()) {
            log.warn("평가 DB 주소가 없어 접속하지 않는다. 비서와 평가는 그대로 돈다");
        }
        connectInBackground();
    }


    @Scheduled(fixedDelayString = "${assistant.eval-db.retry-interval}", initialDelayString = "${assistant.eval-db.retry-interval}")
    void connectInBackground() {
        if (!database.configured() || database.open() || !connecting.compareAndSet(false, true)) {
            return;
        }
        background.start("eval-db-connect", () -> {
            try {
                connect();
            } finally {
                connecting.set(false);
            }
        });
    }


    /**
     * 한 번 붙어 본다. 실패하면 닫힌 채 두고 다음 간격에 다시 한다. 접속 값이 오류 글에 들 수 있어 여기서는 종류만 적는다. 오래 닿지 못하면 연결 풀이 따로
     * 남기는 경고에는 주소가 들 수 있다.
     */
    public void connect() {
        try {
            database.connect(() -> {
            });
        } catch (RuntimeException ex) {
            if (!reported) {
                log.warn("평가 DB 에 접속하지 못했다. 간격마다 다시 한다 error={}", ex.getClass().getSimpleName());
                reported = true;
            }
            return;
        }
        reported = false;
        log.info("평가 DB 에 접속했다");
    }
}
