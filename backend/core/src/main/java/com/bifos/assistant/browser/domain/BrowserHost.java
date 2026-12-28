package com.bifos.assistant.browser.domain;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 브라우저를 갖고 있는 곳이다. 켜고 닫고 상태를 답하고 로그인 상태를 보관한다(docs/features/browser/browser-runtime/design.md 의 「갖고 있는 곳의 계약」).
 *
 * <p>사용자와 승인은 모른다. 프로필 식별자와 번호만 받는다. 켜져 있는 브라우저는 프로필 식별자마다 하나다.
 *
 * <p>곳에 닿지 못하거나 답을 읽지 못하면 런타임 예외를 던진다. 없는 브라우저로 답하지 않는다. 켜기만 던지지 않고 까닭을 답한다. 예외 메시지에 응답
 * 본문과 주소를 싣지 않는다. 바꾸는 요청은 이미 처리됐을 수 있어 다시 보내지 않고, 남은 것은 {@link #list} 로 찾아 치운다.
 */
public interface BrowserHost {

    /** 부르는 쪽이 켜기와 상태 묻기 동안 브라우저 줄의 번호를 넣는 MDC 칸이다. 구현은 {@link BrowserRef} 를 로그에 풀지 않으므로 이 번호로 어느 줄인지 적는다. */
    String LOG_ROW = "browser_row_id";


    /**
     * 그 프로필로 새 브라우저를 켜고, 화면 동작을 바로 받을 수 있을 때 돌아온다. 창은 빈 화면 하나다. 같은 프로필로 남은 브라우저는 먼저 치운다.
     * 못 켜면 만든 것을 치우고 까닭을 답한다.
     *
     * @param limit 켠 뒤 준비를 기다리는 시간
     */
    Opening open(String profileKey, Duration limit);


    /**
     * 정상으로 닫고, 그 프로필에 넘기려고 남긴 열쇠도 지운다. 로그인 상태를 저장할 시간을 준다. 이미 없어도 성공이다. 닫지 못하면 던지고 열쇠는
     * 다음 닫기에 맡긴다.
     *
     * @param browser 비어 있으면 열쇠만 지운다
     */
    void close(String profileKey, @Nullable BrowserRef browser);


    /** 저장을 기다리지 않고 그 브라우저만 버린다. 프로필에 남긴 열쇠는 새 브라우저의 것일 수 있어 건드리지 않는다. 이미 없어도 성공이다. */
    void discard(BrowserRef browser);


    /** 이 설치가 켠 브라우저를 끝난 것까지 모두 돌려준다. */
    List<HostedBrowser> list();


    /**
     * 화면 동작이 그 브라우저를 부를 길을 곳에 새로 물어 찾아 둔다. 뒤이은 화면 동작은 찾아 둔 길만 쓴다. 서비스에는 묻지 않는다.
     *
     * @return 찾았으면 참. 브라우저가 없거나 부를 길이 없으면 거짓이고 찾아 둔 길도 지운다
     */
    boolean locate(BrowserRef browser);


    /**
     * 지금 쓸 수 있는가.
     *
     * @param use 쓰려는 쪽. 쪽마다 있어야 하는 동작이 다르다
     * @param waitForRecovery 참이면 서비스가 다시 뜨는 것을 기다려 본다
     */
    BrowserHealth health(BrowserRef browser, BrowserUse use, boolean waitForRecovery);


    /** 운영 배포 검사가 읽는 버전이다. 모르는 칸은 비운다. */
    HostedVersion version(BrowserRef browser);


    /** 그 프로필에 보관한 로그인 상태를 되돌릴 수 없게 지운다. 보관한 것이 없어도 성공이다. */
    void wipe(String profileKey);


    /** 앞 기동이 켠 브라우저를 이번 기동이 다룰 수 있는가. 거짓이면 켜져 있던 브라우저는 다음에 쓸 때 한 번 껐다 켜야 한다. */
    boolean controlsEarlierBrowsers();
}
