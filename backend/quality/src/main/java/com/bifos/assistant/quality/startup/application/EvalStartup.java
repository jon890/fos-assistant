package com.bifos.assistant.quality.startup.application;

import com.bifos.assistant.quality.application.DeployCheckCleaner;
import com.bifos.assistant.quality.application.DeployCheckRuns;
import com.bifos.assistant.quality.application.EvalCleaner;
import com.bifos.assistant.quality.application.EvalRuns;
import com.bifos.assistant.quality.application.QualityModelCalls;
import com.bifos.assistant.quality.liverun.application.service.LiveQualityRuns;
import com.bifos.assistant.quality.question.application.service.EvalDefinitionDeploy;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 평가 DB 에 접속하고, 접속될 때마다 배포한 문항을 반영하고 끊긴 평가를 닫은 뒤 평가를 받기 시작한다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」).
 *
 * <p>모두 요청과 기동 밖에서 한다. 평가 DB 가 없거나 느려도 비서 서버의 기동과 상태 검사는 기다리지 않는다. 쓰다가 연결을 잃으면 {@link EvalDatabase} 가 닫히고,
 * 이 서버의 실행기가 모두
 * 끝난 뒤에 같은 순서를 다시 밟아 그 실행을 끊긴 것으로 닫는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalStartup {

    private final EvalDatabase database;
    private final EvalDefinitionDeploy definitions;
    private final DeployCheckCleaner deployCheckCleaner;
    private final DeployCheckRuns deployChecks;
    private final EvalRuns evals;
    private final QualityModelCalls modelCalls;
    private final EvalCleaner cleaner;
    private final LegacyEvalConversations legacy;
    private final LiveQualityRuns live;
    private final BackgroundTasks background;
    private final AtomicBoolean connecting = new AtomicBoolean();
    /** 같은 실패를 되풀이해 적지 않는다. */
    private volatile boolean reported;


    /** 앞 서버의 확인과 평가가 남긴 예약 작업을 치운다. 발화기는 {@code TaskRunRecovery} 가 끝나면 열리므로 그보다 먼저 돈다. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    public void archiveLeftTasks() {
        deployCheckCleaner.archiveLeftTasks();
    }


    @EventListener(ApplicationReadyEvent.class)
    void afterStart() {
        if (!database.configured()) {
            log.warn("평가 DB 주소가 없어 평가를 받지 않는다. 비서의 다른 기능은 그대로 돈다");
        }
        legacy.serverStarted();
        connectInBackground();
    }


    @Scheduled(fixedDelayString = "${assistant.eval-db.retry-interval}", initialDelayString = "${assistant.eval-db.retry-interval}")
    void connectInBackground() {
        // 실행기는 평가 DB 를 잃어도 하던 문항을 기다린다. 끝나기 전에 붙으면 도는 대화를 비우고 새 평가를 겹쳐 받는다
        if (!database.configured() || database.open() || live.any() || !connecting.compareAndSet(false, true)) {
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
            database.connect(this::prepare);
        } catch (RuntimeException ex) {
            if (!reported) {
                log.warn("평가 DB 에 접속하거나 기동 처리를 하지 못해 평가를 받지 않는다. 간격마다 다시 한다 error={}", ex.getClass().getSimpleName());
                reported = true;
            }
            return;
        }
        reported = false;
        log.info("평가 DB 에 접속해 평가를 받는다");
        // 남은 것은 대화 번호로 찾으므로 새 평가와 함께 돌아도 된다
        cleaner.recleanFinished();
        legacy.drop();
    }


    /** 평가를 받기 전에 배포한 문항을 반영하고 끊긴 실행을 모두 닫는다. 도는 평가가 없는 때라 남은 호출 순번도 비운다. */
    private void prepare() {
        definitions.apply();
        deployCheckCleaner.cleanInterrupted();
        deployChecks.interruptRunning();
        evals.interruptRunning();
        evals.interruptRunningScenarios();
        modelCalls.clearAll();
        legacy.cleanRooms();
    }
}
