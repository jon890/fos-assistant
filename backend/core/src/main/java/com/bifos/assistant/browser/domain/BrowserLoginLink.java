package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

/** 로그인 전용 동작만 받는다. 대상은 로그인 흐름이 확인한 컨테이너로 고정한다. */
public interface BrowserLoginLink {
    enum Action {
        OPEN,
        REOPEN,
        READ,
        PICTURE,
        PRESS,
        KEEP,
        FILL,
        AUTH,
        TABS,
        CHECK,
        RESUME,
        CLEAR,
        CLOSE,
        MARKED
    }


    JsonNode call(Target target, Action action, String caller, Map<String, ?> request);


    default JsonNode call(Target target, Action action, Map<String, ?> request) {
        return call(target, action, BrowserScreenLink.LOGIN, request);
    }


    /** 수락된 구독만 돌려준다. 닫은 뒤에는 이 구독의 사건을 넘기지 않는다. */
    Runnable watch(Target target, String tabId, String mode, String host, Consumer<JsonNode> receive, Runnable lost);


    void clearCookies(Target target, List<String> domains);
}
