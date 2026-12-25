package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;

/**
 * 다시 로그인과 카드 요청이 같은 브라우저에서 겹치지 않게 하는 메모리의 진행 표다(설계 「PR3 꺼내기 전 확인」 의 3, 스펙 REQ12).
 *
 * <p>같은 브라우저와 사이트의 다시 로그인은 한 자리에서 한 번만 돌고 뒤에 온 쪽은 그 결과를 기다린다. 다시 로그인이 도는 동안 카드 요청은 들어오지
 * 못하고, 카드 요청이 도는 동안 다시 로그인은 자리를 잡지 못한다. 판정과 등록을 한 잠금 아래에서 해 둘이 함께 들어오지 않는다. Control Plane 이 다시
 * 뜨면 사라진다.
 */
@Component
public class ReloginGate {

    /** 브라우저와 사이트마다 도는 다시 로그인이다. */
    private final Map<Seat, CompletableFuture<Relogin>> running = new HashMap<>();
    /** 브라우저마다 도는 카드 요청 수다. */
    private final Map<BrowserKey, Integer> cards = new HashMap<>();
    /** 수명 정리가 닫기 직전에 잡은 브라우저다. 카드 요청은 이 짧은 구간에 들어오지 않는다. */
    private final Map<BrowserKey, Integer> expiring = new HashMap<>();


    /** 그 브라우저의 다시 로그인이 도는 중인가. */
    public synchronized boolean relogging(BrowserKey browserKey) {
        return running.keySet().stream().anyMatch(seat -> seat.browserKey().equals(browserKey));
    }


    /** 카드 요청을 시작한다. 그 브라우저의 다시 로그인이 돌고 있으면 거짓이고 등록하지 않는다. 참이면 끝날 때 {@link #leaveCard} 를 부른다. */
    public synchronized boolean enterCard(BrowserKey browserKey) {
        if (relogging(browserKey) || expiring.containsKey(browserKey)) {
            return false;
        }
        cards.merge(browserKey, 1, Integer::sum);
        return true;
    }


    public synchronized void leaveCard(BrowserKey browserKey) {
        cards.computeIfPresent(browserKey, (key, count) -> count > 1 ? count - 1 : null);
    }


    /**
     * 로그인 카드 수명 정리가 조건부 닫기 전에 잡는 자리다. 진행 중인 카드 입력이나 다시 로그인이 있으면 다음 점검으로 미룬다.
     * 참이면 반드시 {@link #leaveExpiry(BrowserKey)} 를 부른다.
     */
    public synchronized boolean enterExpiry(BrowserKey browserKey) {
        if (cards.containsKey(browserKey) || relogging(browserKey) || expiring.containsKey(browserKey)) {
            return false;
        }
        expiring.put(browserKey, 1);
        return true;
    }


    /** 원격 입력은 로그인 카드의 요청과 달리 다시 로그인 자체를 막지 않는다. */
    public synchronized boolean reserveInput(BrowserKey browserKey) {
        if (expiring.containsKey(browserKey)) {
            return false;
        }
        cards.merge(browserKey, 1, Integer::sum);
        return true;
    }


    /** 수명 정리 자리를 놓는다. */
    public synchronized void leaveExpiry(BrowserKey browserKey) {
        expiring.remove(browserKey);
    }


    /**
     * 같은 브라우저와 사이트의 시도가 돌고 있으면 그 시도를 돌려준다. 없으면 카드 요청이 없고 {@code free} 가 참일 때만 자리를 잡아 {@code mine} 을
     * 등록하고 그대로 돌려준다. 자리를 잡지 못하면 빈 값이다.
     */
    synchronized Optional<CompletableFuture<Relogin>> seat(BrowserKey browserKey, String site, CompletableFuture<Relogin> mine, BooleanSupplier free) {
        CompletableFuture<Relogin> other = running.get(new Seat(browserKey, site));
        if (other != null) {
            return Optional.of(other);
        }
        if (cards.containsKey(browserKey) || relogging(browserKey) || expiring.containsKey(browserKey) || !free.getAsBoolean()) {
            return Optional.empty();
        }
        running.put(new Seat(browserKey, site), mine);
        return Optional.of(mine);
    }


    synchronized void leave(BrowserKey browserKey, String site, CompletableFuture<Relogin> mine) {
        running.remove(new Seat(browserKey, site), mine);
    }


    private record Seat(BrowserKey browserKey, String site) {
    }
}
