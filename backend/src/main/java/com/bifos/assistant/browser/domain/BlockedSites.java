package com.bifos.assistant.browser.domain;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 그룹에서 막는 호스트와 로그인 정보를 저장하거나 넣지 않는 호스트를 판정한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BlockedSites {

    /** 로그인 정보를 저장하거나 넣지 않는 호스트다. 브라우저 도구의 접근 판정에는 쓰지 않는다. */
    private static final List<String> LOGIN_BLOCKED = List.of(
        // 은행과 카드
        "kbstar.com", "shinhan.com", "wooribank.com", "hanabank.com", "ibk.co.kr", "nonghyup.com", "kakaobank.com",
        "kbcard.com", "shinhancard.com", "samsungcard.com", "hyundaicard.com", "lottecard.co.kr", "bccard.com", "wooricard.com",
        // 증권과 간편결제
        "kiwoom.com", "miraeasset.com", "samsungpop.com", "tossinvest.com", "toss.im", "pay.naver.com", "kakaopay.com",
        "paypal.com",
        // 결제대행
        "tosspayments.com", "inicis.com", "kcp.co.kr", "nicepay.co.kr", "payco.com", "danal.co.kr", "stripe.com",
        // 정부 누리집의 본인 인증과 민원. 정부24(www.gov.kr)만 막는다. 다른 *.gov.kr 은 공개 정보를 읽는 곳이다
        "www.gov.kr", "hometax.go.kr", "wetax.go.kr",
        // 계정과 비밀번호
        "myaccount.google.com", "passwords.google.com",
        "account.apple.com", "account.microsoft.com", "1password.com", "bitwarden.com", "lastpass.com");
    /** 관리자가 더하는 항목의 모양이다. 점이 하나 이상 든 소문자 ASCII 호스트 이름이다. */
    private static final Pattern SITE = Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");


    /** 그 주소의 호스트가 관리자가 설정한 목록에 있는가. 주소를 읽지 못하면 거짓이다. */
    public static boolean blocked(String url, Collection<String> sites) {
        String host = host(url);
        return !host.isEmpty() && sites.stream().anyMatch(site -> matches(host, site));
    }


    /**
     * 로그인 정보를 저장하거나 넣지 않을 사이트인가. 로그인 전용 목록과 관리자 목록을 모두 본다.
     * 계정 로그인 호스트는 로그인 전용 목록에서 제외한다. 주소를 읽지 못하면 막는다.
     */
    public static boolean loginBlocked(String url, Collection<String> sites) {
        String host = host(url);
        return host.isEmpty() || LOGIN_BLOCKED.stream().anyMatch(site -> matches(host, site))
            || sites.stream().anyMatch(site -> matches(host, site));
    }


    /**
     * 관리자가 넣은 글을 항목 모양으로 바꾼다. 주소면 호스트만 남기고 앞의 {@code *.} 와 점을 뗀다. 모양이 맞지 않으면 빈 값이다.
     */
    public static Optional<String> site(String input) {
        String value = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        value = value.contains("://") ? host(value) : value.replaceAll("[/?#].*$", "");
        value = value.replaceFirst("^\\*\\.", "").replaceAll("^\\.+|\\.+$", "");
        return SITE.matcher(value).matches() ? Optional.of(value) : Optional.empty();
    }


    private static boolean matches(String host, String site) {
        return host.equals(site) || host.endsWith("." + site);
    }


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
