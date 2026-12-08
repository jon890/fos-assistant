package com.bifos.assistant.browser.lock.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** {@link BrowserTurns} 가 사용자마다 두는 브라우저 차례 줄이다. 모든 칸은 이 객체를 잠그고 읽고 쓴다. */
final class BrowserTurnLine {
    BrowserTurnHolder holder;
    /** 차례를 기다리는 열쇠다. 먼저 선 순서다 */
    final LinkedHashSet<String> waiting = new LinkedHashSet<>();
    /** 차례가 아니면 멈췄다가 차례가 오면 다시 실행하는 열쇠다 */
    final Set<String> parking = new HashSet<>();
    /** 그 가운데 막힌 뒤 브라우저 호출이 통과한 적이 없는 열쇠다 */
    final Set<String> blocked = new HashSet<>();
    /** 로그인 시간이 지나 차례를 놓은 열쇠다. 사람이 그 카드에서 다시 손대면 줄 맨 앞에 선다 */
    final Set<String> lapsed = new HashSet<>();
    /** 로그인 카드를 닫고 이어 가는 turn 에 자리를 넘기기를 기다리는 열쇠다. 다시 볼 때 끝난 것으로 보지 않는다 */
    final Set<String> handingOver = new HashSet<>();
    /** 열쇠마다 마지막으로 청하거나 손댄 차례 번호다 */
    final Map<String, Long> touched = new HashMap<>();
    long changes;


    /** 이 줄에서 브라우저 차례를 쥔 쪽이다. */
    static final class BrowserTurnHolder {
        final String key;
        Instant grantedAt;
        /** 받은 뒤 브라우저 호출이 통과했다 */
        boolean used;
        /** 로그인을 기다리며 쥔 때. 사람이 카드에서 요청을 보내면 다시 센다 */
        Instant loginSince;


        BrowserTurnHolder(String key, Instant grantedAt) {
            this.key = key;
            this.grantedAt = grantedAt;
        }
    }
}
