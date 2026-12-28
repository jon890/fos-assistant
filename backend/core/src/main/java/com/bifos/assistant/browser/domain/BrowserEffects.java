package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면 글과 별개로 서버가 확인한 이동과 요소의 효과만 받는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserEffects {
    // 상품 원문 도구가 주문서나 결제 실행 주소를 임시 탭에서 열지 않게 한다. 비서에게 줄 주소를 고르는 LinkPath 도 이 목록을 쓴다.
    private static final Pattern PRODUCT_UNSAFE_ADDRESS = Pattern.compile(
        "주문하기|주문서|주문확인|주문제출|결제하기|결제수단|결제확인|구매하기|"
            + "checkout|payment|(?:^|[^a-z0-9가-힣])(?:결제|"
            + "order[-_./]?(?:(?:draw[-_]?)?sheet|form|now|submit|confirm)|"
            + "(?:purchase|place|submit|confirm)[-_./]?order|pay(?:now|form|confirm)?|buy[-_]?now)(?:$|[^a-z0-9가-힣])");


    public static boolean readable(String address) {
        return readableUrl(address) != null;
    }


    private static URI readableUrl(String address) {
        if (address == null) {
            return null;
        }
        try {
            URI url = URI.create(address.strip());
            String scheme = url.getScheme();
            return url.getHost() != null && url.getRawUserInfo() == null
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) ? url : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    /** 상품 원문 요청은 상품 탐색 범위에서만 문서를 연다. */
    public static boolean productReadable(String address) {
        URI url = readableUrl(address);
        if (url == null) {
            return false;
        }
        try {
            if (restrictedProductHost(url) || restrictedProductPart(url.getRawPath()) || url.getRawFragment() != null && restrictedProductPart(url.getRawFragment())) {
                return false;
            }
            // 검색어와 돌아갈 주소는 실행할 동작이 아니다. 쿼리는 이름만 검사한다.
            if (url.getRawQuery() != null) {
                for (String field : url.getRawQuery().split("&")) {
                    if (restrictedProductPart(field.split("=", 2)[0])) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    // 결제 서비스도 주문 내역을 제공한다. 내역 경로에서만 맨 앞의 pay 레이블을 제외한다.
    private static boolean restrictedProductHost(URI url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        boolean history = "https".equals(url.getScheme()) && host.startsWith("pay.") && "/pc/history".equals(url.getRawPath());
        return restrictedProductPart(history ? host.substring(4) : host);
    }


    /** 주소의 한 부분에 주문서나 결제 실행 화면의 낱말이 있는가. */
    static boolean restrictedProductPart(String value) {
        String decoded = URLDecoder.decode(value, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return decoded.contains("%") || PRODUCT_UNSAFE_ADDRESS.matcher(decoded).find();
    }


    /**
     * 일반 조작이 결제 화면의 옵션과 수량을 구매 허락 없이 바꾸지 않는다. 상품 화면의 옵션과 수량은 돈이 나가지 않아 받는다(사용자 결정 2026-12-15).
     * {@code purchase-} 효과는 지금 읽기 식이 만들지 않고, 그 효과를 보내던 앞 버전과 함께 돌 때만 걸린다.
     */
    public static boolean shopping(String effect, boolean paymentScreen, List<Map<String, Object>> elements) {
        return effect.startsWith("purchase-") || (effect.startsWith("option:") || effect.startsWith("quantity:"))
            && (paymentScreen || elements.stream().anyMatch(row -> String.valueOf(row.get("effect")).startsWith("purchase-")));
    }


    /** 허용한 주문서 경로의 경계와 일치해야 한다. 제출과 임의 인자가 붙은 이동은 받지 않는다. */
    public static boolean checkout(String address, List<String> pages) {
        try {
            URI url = URI.create(address);
            return "https".equals(url.getScheme()) && url.getHost() != null && url.getRawUserInfo() == null
                && url.getRawQuery() == null && url.getRawFragment() == null && !address.contains("%") && url.normalize().equals(url)
                && !address.toLowerCase(Locale.ROOT).matches(".*(submit|payment|confirm|charge|paynow|/pay(?:/|$)|buy).*")
                && pages.stream().anyMatch(page -> address.equals(page) || address.startsWith(page.endsWith("/") ? page : page + "/"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    public static boolean allows(String source, ActStep step) {
        if (!readable(source) || step.target().human() || step.allowHuman() || step.effect() == null) {
            return false;
        }
        if (BrowserScreenLink.UPLOAD.equals(step.action())) {
            return "write".equals(step.effect()) && !step.free();
        }
        if ("approved".equals(step.effect()) || "write".equals(step.effect())) {
            return !step.free() && List.of(BrowserScreenLink.TYPE, BrowserScreenLink.SELECT, BrowserScreenLink.CLICK).contains(step.action());
        }
        Kind kind = Kind.of(step.effect());
        return switch (step.action()) {
            case BrowserScreenLink.GOTO -> kind == Kind.LINK && readable(step.href()) || kind == Kind.CHECKOUT;
            case BrowserScreenLink.CLICK -> kind == Kind.DETAILS || kind == Kind.SEARCH
                || step.free() && kind == Kind.EXPAND;
            case BrowserScreenLink.TYPE -> kind == Kind.QUERY || kind == Kind.QUANTITY;
            case BrowserScreenLink.SELECT -> kind == Kind.OPTION;
            default -> false;
        };
    }


    /** 화면 읽기 식이 효과의 앞 낱말로 보내는 종류다. 모르는 낱말은 어느 동작도 허락하지 않는다. */
    private enum Kind {
        LINK,
        CHECKOUT,
        DETAILS,
        SEARCH,
        EXPAND,
        QUERY,
        QUANTITY,
        OPTION,
        UNKNOWN;


        private static Kind of(String effect) {
            return switch (effect.split(":", 2)[0]) {
                case "link" -> LINK;
                case "checkout" -> CHECKOUT;
                case "details" -> DETAILS;
                case "search" -> SEARCH;
                case "expand" -> EXPAND;
                case "query" -> QUERY;
                case "quantity" -> QUANTITY;
                case "option" -> OPTION;
                default -> UNKNOWN;
            };
        }
    }
}
