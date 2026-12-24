package com.bifos.assistant.browser.runcard.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.runcard.application.dto.RunTab;
import com.bifos.assistant.browser.runcard.application.port.BrowserRunCards;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 루트 실행마다 마지막으로 다룬 탭 하나를 JVM 메모리에 둔다. 판정은 {@code docs/features/connectors/chat-service-connection/design.md} 의 「PR5
 * 브라우저 카드」 와 설계 DECISION3 이다.
 *
 * <p>읽을 때 그 실행이 끝났고 그 트리가 띄운 열린 사람 카드가 없으면 지운다. turn 닫기에 리스너를 걸지 않는다. 지운 루트는 최근
 * {@value #MAX_ENDED} 개를 기억해, 그 뒤에 도는 맡긴 실행이 다시 적지 못하게 한다. Control Plane 이 다시 뜨면 모두 사라진다. 그 뒤
 * 카드는 그림 없이 끝난 모습이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserRunTabs {

    /** 함께 두는 루트 수의 상한이다. 넘으면 가장 오래 적힌 것부터 버린다. */
    static final int MAX_ENTRIES = 1000;
    /** 기억하는 지운 루트 수의 상한이다. */
    static final int MAX_ENDED = 1000;

    private final BrowserRunCards cards;
    private final Clock clock;
    private final Map<Long, RunTab> entries = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, RunTab> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private final Map<Long, Boolean> ended = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
            return size() > MAX_ENDED;
        }
    };


    /** 그 루트 실행이 그 탭을 다뤘다. 번호가 비었거나 읽을 때 지운 루트면 적지 않는다. 남긴 항목은 새 탭으로 바꾼다. */
    public void record(Long rootExecutionId, BrowserKey browserKey, Long browserId, String tabId, String site) {
        if (rootExecutionId == null || browserId == null || tabId == null || tabId.isBlank()) {
            return;
        }
        synchronized (entries) {
            if (ended.containsKey(rootExecutionId)) {
                return;
            }
            entries.remove(rootExecutionId);
            entries.put(rootExecutionId, new RunTab(browserKey, browserId, tabId, blankToNull(site), clock.instant()));
        }
    }


    /**
     * 그 루트 실행이 마지막으로 다룬 탭이다. 실행이 끝났고 그 트리가 띄운 열린 사람 카드가 없으면 이때 지우고 비어 있다. turn 이 닫힐 때나 카드가
     * 닫히는 길(단추, 플러그인 성공, 승인, 거절, 만료)마다 알리지 않고 읽을 때 다시 보는 쪽이다.
     */
    public Optional<RunTab> find(Long rootExecutionId) {
        if (rootExecutionId == null) {
            return Optional.empty();
        }
        RunTab tab;
        synchronized (entries) {
            tab = entries.get(rootExecutionId);
        }
        if (tab == null) {
            return Optional.empty();
        }
        if (!running(rootExecutionId) && !waiting(rootExecutionId)) {
            synchronized (entries) {
                entries.remove(rootExecutionId, tab);
                ended.put(rootExecutionId, Boolean.TRUE);
            }
            return Optional.empty();
        }
        return Optional.of(tab);
    }


    /** 실행 상태를 읽지 못하면 끝난 것으로 본다. 그림을 남기지 않는 쪽이다. */
    private boolean running(long rootExecutionId) {
        try {
            return cards.running(rootExecutionId);
        } catch (RuntimeException ex) {
            log.warn("browser run state lookup failed rootExecutionId={} kind={}", rootExecutionId, ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 카드를 읽지 못하면 열린 카드가 없는 것으로 본다. 그림을 남기지 않는 쪽이다. */
    private boolean waiting(long rootExecutionId) {
        try {
            return cards.waiting(rootExecutionId);
        } catch (RuntimeException ex) {
            log.warn("browser run cards lookup failed rootExecutionId={} kind={}", rootExecutionId, ex.getClass().getSimpleName());
            return false;
        }
    }


    private static String blankToNull(String site) {
        return site == null || site.isBlank() ? null : site;
    }


    /** 테스트가 상한을 확인할 때 쓴다. */
    int size() {
        synchronized (entries) {
            return entries.size();
        }
    }
}
