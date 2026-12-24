package com.bifos.assistant.browser.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비서에게 줄 공개 웹 주소를 만든다(docs/features/browser/agent-browser/design.md 의 「링크 주소」).
 *
 * <p>질의 값은 기본으로 지우고 이름과 꼴로 안전하다고 볼 수 있는 값(상품과 분류 번호, 검색어, 쪽 번호)만 남긴다. 주소 자체가 권한이거나 개인 값이 들어 있을 수 있으면, 또는 값을 지워 다른 화면이 될 수 있으면
 * 주소를 주지 않는다. 여기 있는 이름은 비밀값과 개인 정보를 막는 안전 경계의 형식 목록이고 사이트를 구분하지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LinkAddress {

    /** 비서에게 줄 주소의 글자 수 상한이다. 넘으면 자르지 않고 주지 않는다. */
    public static final int MAX_ADDRESS = 500;
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)https?://[^/?#\\s]+");
    private static final int MAX_SEARCH = 80;
    private static final int SHORT_CODE = 15;

    /** 상품, 옵션, 분류, 글의 번호를 담는 질의 이름이다. 구분 기호를 떼고 소문자로 본다. {@code id}, {@code no}, {@code seq} 처럼 뜻이 넓은 이름은 회원이나 주문 번호일 수 있어 넣지 않는다. */
    private static final Pattern ITEM_NAME = Pattern.compile(
        "(?:goods|product|prod|prd|prdt|item|vendoritem|sku|option|brand|category|cate|cat|dispcat|article|news|isbn)(?:id|no|num|number|code|cd|seq)|sku|isbn|pcode");
    private static final Pattern SEARCH_NAME = Pattern.compile("q|query|kwd|keyword|search|searchword|searchkeyword|searchquery");
    private static final Pattern PAGE_NAME = Pattern.compile("p|pg|page|pageno|pagenum|pagenumber|pageindex");
    /** 지워도 같은 화면을 여는 질의 이름이다. 광고 추적과 세션 번호다. */
    private static final Pattern IGNORED_NAME = Pattern.compile("utm.+|[a-z]*clid|gbraid|wbraid|jsessionid|phpsessid|aspsessionid.*");
    /** 값이 권한인 질의 이름이다. 하나라도 있으면 그 값 없이는 열리지 않거나 남에게 보이면 안 되는 주소다. */
    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
        ".*(?:token|(?<!de)sign|passw|otp|ticket|invit|auth(?!or)|secret|credential|hmac|apikey|accesskey|assertion|expires|nonce).*|sig|code|key|state|xamz.*");

    /** 번호가 붙으면 상품으로 볼 경로 이름이다. */
    private static final Pattern ITEM_PATH = Pattern.compile("dp|goods|products?|items?|prd|catalog");
    /** 권한이나 개인 값이 따라오는 경로 낱말의 머리다. */
    private static final Pattern PRIVATE_WORD = Pattern.compile(
        "(?:order|myorder|mypage|myaccount|account|member|user|invoice|receipt|payment|checkout|billing|reserv|booking|deliver|shipment|tracking"
            + "|passw|findpw|reset|invit|verif|confirm|activat|unsubscrib|magic|oauth|authoriz|authent|callback|share|signed|session|token).*|auth|sso|otp");
    private static final Pattern PRIVATE_KOREAN = Pattern.compile("주문|결제|예약|배송조회|비밀번호|초대|인증|마이페이지");
    /** 질의로 화면을 정하는 서버 파일 이름이다. */
    private static final Pattern SCRIPT_FILE = Pattern.compile("(?i).*\\.(?:do|jsp|php|aspx?|nhn|action|html?)");

    private static final Pattern UUID = Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    /** 글자 뒤에 숫자만 이어지는 상품 번호다. */
    private static final Pattern NUMBERED = Pattern.compile("[A-Za-z]{0,6}\\d{1,20}");
    private static final Pattern MIXED = Pattern.compile("(?=.*[A-Za-z])(?=.*\\d)[A-Za-z0-9]{16,}");
    private static final Pattern LONG_RUN = Pattern.compile("\\d{21,}|[A-Za-z]{32,}");
    /** 숫자와 글자, 소문자와 대문자가 바뀌는 자리다. 낱말 첫 글자의 대문자는 세지 않는다. */
    private static final Pattern SWITCH = Pattern.compile("(?<=\\d)(?=[A-Za-z])|(?<=[A-Za-z])(?=\\d)|(?<=[a-z])(?=[A-Z])");
    private static final int RANDOM_SWITCHES = 4;
    private static final int MIN_RANDOM = 8;
    /** 마크다운 링크를 끊거나 글로 읽힐 수 있는 글자다. */
    private static final Pattern UNSAFE = Pattern.compile("[()<>\"'`|\\\\^{}\\[\\]]");


    /**
     * @param address 앞에서 공개 웹 주소로 판정한 주소. 내부 주소인지는 여기서 다시 보지 않는다
     * @param personalPage 이 주소가 있던 화면이 주문 내역이나 계정 화면인가. 참이면 상품 번호로 볼 근거가 없는 긴 번호도 막는다
     * @return 비서에게 줄 주소. 줄 수 없으면 빈 값이다
     */
    public static Optional<String> shareable(String address, boolean personalPage) {
        if (!WEB_ADDRESS.matcher(address.strip()).lookingAt()) {
            return Optional.empty();
        }
        String url = address.strip();
        int hash = url.indexOf('#');
        String fragment = hash < 0 ? "" : url.substring(hash + 1);
        String whole = hash < 0 ? url : url.substring(0, hash);
        // 조각으로 화면을 정하는 사이트는 조각을 떼면 다른 화면이 된다
        if (fragment.startsWith("/") || fragment.startsWith("!")) {
            return Optional.empty();
        }
        int mark = whole.indexOf('?');
        String query = mark < 0 ? "" : whole.substring(mark + 1);
        String base = mark < 0 ? whole : whole.substring(0, mark);
        int slash = base.indexOf('/', base.indexOf("://") + "://".length());
        String origin = slash < 0 ? base : base.substring(0, slash);
        // 경로 뒤에 붙은 세션 번호(;jsessionid=)를 뗀다
        String rawPath = slash < 0 ? "/" : base.substring(slash).replaceAll(";[^/]*", "");
        if (origin.contains("@") || privateHost(address)) {
            return Optional.empty();
        }
        try {
            List<String> path = List.of(decode(rawPath.replace("+", "%2B")).split("/"));
            Query kept = Query.of(query);
            String readable = String.join("/", path) + " " + String.join(" ", kept.values());
            if (kept.credential() || privatePath(path, personalPage) || PersonalDataPatterns.found(readable)
                || (kept.dropped() && !kept.identifies() && !identifies(path))) {
                return Optional.empty();
            }
            String cleaned = escape(origin + rawPath + (kept.pairs().isEmpty() ? "" : "?" + String.join("&", kept.pairs())));
            return cleaned.length() > MAX_ADDRESS ? Optional.empty() : Optional.of(cleaned);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /** 주문 내역이나 계정처럼 개인 값이 놓이는 화면의 주소인가. */
    public static boolean personalPage(String address) {
        int start = address.indexOf("://");
        int slash = start < 0 ? -1 : address.indexOf('/', start + "://".length());
        if (privateHost(address)) {
            return true;
        }
        return slash >= 0 && List.of(address.substring(slash).split("[/?#;&=]")).stream().anyMatch(LinkAddress::privateSegment);
    }


    private static boolean privateHost(String address) {
        List<String> labels = List.of(WebHosts.host(address).split("\\."));
        return labels.stream().anyMatch(LinkAddress::random) || (labels.size() > 2 && privateSegment(labels.getFirst()));
    }


    private static boolean privatePath(List<String> path, boolean personalPage) {
        String before = "";
        boolean item = false;
        for (String segment : path) {
            boolean code = ITEM_PATH.matcher(before).matches() && segment.length() <= SHORT_CODE;
            if (privateSegment(segment) || (!code && random(segment)) || (personalPage && !item && segment.matches(".*\\d{6,}.*"))) {
                return true;
            }
            before = segment.toLowerCase(Locale.ROOT);
            item |= ITEM_PATH.matcher(before).matches();
        }
        return false;
    }


    private static boolean privateSegment(String segment) {
        if ("my".equalsIgnoreCase(segment) || PRIVATE_KOREAN.matcher(segment).find()) {
            return true;
        }
        for (String word : segment.split("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])")) {
            if (PRIVATE_WORD.matcher(word.toLowerCase(Locale.ROOT)).matches()) {
                return true;
            }
        }
        // 대소문자를 섞지 않고 뜻으로 나눌 수 없는 이름(MyPage)도 붙여서 한 번 더 본다
        return PRIVATE_WORD.matcher(segment.toLowerCase(Locale.ROOT)).matches();
    }


    /** 사람이 지은 이름이 아니라 만들어 낸 값처럼 보이는가. 공유 문서와 재설정 주소의 토큰이 이 꼴이다. */
    private static boolean random(String segment) {
        if (UUID.matcher(segment).find()) {
            return true;
        }
        for (String chunk : segment.split("[^A-Za-z0-9]+")) {
            if (LONG_RUN.matcher(chunk).matches() || (MIXED.matcher(chunk).matches() && !NUMBERED.matcher(chunk).matches())) {
                return true;
            }
        }
        return segment.length() >= MIN_RANDOM && SWITCH.matcher(segment).results().count() >= RANDOM_SWITCHES;
    }


    /** 질의 없이도 경로가 한 화면을 가리키는가. 마지막 이름에 번호가 있을 때만 그렇게 본다. */
    private static boolean identifies(List<String> path) {
        String last = path.isEmpty() ? "" : path.getLast();
        return last.matches(".*\\d{3,}.*") && !SCRIPT_FILE.matcher(last).matches();
    }


    /** 전각 숫자처럼 꼴만 바꾼 값도 같은 규칙에 걸리게 정리한다. 두 번 감싼 값과 깨진 글자는 뜻을 확인할 수 없어 받지 않는다. */
    private static String decode(String raw) {
        String text = Normalizer.normalize(URLDecoder.decode(raw, StandardCharsets.UTF_8), Normalizer.Form.NFKC);
        if (text.contains("%") || text.contains("://") || text.contains("\uFFFD") || text.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("address value is not readable");
        }
        return text;
    }


    private static String escape(String address) {
        return UNSAFE.matcher(address).replaceAll(match -> String.format("%%%02X", (int)match.group().charAt(0)));
    }


    /**
     * 남긴 질의다.
     *
     * @param pairs 주소에 그대로 붙일 원문
     * @param values 남긴 값을 푼 글. 개인 값인지 볼 때 쓴다
     * @param dropped 뜻을 모르는 값을 지웠는가
     * @param identifies 남긴 값이 상품이나 검색 결과 하나를 가리키는가
     * @param credential 값이 권한인 이름이 있는가
     */
    private record Query(List<String> pairs, List<String> values, boolean dropped, boolean identifies, boolean credential) {

        static Query of(String query) {
            List<String> pairs = new ArrayList<>();
            List<String> values = new ArrayList<>();
            boolean dropped = false;
            boolean identifies = false;
            for (String pair : query.split("[&;]")) {
                int equal = pair.indexOf('=');
                String name = name(equal < 0 ? pair : pair.substring(0, equal));
                String raw = equal < 0 ? "" : pair.substring(equal + 1);
                if (pair.isEmpty() || IGNORED_NAME.matcher(name).matches()) {
                    continue;
                }
                boolean page = PAGE_NAME.matcher(name).matches();
                if (page || ITEM_NAME.matcher(name).matches() || SEARCH_NAME.matcher(name).matches()) {
                    Optional<String> value = value(name, raw);
                    if (value.isPresent()) {
                        pairs.add(pair);
                        values.add(value.get());
                        identifies |= !page;
                        continue;
                    }
                } else if (CREDENTIAL_NAME.matcher(name).matches()) {
                    return new Query(List.of(), List.of(), true, false, true);
                }
                dropped = true;
            }
            return new Query(pairs, values, dropped, identifies, false);
        }


        private static String name(String raw) {
            return decode(raw).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        }


        private static Optional<String> value(String name, String raw) {
            try {
                String text = decode(raw);
                boolean safe = PAGE_NAME.matcher(name).matches() ? text.matches("\\d{1,5}")
                    : SEARCH_NAME.matcher(name).matches() ? !text.isBlank() && text.length() <= MAX_SEARCH && !random(text)
                        : NUMBERED.matcher(text).matches() || (text.matches("[A-Za-z0-9_-]+") && text.length() <= SHORT_CODE);
                return safe ? Optional.of(text) : Optional.empty();
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        }
    }
}
