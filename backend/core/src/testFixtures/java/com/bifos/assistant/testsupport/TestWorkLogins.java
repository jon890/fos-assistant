package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.loginattempt.application.WorkLogins;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** 일마다 적는 자동 로그인 기록의 대역이다. DB 대신 메모리에 적는다. */
public final class TestWorkLogins {

    private TestWorkLogins() {
    }


    /** 기회를 세지 않는다. 자동 로그인 횟수가 아닌 것을 보는 테스트가 쓴다. */
    public static WorkLogins unlimited() {
        return new WorkLogins((browserKey, change) -> {
            change.apply(null);
            return true;
        });
    }


    /** 실제처럼 일마다 센다. */
    public static WorkLogins counting() {
        Map<BrowserKey, String> rows = new ConcurrentHashMap<>();
        return new WorkLogins((browserKey, change) -> {
            Optional<String> next = change.apply(rows.get(browserKey));
            next.ifPresent(json -> rows.put(browserKey, json));
            return next.isPresent();
        });
    }
}
