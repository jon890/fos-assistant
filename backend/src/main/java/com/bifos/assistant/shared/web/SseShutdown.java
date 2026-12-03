package com.bifos.assistant.shared.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 서버를 내릴 때 열린 SSE 연결을 웹 서버의 정상 종료보다 먼저 끝낸다(무중단 배포 스펙 REQ8).
 *
 * <p>SSE 는 비동기 요청으로 남아, 끝내지 않으면 정상 종료가 시한까지 기다린다. 화면은 지금의 재연결로 다시 붙는다. 대화, 알림, 브라우저 화면이
 * 모두 쓰므로 가장 아래 층인 {@code shared} 에 둔다. 끝난 연결은 약한 참조라 따로 빼지 않아도 사라진다.
 */
@Slf4j
@Component
public class SseShutdown implements SmartLifecycle {
    /** 웹 서버 정상 종료 단계({@code DEFAULT_PHASE - 1024})보다 높아 먼저 멈춘다. */
    static final int PHASE = SmartLifecycle.DEFAULT_PHASE - 512;

    private final Set<SseEmitter> emitters = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private volatile boolean running;
    private volatile boolean stopping;


    /** 연 SSE 연결을 등록한다. 내려가는 중이면 곧바로 끝낸다. */
    public SseEmitter register(SseEmitter emitter) {
        emitters.add(emitter);
        if (stopping) {
            complete(emitter);
        }
        return emitter;
    }


    @Override
    public void start() {
        stopping = false;
        running = true;
    }


    @Override
    public void stop() {
        stopping = true;
        running = false;
        List<SseEmitter> open;
        synchronized (emitters) {
            open = new ArrayList<>(emitters);
            emitters.clear();
        }
        open.forEach(SseShutdown::complete);
        log.info("내려가기 전에 SSE 연결을 끝냈다 count={}", open.size());
    }


    @Override
    public boolean isRunning() {
        return running;
    }


    @Override
    public int getPhase() {
        return PHASE;
    }


    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ex) {
            // 이미 끝났거나 끊긴 연결이다.
            log.debug("SSE 연결을 끝내지 못했다", ex);
        }
    }
}
