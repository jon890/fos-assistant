package com.bifos.assistant.browser.domain;

import java.net.URI;
import java.time.LocalDate;

/**
 * 컨테이너 안의 브라우저 서비스와 주고받는 일이다(docs/features/browser/browser-service/design.md). 켜기와 되살리기는 이 포트만 부르고
 * 열쇠와 서명은 구현이 갖는다.
 */
public interface BrowserServiceLink {

    /** 그 컨테이너의 열쇠를 만들어 프로필 폴더에 쓴다. 컨테이너를 켜기 전에 부른다. 쓰지 못하면 던진다. */
    void handKey(String profileKey, String containerId);


    /** 남은 열쇠 파일을 지운다. 던지지 않는다. 새 이미지는 열쇠를 읽고 지우지만 옛 이미지는 지우지 않아, 준비된 뒤에도 부른다. */
    void dropKey(String profileKey);


    /** 그 쓰려는 쪽이 서비스 동작을 하나라도 쓰는가. 쓰지 않으면 버전을 확인하지 않는다. */
    boolean uses(BrowserUse use);


    /**
     * 준비 확인을 부른다.
     *
     * @param awaitRestart 닿지 못했을 때 서비스가 다시 뜨기를 기다려 볼지. 켜는 중에는 부르는 쪽이 되풀이하므로 거짓이다
     */
    ServiceState state(String containerId, URI cdp, BrowserUse use, boolean awaitRestart);


    /** 켠 직후 빈 화면 하나만 남기고 복원된 탭을 닫는다. 실패는 종류만 경고 로그에 남기고 던지지 않는다. */
    void trim(Long browserId, String containerId, URI cdp);


    /** 그 프로필 폴더에서 보존 기간이 지난 동작 기록 파일을 지운다. 지우지 못하면 던진다. */
    void pruneLogs(String profileKey, LocalDate todayUtc);


    /** 앞 기동이 넘긴 열쇠를 이번 기동이 다시 만들 수 있는가. 서버 비밀값을 이번에 새로 만들었으면 거짓이고, 그러면 뜰 때 넘긴 표시를 모두 비운다. */
    boolean keysPersist();
}
