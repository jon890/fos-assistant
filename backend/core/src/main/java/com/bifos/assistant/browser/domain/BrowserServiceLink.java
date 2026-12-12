package com.bifos.assistant.browser.domain;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.function.Consumer;
import java.util.function.Supplier;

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


    /**
     * 준비 확인을 한 번 불러 이미지가 알린 commit 을 읽는다. 다시 뜨기를 기다리지 않는다. 운영 배포 검사의 조회가 쓴다.
     */
    ServiceVersion version(String containerId, URI cdp);


    /**
     * 서비스가 Chromium 에 붙어 화면 동작을 바로 받을 수 있는가. 준비 확인을 한 번 불러 본다. 닿지 못했거나 붙지 않았으면 거짓이다.
     */
    boolean attached(String containerId, URI cdp);


    /**
     * 서비스가 Chromium 에 붙을 때까지 다시 묻는다. 붙기 전에 열어 주면 새로 켠 브라우저의 첫 화면 동작이 붙는 시간만큼 늦거나 실패한다.
     *
     * @param left 남은 시간. 0 이하가 되면 그만 묻는다
     * @param pause 다시 묻기 전에 그 시간만큼 쉬는 일
     * @return 붙었으면 참. 남은 시간이 다하도록 붙지 않았으면 거짓이다
     */
    default boolean awaitAttached(String containerId, URI cdp, Supplier<Duration> left, Duration poll, Consumer<Duration> pause) {
        while (!attached(containerId, cdp)) {
            Duration remaining = left.get();
            if (remaining.isNegative() || remaining.isZero()) {
                return false;
            }
            pause.accept(remaining.compareTo(poll) < 0 ? remaining : poll);
        }
        return true;
    }


    /** 켠 직후 빈 화면 하나만 남기고 복원된 탭을 닫는다. 실패는 종류만 경고 로그에 남기고 던지지 않는다. */
    void trim(Long browserId, String containerId, URI cdp);


    /** 그 프로필 폴더에서 보존 기간이 지난 동작 기록 파일을 지운다. 지우지 못하면 던진다. */
    void pruneLogs(String profileKey, LocalDate todayUtc);


    /** 앞 기동이 넘긴 열쇠를 이번 기동이 다시 만들 수 있는가. 서버 비밀값을 이번에 새로 만들었으면 거짓이고, 그러면 뜰 때 넘긴 표시를 모두 비운다. */
    boolean keysPersist();
}
