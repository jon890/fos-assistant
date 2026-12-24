package com.bifos.assistant.browser.login.domain;

import com.google.common.net.InternetDomainName;
import java.net.IDN;
import java.net.URI;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 사이트의 이름표다(docs/features/browser/in-chat-login/design.md 의 「PR1 사이트와 이름」, 스펙 DECISION40).
 *
 * <p>사이트는 로그인 화면의 등록 도메인이다. 이름표가 있으면 그 이름을, 없으면 사이트를 그대로 부른다. 모델이 쓴 글로 정하지 않도록 이
 * 상수 표 하나에만 둔다. 플러그인 이름이 아니라 사이트 이름이다. 간편 로그인 제공자도 같은 표의 이름을 쓴다. 화면은 이름이 아니라 카드가 준 도메인으로
 * 로고를 찾는다({@code web/src/lib/service-marks.ts}).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginSites {

    private static final int MAX_SHOWN_NAME = 64;
    private static final int MAX_CANDIDATE_NAME = 256;
    private static final Pattern SHOWN_SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern SHOWN_CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    /** 정규화한 뒤에도 남는 점과 점처럼 보이는 글자다. 다른 도메인을 흉내 낸 이름을 찾을 때만 점으로 본다. */
    private static final String DOT_SHAPES = ".\u3002\u00b7\u02d9\u0660\u06f0\u0701\u0702\u16eb\u2022\u2027\u2219\u22c5\u2e31\u2e33\u30fb\ua4f8\ua78f";
    private static final Pattern DOTS = Pattern.compile(" *+[" + DOT_SHAPES + "][ " + DOT_SHAPES + "]*+");
    private static final Pattern HOST_LIKE = Pattern.compile("(?<![\\p{L}\\p{N}-])[\\p{L}\\p{N}-]++(?:\\.[\\p{L}\\p{N}-]++)++");
    private static final String MARKUP_DELIMITERS = "[]()<>";

    /** 등록 도메인에 붙인 이름과, 로그인 화면과 별도로 쓰는 서비스 도메인이다. */
    private static final Map<String, Site> NAMES = Map.of(
        "naver.com", new Site("네이버"),
        "wanted.jobs", new Site("원티드", List.of("wanted.co.kr")),
        "linkedin.com", new Site("LinkedIn"),
        "google.com", new Site("Google"),
        "kakao.com", new Site("카카오"),
        "coupang.com", new Site("쿠팡"),
        "apple.com", new Site("Apple"),
        "facebook.com", new Site("Facebook"));


    private record Site(String name, List<String> serviceDomains) {
        Site(String name) {
            this(name, List.of());
        }
    }


    /** 사이트를 부르는 이름이다. 이름표의 등록 도메인이나 서비스 도메인이면 그 이름이고, 이름표가 없으면 사이트 그대로다. */
    public static String name(String site) {
        return label(site).map(Map.Entry::getValue).map(Site::name).orElse(site);
    }


    /** 카드 색을 고를 때만 쓰는 이름표의 등록 도메인이다. */
    public static String markSite(String site) {
        return label(site).map(Map.Entry::getKey).orElse(site);
    }


    /** 그 사이트가 등록 도메인이거나 서비스 도메인인 이름표다. */
    private static Optional<Map.Entry<String, Site>> label(String site) {
        if (site == null) {
            return Optional.empty();
        }
        Site own = NAMES.get(site);
        if (own != null) {
            return Optional.of(Map.entry(site, own));
        }
        return NAMES.entrySet().stream().filter(entry -> entry.getValue().serviceDomains().contains(site)).findFirst();
    }


    /**
     * 한 서비스가 함께 쓰는 등록 도메인들이다. 이름표의 등록 도메인과 서비스 도메인이고, 어느 쪽으로 물어도 같은 목록이다. 이름표가 없으면 그 사이트 하나다.
     */
    public static List<String> serviceDomains(String site) {
        return label(site).map(entry -> Stream.concat(Stream.of(entry.getKey()), entry.getValue().serviceDomains().stream()).toList())
            .orElseGet(() -> site == null ? List.of() : List.of(site));
    }


    /**
     * 호스트가 그 사이트의 서비스 도메인({@link #serviceDomains}) 가운데 하나에 들면 그 등록 도메인이다. 간편 로그인이 돌아온 원래 사이트 화면에 값을 넣고
     * 저장할 줄을 정한다. 로그인 주소와 서비스 주소의 등록 도메인이 다른 사이트는 값을 넣은 화면의 등록 도메인이 줄이다. 어디에도 들지 않으면 빈 값이다.
     */
    public static Optional<String> serviceSite(String site, String host) {
        if (site == null || site.isBlank()) {
            return Optional.empty();
        }
        return serviceDomains(site).stream().filter(domain -> belongs(host, domain)).findFirst();
    }


    /** 이름표의 이름으로 사이트를 찾는다. 제공자 도메인 없이 저장된 옛 간편 로그인 기록에 도메인을 붙일 때 쓴다. 대소문자를 가리지 않는다. */
    public static Optional<String> siteOfName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String wanted = name.strip().toLowerCase(Locale.ROOT);
        return NAMES.entrySet().stream()
            .filter(entry -> entry.getValue().name().toLowerCase(Locale.ROOT).equals(wanted))
            .map(Map.Entry::getKey)
            .findFirst();
    }


    /** 등록 도메인과 이름표가 선언한 서비스 도메인, 그리고 각 하위 호스트의 쿠키만 일치한다. */
    public static boolean cookieDomain(String site, String host) {
        return cookieDomains(site).stream().anyMatch(domain -> belongs(host, domain));
    }


    public static List<String> cookieDomains(String site) {
        Site label = NAMES.get(site);
        return label == null ? List.of(site) : Stream.concat(Stream.of(site), label.serviceDomains().stream()).toList();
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


    /**
     * 주소의 사이트(등록 도메인)다. 넘기기의 사이트 이름과 화면 사건의 탭마다 {@code site} 가 쓴다(docs/features/browser/handoff-screen/design.md 의
     * 「서버의 비서 글(3번)」). 주소를 풀지 못하거나 호스트가 없거나 {@link #site} 가 정하지 못하면 빈 값이다.
     */
    public static Optional<String> urlSite(String url) {
        if (url == null || url.isBlank()) {
            return Optional.empty();
        }
        try {
            return site(URI.create(url).getHost());
        } catch (IllegalArgumentException ex) {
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


    /** 저장 줄의 사이트 열쇠다. 소문자로 바꾸고 끝의 점을 뗀다. null 은 빈 글이다. */
    public static String key(String site) {
        return site == null ? "" : normalize(site);
    }


    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    /**
     * 사용자에게 보이는 사이트 글이다. 이름이 있으면 {@code 이름 (주소)} 이고, 이름이 없거나 주소와 같거나 주소를 흉내 내면 주소만이다. 이름은 64코드
     * 포인트까지만 두고, 주소는 자르지 않는다.
     */
    public static String withAddress(String name, String address) {
        String place = address == null ? "" : address;
        String cleaned = shownName(name, place);
        if (cleaned == null) {
            return place;
        }
        if (place.isEmpty() || cleaned.equalsIgnoreCase(place)) {
            return place.isEmpty() ? cleaned : place;
        }
        return cleaned + " (" + place + ")";
    }


    /**
     * 사이트가 밝힌 이름을 저장하거나 사용자 문장에 쓸 수 있게 다듬는다. 다른 주소나 이름표를 흉내 내거나 보이지 않는 글자가 하나라도 남으면 다른 이름처럼 보일 수
     * 있어 통째로 버리고 null 이다. 저장할 때와 보일 때가 같은 규칙을 쓴다.
     */
    public static String shownName(String raw, String address) {
        if (raw == null || raw.codePointCount(0, raw.length()) > MAX_CANDIDATE_NAME) {
            return null;
        }
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        String name = SHOWN_CONTROLS.matcher(SHOWN_SPACE.matcher(normalized).replaceAll(" ")).replaceAll("").strip();
        if (name.isEmpty() || !name.codePoints().allMatch(LoginSites::visible)) {
            return null;
        }
        if (name.contains("://") || name.chars().anyMatch(character -> MARKUP_DELIMITERS.indexOf(character) >= 0)
            || includesDifferentHost(name, address) || impersonatesLabel(name, address)) {
            return null;
        }
        int end = name.offsetByCodePoints(0, Math.min(name.codePointCount(0, name.length()), MAX_SHOWN_NAME));
        return name.substring(0, end);
    }


    private static boolean visible(int codePoint) {
        if (codePoint == 0x115f || codePoint == 0x1160 || codePoint == 0x2800
            || Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
            return codePoint == ' ';
        }
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK, Character.FORMAT,
                Character.CONTROL, Character.UNASSIGNED, Character.SURROGATE, Character.PRIVATE_USE -> false;
            default -> true;
        };
    }


    /** 이름표의 이름을 그 이름의 등록 도메인이나 서비스 도메인이 아닌 곳이 쓰면 버린다. */
    private static boolean impersonatesLabel(String name, String address) {
        String site = address == null ? "" : address;
        return siteOfName(name).filter(owner -> !serviceDomains(owner).contains(site)).isPresent();
    }


    private static boolean includesDifferentHost(String name, String address) {
        String site = address == null ? "" : address;
        var matches = HOST_LIKE.matcher(DOTS.matcher(name).replaceAll("."));
        while (matches.find()) {
            if (isDifferentHost(matches.group(), site)) {
                return true;
            }
        }
        return false;
    }


    private static boolean isDifferentHost(String name, String site) {
        try {
            String host = IDN.toASCII(name);
            return !site(host).orElse(host).equalsIgnoreCase(site);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }
}
