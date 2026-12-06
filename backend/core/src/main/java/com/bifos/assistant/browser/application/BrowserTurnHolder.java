package com.bifos.assistant.browser.application;

import java.time.Instant;

/** {@link BrowserTurnLine} 에서 브라우저 차례를 쥔 쪽이다. */
final class BrowserTurnHolder {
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
