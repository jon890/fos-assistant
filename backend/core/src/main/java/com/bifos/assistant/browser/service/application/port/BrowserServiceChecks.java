package com.bifos.assistant.browser.service.application.port;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;

/** 브라우저를 갖고 있는 곳의 구현이 켜기와 상태 확인에서 우리 서비스에 묻는 것이다. 찾아 둔 길로만 부르고, 부르는 쪽 도메인은 쓰지 않는다. */
public interface BrowserServiceChecks {

    /**
     * 준비 확인을 부른다.
     *
     * @param awaitRestart 닿지 못했을 때 서비스가 다시 뜨기를 기다려 볼지. 켜는 중에는 부르는 쪽이 되풀이하므로 거짓이다
     */
    ServiceState state(BrowserRef browser, BrowserUse use, boolean awaitRestart);


    /** 준비 확인을 한 번 불러 이미지가 알린 commit 을 읽는다. 다시 뜨기를 기다리지 않는다. */
    ServiceVersion version(BrowserRef browser);


    /** 서비스가 Chromium 에 붙어 화면 동작을 바로 받을 수 있는가. 준비 확인을 한 번 불러 본다. 닿지 못했거나 붙지 않았으면 거짓이다. */
    boolean attached(BrowserRef browser);


    /** 켠 직후 빈 화면 하나만 남기고 복원된 탭을 닫는다. 실패는 종류만 경고 로그에 남기고 던지지 않는다. */
    void trim(BrowserRef browser);
}
