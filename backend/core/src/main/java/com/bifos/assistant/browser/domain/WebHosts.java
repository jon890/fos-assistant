package com.bifos.assistant.browser.domain;

import com.google.common.net.InternetDomainName;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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


    /** 등록 도메인 앞에 붙은 이름들이다. {@code m.pay.example.co.kr} 이면 {@code m} 과 {@code pay} 다. 등록 도메인을 모르는 호스트는 끝의 두 이름을 뺀다. */
    static List<String> subdomains(String url) {
        String host = host(url);
        List<String> labels = List.of(host.split("\\."));
        int registered = registeredDomain(host).map(domain -> domain.split("\\.").length).orElse(2);
        return labels.subList(0, Math.max(0, labels.size() - registered));
    }


    /** 공개 접미사 목록의 사설 접미사까지 넣어 계산한 등록 도메인이다. IP 이거나 공개 접미사 아래가 아니거나 도메인 이름으로 읽지 못하면 빈 값이다. */
    public static Optional<String> registeredDomain(String host) {
        try {
            InternetDomainName name = InternetDomainName.from(host);
            return name.isUnderPublicSuffix() ? Optional.of(name.topPrivateDomain().toString()) : Optional.empty();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return Optional.empty();
        }
    }
}
