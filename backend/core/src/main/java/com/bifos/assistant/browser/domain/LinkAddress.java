package com.bifos.assistant.browser.domain;

import java.net.IDN;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비서에게 줄 공개 웹 주소를 만든다(docs/features/browser/agent-browser/design.md 의 「링크 주소」).
 *
 * <p>뜻을 아는 값만 남긴다. 질의에서는 상품, 글, 분류 번호와 검색어, 쪽 번호만 남기고, 모르는 값을 지워 다른 화면이 될 수 있으면 주소를 주지 않는다. 경로는 {@link LinkPath} 가 본다. 여기 있는 이름은
 * 비밀값과 개인 정보를 막는 안전 경계의 형식 목록이고 사이트를 구분하지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LinkAddress {

    /** 비서에게 줄 주소의 글자 수 상한이다. 넘으면 자르지 않고 주지 않는다. */
    public static final int MAX_ADDRESS = 500;
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)https?://[^/?#\\s]+");
    private static final int MAX_SEARCH = 80;

    private static final String NUMBER_SUFFIX = "(?:id|no|num|number|code|cd|seq)?";
    /** 상품이나 글 하나를 가리키는 질의 이름이다. 구분 기호를 떼고 소문자로 본다. {@code id}, {@code no}, {@code pid} 처럼 뜻이 넓은 이름은 회원이나 주문 번호일 수 있어 넣지 않고, 우편번호({@code postcode})는 뺀다. */
    private static final Pattern ITEM_NAME = Pattern.compile(
        "(?!postc(?:ode|d)$)(?:goods|product|prod|prd|prdt|pd|item|vendoritem|sku|article|news|post|isbn)" + NUMBER_SUFFIX + "|pcode|idxno");
    /** 번호가 날짜로 시작하는 일이 많은 기사의 질의 이름이다. */
    private static final Pattern NEWS_NAME = Pattern.compile("(?:article|news)" + NUMBER_SUFFIX + "|idxno");
    /** 화면을 좁히거나 차례를 정하지만 상품이나 글 하나를 가리키지는 않는 질의 이름이다. */
    private static final Pattern GROUP_NAME = Pattern.compile("(?:option|brand|category|cate|cat|dispcat|board|bbs)" + NUMBER_SUFFIX + "|sort");
    private static final String WORDS = "(?:[+-]?[a-z]++(?:[_.,:+ -][a-z]++)*+|\\d{1,2})";
    /** 정렬이나 조건이 아니라 목록이나 상세 화면을 가리키는 값이다. */
    private static final String SCREEN_VALUE = "list|detail|view";
    /** 이름이 주문과 같은 낱말인 정렬 값이다. {@code order=주문번호} 도 있어 값이 정렬에 쓰는 낱말이나 짧은 번호일 때만 정렬로 보고, 주문 화면의 이름({@code order=list})은 뺀다. 정렬만 뜻하는 이름의 {@code view}({@code orderBy=view})는 조회순이다. */
    private static final Pattern ORDERING = Pattern.compile("(?i)(?:(?:order[_-]?by|sort[_-]?order|ordering)=view"
        + "|(?:sort[_-]?)?order(?:[_-]?(?:by|type|dir|direction)|ing)?=(?!(?:" + SCREEN_VALUE + ")$)" + WORDS + ")");
    /** 상품의 배송 조건을 적은 낱말이다. 켜고 끄는 꼬리까지 본다. {@code todayDeliveryNo} 는 배송 번호다. */
    private static final String DELIVERY_TERM = "(?:free|fast|today|tomorrow|dawn|rocket|overseas|same[_-]?day)[_-]?delivery(?:[_-]?(?:yn|only|flag))?";
    /** 배송으로 목록을 좁히는 값({@code deliveryType=dawn}, {@code freeDelivery=Y})이다. 배송 번호와 배송 조회 화면의 이름은 여기 들지 않는다. 고르지 않아 빈 배송 조건은 화면을 가리키지 않는다. */
    private static final Pattern DELIVERY_FILTER = Pattern.compile("(?i)(?:" + DELIVERY_TERM + "=|(?:delivery(?:[_-]?(?:type|fee|method|option|day))?|" + DELIVERY_TERM + ")="
        + "(?!(?:" + SCREEN_VALUE + "|status|complete)$)" + WORDS + ")");
    /** 질의의 값 하나가 배송 조건인 것({@code filter=free_delivery})이다. */
    private static final Pattern DELIVERY_VALUE = Pattern.compile("(?i)(?<![^=,|])" + DELIVERY_TERM + "(?![^=,|])");
    /** 이름만으로 차례를 뜻하는 정렬이다. 값이 {@code order_count}(주문 많은 순)여도 화면의 종류가 아니다. 주문일순은 주문 내역의 차례라 뺀다. */
    private static final Pattern SORTING = Pattern.compile("(?i)sort(?:[_-]?(?:by|type|key|field|option|method))?=(?![+-]?order[_-]?(?:date|history))" + WORDS);
    /** 들어온 길을 적은 값이다. {@code channel=user} 의 사용자는 계정 화면이 아니다. */
    private static final Pattern AUDIENCE = Pattern.compile("(?i)(?:channel|audience|source|medium|ref|referrer)=(?:user|member|customer)s?");
    private static final Pattern SEARCH_NAME = Pattern.compile("q|query|kwd|keyword|search|searchword|searchkeyword|searchquery");
    private static final Pattern PAGE_NAME = Pattern.compile("p|pg|page|pageno|pagenum|pagenumber|pageindex");
    /** 지워도 같은 화면을 여는 질의 이름이다. 광고 추적과 세션 번호다. */
    private static final Pattern IGNORED_NAME = Pattern.compile(
        "utm.+|[a-z]*clid|gbraid|wbraid|srsltid|igshid|spm|scm|icid|trackid|nt(?:source|medium|detail|keyword)|jsessionid|phpsessid|aspsessionid.*");
    /** 값이 권한인 질의 이름이다. 하나라도 있으면 그 값 없이는 열리지 않거나 남에게 보이면 안 되는 주소다. */
    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
        ".*(?:token|(?<!de)sign|passw|otp|ticket|invit|auth(?!or)|secret|credential|hmac|apikey|accesskey|assertion|expires|nonce).*|sig|code|key|state|xamz.*");

    /** 상품과 분류 번호로 받을 값이다. */
    private static final Pattern NUMBER_VALUE = Pattern.compile("[A-Za-z]{0,6}\\d{1,20}|[A-Za-z0-9_-]{1,15}");
    private static final Pattern PAGE_VALUE = Pattern.compile("\\d{1,5}");
    /** 경로 조각 뒤에 붙은 값(;jsessionid=)이다. */
    private static final Pattern PATH_VALUE = Pattern.compile(";([^/;]*)");
    /** 마크다운 링크를 끊거나 글로 읽힐 수 있는 글자다. */
    private static final Pattern UNSAFE = Pattern.compile("[()<>\"'`|\\\\^{}\\[\\]]");


    /**
     * @param address 앞에서 공개 웹 주소로 판정한 주소. 내부 주소인지는 여기서 다시 보지 않는다
     * @param personalPage 이 주소가 있던 화면이 주문 내역이나 계정 화면인가. 참이면 상품 번호로 볼 근거가 없는 긴 번호도 막는다
     * @return 비서에게 줄 주소. 줄 수 없으면 빈 값이다
     */
    public static Optional<String> shareable(String address, boolean personalPage) {
        String url = address.strip();
        if (!WEB_ADDRESS.matcher(url).lookingAt()) {
            return Optional.empty();
        }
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
        String fullPath = slash < 0 ? "/" : base.substring(slash);
        String rawPath = PATH_VALUE.matcher(fullPath).replaceAll("");
        if (origin.contains("@") || privateHost(address)) {
            return Optional.empty();
        }
        try {
            LinkPath path = LinkPath.of(List.of(decode(rawPath.replace("+", "%2B")).split("/")), personalPage);
            Query kept = Query.of(query, personalPage);
            // 경로 조각 뒤와 # 뒤의 값은 주소에서 떼므로, 화면을 정하는 값이면 다른 화면이 된다. 정렬은 질의에서 지운 값처럼 본다
            Query cut = Query.of(cutValues(fullPath, fragment), personalPage);
            boolean dropped = kept.dropped() || cut.dropped() || !cut.pairs().isEmpty();
            boolean choosesPage = cut.pairs().stream().anyMatch(pair -> !SORTING.matcher(decode(pair)).matches());
            if (path.withheld() || kept.withheld() || cut.withheld() || choosesPage || (dropped && !kept.identifies() && !path.identifies())) {
                return Optional.empty();
            }
            String cleaned = escape(origin + rawPath + (kept.pairs().isEmpty() ? "" : "?" + String.join("&", kept.pairs())));
            return cleaned.length() > MAX_ADDRESS ? Optional.empty() : Optional.of(cleaned);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /** 주문 내역이나 계정처럼 개인 값이 놓이는 화면의 주소인가. 뜻을 확인할 수 없는 주소도 개인 화면으로 본다. */
    public static boolean personalPage(String address) {
        int start = address.indexOf("://");
        int slash = start < 0 ? -1 : address.indexOf('/', start + "://".length());
        if (privateHost(address)) {
            return true;
        }
        if (slash < 0) {
            return false;
        }
        try {
            return Stream.of(address.substring(slash).split("[/?#;&]")).filter(part -> !search(part))
                .map(LinkAddress::decode).map(LinkAddress::screenWords)
                .flatMap(part -> Stream.of(part.split("[/?#;&=]"))).anyMatch(LinkPath::privateSegment);
        } catch (IllegalArgumentException ex) {
            return true;
        }
    }


    /** 목록의 차례와 거르기를 적은 부분을 빼고, 화면의 종류를 말할 수 있는 글만 남긴다. */
    private static String screenWords(String part) {
        if (SORTING.matcher(part).matches() || AUDIENCE.matcher(part).matches()) {
            return "";
        }
        int equal = part.indexOf('=');
        if (equal < 0) {
            return part;
        }
        boolean condition = ORDERING.matcher(part).matches() || DELIVERY_FILTER.matcher(part).matches();
        return (condition ? "" : part.substring(0, equal)) + "=" + DELIVERY_VALUE.matcher(part.substring(equal + 1)).replaceAll("");
    }


    /** 검색어는 화면의 종류가 아니라 찾는 글이다. */
    private static boolean search(String pair) {
        int equal = pair.indexOf('=');
        return equal > 0 && SEARCH_NAME.matcher(pair.substring(0, equal).toLowerCase(Locale.ROOT)).matches();
    }


    private static boolean privateHost(String address) {
        List<String> labels = List.of(WebHosts.host(address).split("\\."));
        return labels.stream().anyMatch(label -> !label.startsWith("xn--") && LinkPath.random(label))
            || WebHosts.subdomains(address).stream().map(IDN::toUnicode).anyMatch(label -> LinkPath.privateSegment(label) || LinkPath.closedScreen(label));
    }


    private static String cutValues(String path, String fragment) {
        String values = PATH_VALUE.matcher(path).results().map(match -> match.group(1)).collect(Collectors.joining("&"));
        return fragment.contains("=") && !fragment.startsWith(":~:") ? values + "&" + fragment : values;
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
     * @param dropped 뜻을 모르는 값을 지웠는가
     * @param identifies 남긴 값이 상품이나 글 하나를 가리키는가
     * @param withheld 값이 권한인 이름이 있거나, 화면을 정하는 값을 줄 수 없는가
     */
    private record Query(List<String> pairs, boolean dropped, boolean identifies, boolean withheld) {


        private static final Query WITHHELD = new Query(List.of(), true, false, true);

        static Query of(String query, boolean personalPage) {
            List<String> pairs = new ArrayList<>();
            boolean dropped = false;
            boolean identifies = false;
            for (String pair : query.split("[&;]")) {
                int equal = pair.indexOf('=');
                String name = name(equal < 0 ? pair : pair.substring(0, equal));
                if (pair.isEmpty() || IGNORED_NAME.matcher(name).matches()) {
                    continue;
                }
                boolean item = ITEM_NAME.matcher(name).matches();
                if (item || GROUP_NAME.matcher(name).matches() || SEARCH_NAME.matcher(name).matches() || PAGE_NAME.matcher(name).matches()) {
                    String value = equal < 0 ? "" : decode(pair.substring(equal + 1));
                    if (value.isEmpty()) {
                        continue;
                    }
                    if (!safe(name, value) || LinkPath.personalData(value, item) || LinkPath.orderLike(value, true, NEWS_NAME.matcher(name).matches(), personalPage)) {
                        return WITHHELD;
                    }
                    pairs.add(pair);
                    identifies |= item;
                } else if (CREDENTIAL_NAME.matcher(name).matches()) {
                    return WITHHELD;
                } else {
                    dropped = true;
                }
            }
            return new Query(pairs, dropped, identifies, false);
        }


        private static String name(String raw) {
            return decode(raw).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        }


        private static boolean safe(String name, String value) {
            if (PAGE_NAME.matcher(name).matches()) {
                return PAGE_VALUE.matcher(value).matches();
            }
            if (SEARCH_NAME.matcher(name).matches()) {
                return !value.isBlank() && value.length() <= MAX_SEARCH && !LinkPath.random(value);
            }
            return NUMBER_VALUE.matcher(value).matches();
        }
    }
}
