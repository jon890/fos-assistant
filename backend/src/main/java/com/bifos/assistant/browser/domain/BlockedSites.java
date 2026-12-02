package com.bifos.assistant.browser.domain;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 에이전트가 보지도 열지도 않는 사이트의 기본 목록이다(docs/features/browser/agent-browser/design.md 의 「PR2 막는 사이트」).
 *
 * <p>항목과 같은 호스트와 그 아래 호스트를 막는다. 돈이 오가거나(은행, 카드, 증권, 간편결제), 본인 인증으로 민원을 내거나(정부 누리집),
 * 계정과 비밀번호를 바꾸는 화면이다. 그 사이트에서 에이전트가 할 일이 없고, 화면 글이 모델에 들어가는 것만으로 위험하다. 관리자가 그룹마다 더하는
 * 목록은 같은 규칙으로 맞춘다(「PR4 관리자가 더하는 막는 사이트」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BlockedSites {

    /** 기본 목록이다. 소문자 호스트이고 앞의 점이 없다. */
    public static final List<String> DEFAULTS = List.of(
        // 은행과 카드
        "kbstar.com", "shinhan.com", "wooribank.com", "hanabank.com", "ibk.co.kr", "nonghyup.com", "kakaobank.com",
        "kbcard.com", "shinhancard.com", "samsungcard.com", "hyundaicard.com", "lottecard.co.kr", "bccard.com", "wooricard.com",
        // 증권과 간편결제
        "kiwoom.com", "miraeasset.com", "samsungpop.com", "tossinvest.com", "toss.im", "pay.naver.com", "kakaopay.com",
        "paypal.com",
        // 결제대행의 카드 입력 화면. 쇼핑몰 화면에 끼워져 뜨므로 사진에서도 막는다(「PR4 화면 사진」)
        "tosspayments.com", "inicis.com", "kcp.co.kr", "nicepay.co.kr", "payco.com", "danal.co.kr", "stripe.com",
        // 정부 누리집의 본인 인증과 민원. 정부24(www.gov.kr)만 막는다. 다른 *.gov.kr 은 공개 정보를 읽는 곳이다
        "www.gov.kr", "hometax.go.kr", "wetax.go.kr",
        // 계정과 비밀번호
        "accounts.google.com", "myaccount.google.com", "passwords.google.com", "nid.naver.com", "accounts.kakao.com",
        "appleid.apple.com", "account.apple.com", "account.microsoft.com", "1password.com", "bitwarden.com", "lastpass.com");
    /**
     * 「계정 로그인 화면」 묶음이다(docs/features/browser/in-chat-login/design.md 의 「PR1 막는 사이트의 묶음」). 로그인 화면과 계정 관리 화면이 한
     * 호스트에 함께 있다. 에이전트 도구는 지금처럼 막고, 로그인 정보의 저장과 넣기는 막지 않는다(스펙 DECISION29).
     */
    public static final List<String> ACCOUNT_LOGIN = List.of(
        "nid.naver.com", "accounts.google.com", "accounts.kakao.com", "appleid.apple.com");
    /** 관리자가 더하는 항목의 모양이다. 점이 하나 이상 든 소문자 ASCII 호스트 이름이다. */
    private static final Pattern SITE = Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");


    /** 그 주소의 호스트가 목록에 든 사이트인가. 주소를 읽지 못하면 거짓이다. 웹 주소인지는 따로 본다. */
    public static boolean blocked(String url) {
        return blocked(url, List.of());
    }


    /** 기본 목록과 {@code extra}(관리자가 더한 목록) 가운데 하나에 든 사이트인가. */
    public static boolean blocked(String url, Collection<String> extra) {
        String host = host(url);
        if (host.isEmpty()) {
            return false;
        }
        return DEFAULTS.stream().anyMatch(site -> matches(host, site)) || extra.stream().anyMatch(site -> matches(host, site));
    }


    /** 그 주소의 호스트가 「계정 로그인 화면」 묶음({@link #ACCOUNT_LOGIN})에 드는가. 주소를 읽지 못하면 거짓이다. */
    public static boolean accountLogin(String url) {
        String host = host(url);
        return !host.isEmpty() && ACCOUNT_LOGIN.stream().anyMatch(site -> matches(host, site));
    }


    /**
     * 로그인 정보를 저장하거나 넣지 않을 사이트인가. 기본 목록에서 「계정 로그인 화면」 묶음({@link #ACCOUNT_LOGIN})만 빼고, 관리자가 더한
     * 목록은 모두 본다. 주소를 읽지 못하면 막는다.
     */
    public static boolean loginBlocked(String url, Collection<String> extra) {
        String host = host(url);
        if (host.isEmpty()) {
            return true;
        }
        return DEFAULTS.stream().filter(site -> !ACCOUNT_LOGIN.contains(site)).anyMatch(site -> matches(host, site))
            || extra.stream().anyMatch(site -> matches(host, site));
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
