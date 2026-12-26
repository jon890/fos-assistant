package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthMoved;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 사용자마다 로그인이나 간편인증이 마지막으로 끝난 때와, 승인을 기다리는 간편인증이다. 로그인 카드는 자기가 낸 값으로 끝난 로그인인지 가릴 때 묻는다. 카드가 닫혀 진행
 * 기록이 빠진 뒤에도 남는다. 메모리에만 있다.
 */
final class OtherLogins {

    private final Map<Long, Instant> ended = new ConcurrentHashMap<>();
    private final Set<SimpleAuthMoved> waiting = ConcurrentHashMap.newKeySet();


    /** 로그인이 끝났다. */
    void ended(Long userId, Instant at) {
        ended.put(userId, at);
    }


    /** 간편인증이 승인을 기다리기 시작했거나 끝났다. 끝까지 승인을 확인하지 못했어도 휴대폰에서는 승인했을 수 있어 끝난 것으로 적는다. */
    void simpleAuthMoved(SimpleAuthMoved moved, Instant at) {
        if (moved.waiting()) {
            waiting.add(moved);
            return;
        }
        ended(moved.userId(), at);
        waiting.remove(new SimpleAuthMoved(moved.userId(), moved.site(), true));
    }


    /** 그때나 그 뒤에 끝난 로그인이 있거나, 지금 승인을 기다리는 간편인증이 있는가. */
    boolean movedSince(Long userId, Instant since) {
        Instant last = ended.get(userId);
        return last != null && !last.isBefore(since) || waiting.stream().anyMatch(auth -> Objects.equals(auth.userId(), userId));
    }


    /** 그때보다 먼저 끝난 기록을 뺀다. */
    void forgetBefore(Instant cutoff) {
        ended.values().removeIf(at -> at.isBefore(cutoff));
    }
}
