package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람이 카드로 브라우저를 넘겨받는 순간 멈출 것의 등록부다. 열린 중계 연결은 연결을 닫는 함수를, 비서의 화면 조작은 그 조작의 번호로 브라우저 서비스에
 * 멈춤을 보내는 함수를 등록한다. 사람 차지는 열린 넘기기 카드로만 생기고 {@code BrowserHumanCharge} 가 판정한다
 * (docs/features/browser/browser-per-subtask/spec.md 의 REQ6).
 */
@Slf4j
@Component
public class BrowserHumanStops {

    /** 브라우저마다 멈출 함수다. */
    private final Map<Long, Set<Runnable>> stops = new ConcurrentHashMap<>();


    /** 사람 차지가 시작되면 {@code stop} 을 부른다. 부르는 쪽이 그 함수를 기다리므로 오래 걸리는 일은 등록하는 쪽이 따로 띄운다. 돌려받은 핸들을 닫으면 등록을 뺀다. */
    public BrowserUsageHandle watch(Long browserId, Runnable stop) {
        // 더하기를 같은 키의 맵 갱신 안에서 한다. 다른 연결이 마지막 감시를 빼며 집합을 맵에서 지우는 것과 엇갈려도 등록이 남는다
        stops.compute(browserId, (id, set) -> {
            Set<Runnable> open = set == null ? ConcurrentHashMap.newKeySet() : set;
            open.add(stop);
            return open;
        });
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                stops.computeIfPresent(browserId, (id, set) -> {
                    set.remove(stop);
                    return set.isEmpty() ? null : set;
                });
            }
        };
    }


    /** 그 브라우저의 열린 중계와 도는 조작을 멈춘다. 넘기기 카드가 열려 사람 차지가 시작된 때 부른다. */
    public void stopAll(Long browserId) {
        for (Runnable stop : List.copyOf(stops.getOrDefault(browserId, Set.of()))) {
            try {
                stop.run();
            } catch (RuntimeException ex) {
                log.debug("browser stop failed id={} error={}", browserId, ex.getClass().getSimpleName());
            }
        }
    }
}
