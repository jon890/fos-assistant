package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginForm;
import java.util.Locale;

/** 브라우저 서비스로 읽은 최상위 문서의 판정과 그 탭의 주소다. {@code tabUrl} 은 조각까지 담은 주소라 서비스가 탭을 확인할 때 쓰는 값과 같다. */
public record LoginTopRead(LoginForm form, String tabUrl) {

    /** 최상위 호스트다. 소문자이고 끝의 점은 뗀다. */
    public String host() {
        return WebHosts.host(form.url()).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }
}
