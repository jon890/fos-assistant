package com.bifos.assistant.browser.login.domain;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 사이트의 이름표다(docs/features/in-chat-login/design.md 의 「PR1 사이트와 이름」, 스펙 DECISION40).
 *
 * <p>사이트는 로그인 화면의 등록 도메인이다. 이름표가 있으면 그 이름을, 없으면 사이트를 그대로 부른다. 모델이 쓴 글로 정하지 않도록 이
 * 상수 표 하나에만 둔다. 플러그인 이름이 아니라 사이트 이름이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginSites {

    /** 등록 도메인과 부르는 이름이다. */
    static final Map<String, String> NAMES = Map.of(
        "naver.com", "네이버",
        "wanted.jobs", "원티드",
        "linkedin.com", "LinkedIn",
        "google.com", "Google",
        "kakao.com", "카카오",
        "coupang.com", "쿠팡",
        "github.com", "GitHub");


    /** 사이트를 부르는 이름이다. 이름표가 없으면 사이트 그대로다. */
    public static String name(String site) {
        return Optional.ofNullable(NAMES.get(site)).orElse(site);
    }


    /** 호스트가 그 사이트이거나 그 아래 호스트인가. 둘 다 소문자로 비교하고 끝의 점은 뗀다. */
    public static boolean belongs(String host, String site) {
        if (host == null || site == null || host.isBlank() || site.isBlank()) {
            return false;
        }
        String h = normalize(host);
        String s = normalize(site);
        return h.equals(s) || h.endsWith("." + s);
    }


    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }
}
