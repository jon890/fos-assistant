package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;

/**
 * 비서가 쓰는 탭 하나를 로그인 화면인지 본 결과다. 화면 글과 판단 답은 담지 않는다.
 *
 * @param verdict 판정
 * @param url 판단한 화면의 최상위 주소. 읽지 못했으면 빈 글이다
 * @param https 최상위 화면이 {@code https} 인가
 * @param site 최상위 화면의 등록 도메인. 모르면 호스트, 읽지 못했으면 빈 글이다
 */
public record LoginScreenCheck(ScreenVerdict verdict, String url, boolean https, String site) {

    /** 화면 요약을 읽지 못했다. */
    public static final LoginScreenCheck UNREADABLE = new LoginScreenCheck(ScreenVerdict.UNREADABLE, "", false, "");
}
