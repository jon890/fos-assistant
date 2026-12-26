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
        SITE_DISPLAY,
        PICTURE,
        PRESS,
        KEEP,
        FILL,
        AUTH,
        TABS,
        RESUME,
        CLEAR,
        CLOSE,
        /** 값을 넣은 문서를 떠난 전용 로그인 창을 일반 탭으로 바꾼다. 떠난 것을 확인하지 못하면 거절한다. */
        RELEASE,
        MARKED
    }

    /**
     * 서명을 확인한 서비스의 거절이다. {@code code} 는 서비스가 정한 원인 code(예: {@code blocked_site}, {@code page_changed})이고 화면 글과 값은 담지
     * 않는다. 닿지 못한 실패는 이 예외가 아니다.
     */
    final class Refused extends IllegalStateException {

        private final String code;


        public Refused(String code) {
            super("login operation refused code=" + code);
            this.code = code;
        }


        public String code() {
            return code;
        }
    }


    /**
     * 정한 동작 하나를 서명하고 봉인해 보낸다.
     *
     * @throws Refused 서비스가 서명한 거절로 답했다
     * @throws IllegalStateException 닿지 못했거나 응답을 확인하지 못했다
     */
    JsonNode call(Target target, Action action, String caller, Map<String, ?> request);


    default JsonNode call(Target target, Action action, Map<String, ?> request) {
        return call(target, action, BrowserScreenLink.LOGIN, request);
    }


    /**
     * 비서가 고른 칸에 저장한 값을 넣는 요청을 봉인해 보낸다. 값은 {@code values} 와 {@code account} 의 문자 배열이고 부르는 쪽이 지운다.
     *
     * @throws Refused 서비스가 서명한 거절로 답했다
     * @throws IllegalStateException 닿지 못했거나 응답을 확인하지 못했다. 값을 냈는지 모른다
     */
    JsonNode fillPicked(Target target, Map<String, ?> request);


    /** 수락된 구독만 돌려준다. 닫은 뒤에는 이 구독의 사건을 넘기지 않는다. */
    Runnable watch(Target target, String tabId, String mode, String host, Consumer<JsonNode> receive, Runnable lost);


    void clearCookies(Target target, List<String> domains);
}
