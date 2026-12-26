package com.bifos.assistant.browser.login.application;

import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 카드 요청과 로그인 카드 수명 정리가 같은 사용자의 브라우저에서 겹치지 않게 하는 메모리의 진행 표다. 판정과 등록을 한 잠금 아래에서 한다. Control Plane 이 다시 뜨면
 * 사라진다.
 */
@Component
public class LoginCardGate {

    /** 사용자마다 도는 카드 요청 수다. */
    private final Map<Long, Integer> cards = new HashMap<>();
    /** 수명 정리가 닫기 직전에 잡은 사용자다. 카드 요청은 이 짧은 구간에 들어오지 않는다. */
    private final Map<Long, Integer> expiring = new HashMap<>();


    /** 카드 요청을 시작한다. 그 사용자의 카드를 수명 정리가 닫는 중이면 거짓이고 등록하지 않는다. 참이면 끝날 때 {@link #leaveCard} 를 부른다. */
    public synchronized boolean enterCard(Long userId) {
        if (expiring.containsKey(userId)) {
            return false;
        }
        cards.merge(userId, 1, Integer::sum);
        return true;
    }


    public synchronized void leaveCard(Long userId) {
        cards.computeIfPresent(userId, (key, count) -> count > 1 ? count - 1 : null);
    }


    /**
     * 로그인 카드 수명 정리가 조건부 닫기 전에 잡는 자리다. 진행 중인 카드 입력이 있으면 다음 점검으로 미룬다.
     * 참이면 반드시 {@link #leaveExpiry(Long)} 를 부른다.
     */
    public synchronized boolean enterExpiry(Long userId) {
        if (cards.containsKey(userId) || expiring.containsKey(userId)) {
            return false;
        }
        expiring.put(userId, 1);
        return true;
    }


    /** 원격 화면의 입력이 시작했다. 수명 정리가 닫는 중이면 거짓이다. 참이면 끝날 때 {@link #leaveCard} 를 부른다. */
    public synchronized boolean reserveInput(Long userId) {
        if (expiring.containsKey(userId)) {
            return false;
        }
        cards.merge(userId, 1, Integer::sum);
        return true;
    }


    /** 수명 정리 자리를 놓는다. */
    public synchronized void leaveExpiry(Long userId) {
        expiring.remove(userId);
    }
}
