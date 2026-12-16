package com.bifos.assistant.browser.application.port;

import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;

/** 브라우저를 쓸 수 있는 상태로 바꾸기 전에 대기 중인 쿠키 삭제를 처리한다. */
public interface BrowserStartupCookies {

    void clearPending(Long userId, Target target);


    /** 그 사용자의 사이트 쿠키 삭제가 남아 있는가. 구현이 없으면 없는 것으로 본다. */
    default boolean pending(Long userId) {
        return false;
    }
}
