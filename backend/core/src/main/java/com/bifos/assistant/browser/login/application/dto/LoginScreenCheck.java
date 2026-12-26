package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;

/**
 * 비서가 쓰는 탭 하나를 로그인 화면인지 본 결과다. 화면 글과 판단 답은 담지 않는다.
 *
 * @param verdict 판정
 * @param url 판단한 화면의 최상위 주소. 읽지 못했으면 빈 글이다
 * @param https 최상위 화면이 {@code https} 인가
 * @param site 최상위 화면의 등록 도메인. 모르면 호스트, 읽지 못했으면 빈 글이다
 * @param siteBlocked 판단한 모델이 사이트가 로그인을 막은 화면이라고 보았는가. 카드를 청하는 쪽이 카드까지 넘긴다
 * @param entrance 비서가 로그인을 요청한 화면에 로그인 입구만 있다고 보았는가. 카드를 청하는 쪽이 넘겨, 그사이 화면의 광고가 바뀌어도 서버가 입구를 누른다
 * @param signedIn 원래 사이트에 이미 로그인됐다고 보았는가. {@code NOT_LOGIN} 에는 넘어가는 중인 화면도 들어가 판정만으로는 알 수 없다
 * @param wayPress 조작이 노린 요소가 모두 비서가 눌러도 되는 것인가. 다른 로그인 방법을 여는 탭, 화면을 가린 안내 창의 닫기, 코드가 보이는 화면의 확인과 새 코드 받기다
 */
public record LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site, boolean siteBlocked, boolean entrance, boolean signedIn,
    boolean wayPress) {


    /** 화면 요약을 읽지 못했다. */
    public static final LoginScreenCheck UNREADABLE = new LoginScreenCheck(ScreenVerdict.UNREADABLE, "", false, "");

    /** 비서가 누를 요소를 보지 않은 결과다. */
    public LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site, boolean siteBlocked, boolean entrance, boolean signedIn) {
        this(verdict, url, https, site, siteBlocked, entrance, signedIn, false);
    }


    /** 막히지 않은 화면의 결과다. */
    public LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site) {
        this(verdict, url, https, site, false);
    }


    /** 로그인 입구만 있는 화면이 아닌 결과다. */
    public LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site, boolean siteBlocked) {
        this(verdict, url, https, site, siteBlocked, false);
    }


    /** 이미 로그인됐다는 답이 없는 결과다. */
    public LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site, boolean siteBlocked, boolean entrance) {
        this(verdict, url, https, site, siteBlocked, entrance, false);
    }
}
