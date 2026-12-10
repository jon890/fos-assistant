package com.bifos.assistant.browser.domain;

import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 브라우저가 읽는 웹 주소에서 호스트 이름을 꺼낸다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WebHosts {

    /**
     * 소문자 호스트다. 끝의 점을 뗀다. {@code URI} 가 읽지 못하는 주소(쿼리의 {@code |}, 밑줄 든 호스트)도 Chrome 은 열므로 직접
     * 자른다. {@code ://} 뒤부터 {@code / ? #} 앞까지에서 사용자 정보와 port 를 뗀다. 호스트가 없으면 빈 글이다.
     */
    public static String host(String url) {
        if (url == null) {
            return "";
        }
        String rest = url.strip();
        int scheme = rest.indexOf("://");
        if (scheme < 0) {
            return "";
        }
        rest = rest.substring(scheme + 3);
        int end = rest.length();
        for (char stop : new char[] {'/', '?', '#', '\\'}) {
            int at = rest.indexOf(stop);
            if (at >= 0 && at < end) {
                end = at;
            }
        }
        String authority = rest.substring(0, end);
        String host = authority.substring(authority.lastIndexOf('@') + 1);
        if (host.startsWith("[")) {
            host = host.indexOf(']') > 0 ? host.substring(0, host.indexOf(']') + 1) : host;
        } else if (host.indexOf(':') >= 0) {
            host = host.substring(0, host.indexOf(':'));
        }
        return host.toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }
}
