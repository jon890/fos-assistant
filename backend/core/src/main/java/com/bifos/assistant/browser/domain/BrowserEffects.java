package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면 글과 별개로 서버가 확인한 이동과 요소의 효과만 받는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserEffects {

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
