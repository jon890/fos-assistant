package com.bifos.assistant.browser.login.domain;

import com.google.common.net.InternetDomainName;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 사이트의 이름표다(docs/features/browser/in-chat-login/design.md 의 「PR1 사이트와 이름」, 스펙 DECISION40).
 *
 * <p>사이트는 로그인 화면의 등록 도메인이다. 이름표가 있으면 그 이름을, 없으면 사이트를 그대로 부른다. 모델이 쓴 글로 정하지 않도록 이
 * 상수 표 하나에만 둔다. 플러그인 이름이 아니라 사이트 이름이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginSites {

    /** 등록 도메인에 붙인 이름과, 로그인 화면과 별도로 쓰는 서비스 도메인이다. */
    private static final Map<String, Site> NAMES = Map.of(
        "naver.com", new Site("네이버"),
        "wanted.jobs", new Site("원티드", List.of("wanted.co.kr")),
        "linkedin.com", new Site("LinkedIn"),
        "google.com", new Site("Google"),
        "kakao.com", new Site("카카오"));

    /**
     * 로그인 화면과 계정 관리 화면이 한 호스트에 함께 있는 계정 로그인 호스트다(설계 「PR1 막는 사이트의 묶음」, DECISION18). 로그인 정보를 저장하는
     * 판정에서도 막는 목록에서 뺀 호스트다.
     */
    static final List<String> ACCOUNT_LOGIN = List.of("nid.naver.com", "accounts.google.com", "accounts.kakao.com", "appleid.apple.com");


    private record Site(String name, List<String> serviceDomains) {
        Site(String name) {
            this(name, List.of());
        }
    }


    /** 그 호스트가 계정 로그인 호스트이거나 그 아래 호스트인가. */
    public static boolean accountLogin(String host) {
        return ACCOUNT_LOGIN.stream().anyMatch(site -> belongs(host, site));
    }


    /** 사이트를 부르는 이름이다. 이름표가 없으면 사이트 그대로다. */
    public static String name(String site) {
        return Optional.ofNullable(NAMES.get(site)).map(Site::name).orElse(site);
    }


    /** 등록 도메인과 이름표가 선언한 서비스 도메인, 그리고 각 하위 호스트의 쿠키만 일치한다. */
    public static boolean cookieDomain(String site, String host) {
        Site label = NAMES.get(site);
        return belongs(host, site) || (label != null && label.serviceDomains().stream().anyMatch(domain -> belongs(host, domain)));
    }


    /**
     * 로그인 호스트의 사이트(등록 도메인)다. 공개 접미사 목록의 사설 접미사까지 넣어 계산한다(스펙 DECISION5, DECISION18, 설계 DECISION15). 예를
     * 들어 {@code nid.naver.com} 은 {@code naver.com} 이다. IP 이거나 공개 접미사 아래가 아니면 빈 값이다.
     */
    public static Optional<String> site(String host) {
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        try {
            InternetDomainName name = InternetDomainName.from(normalize(host));
            return name.isUnderPublicSuffix() ? Optional.of(name.topPrivateDomain().toString()) : Optional.empty();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return Optional.empty();
        }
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
