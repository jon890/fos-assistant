package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/** 화면 글과 별개로 서버가 확인한 이동과 요소의 효과만 받는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserEffects {
    private static final List<String> ORDER_SHEET_HOSTS = orderSheetHosts();
    // 주문 목록처럼 읽는 주소와 구별해 주문서와 결제 실행 경로, 결제 호스트만 막는다.
    private static final Pattern SENSITIVE = Pattern.compile(
        "주문하기|주문서|주문확인|주문제출|결제하기|결제수단|결제확인|구매하기|"
            + "checkout|payment|(?:^|[^a-z0-9가-힣])(?:결제|"
            + "order[-_./]?(?:(?:draw[-_]?)?sheet|form|now|submit|confirm)|"
            + "(?:purchase|place|submit|confirm)[-_./]?order|pay(?:now|form|confirm)?|buy[-_]?now)(?:$|[^a-z0-9가-힣])");


    private static List<String> orderSheetHosts() {
        try (var stream = new ClassPathResource("browser/financial-domains.json").getInputStream()) {
            return JsonMapper.builder().build().readTree(stream).path("orderSheetHosts").valueStream().map(host -> host.stringValue()).toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    public static boolean readable(String address) {
        if (address == null) {
            return false;
        }
        try {
            URI url = URI.create(address);
            if (url.getHost() == null || url.getRawUserInfo() != null || !List.of("https", "http").contains(url.getScheme())
                || sensitiveHost(url) || sensitive(url.getRawPath()) || url.getRawFragment() != null && sensitive(url.getRawFragment())) {
                return false;
            }
            // 검색어와 돌아갈 주소는 실행할 동작이 아니다. 쿼리는 이름만 검사한다.
            if (url.getRawQuery() != null) {
                for (String field : url.getRawQuery().split("&")) {
                    if (sensitive(field.split("=", 2)[0])) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    /** 일반 양식에도 선택 칸과 수량이 있다. 같은 화면에 구매 동작이 있을 때만 상품 준비로 본다. */
    public static boolean shopping(String effect, List<Map<String, Object>> elements) {
        if (effect.startsWith("purchase-")) {
            return true;
        }
        return (effect.startsWith("option:") || effect.startsWith("quantity:")) && elements.stream().anyMatch(row -> row.get("effect") instanceof String action && action.startsWith("purchase-")
            || Boolean.TRUE.equals(row.get("human_only")) && "payment".equals(row.get("reason"))
                && ("button".equals(row.get("kind")) || "link".equals(row.get("kind")))
                && String.valueOf(row.get("label")).matches("구매하기|바로\\s*구매"));
    }


    /** 상품과 같은 출처 또는 허용한 결제 서비스의 주문서로 직접 이동한다. 인자나 제출 경로는 허용하지 않는다. */
    public static boolean orderSheet(String source, String address) {
        if (!readable(source) || address == null) {
            return false;
        }
        try {
            URI from = URI.create(source);
            URI to = URI.create(address);
            return "https".equals(from.getScheme()) && "https".equals(to.getScheme())
                && to.getRawQuery() == null && to.getRawFragment() == null
                && (from.getRawAuthority().equalsIgnoreCase(to.getRawAuthority()) && to.getRawPath().matches("(?i)/(order|order[-_]?sheet|checkout)/?")
                    || ORDER_SHEET_HOSTS.contains(to.getRawAuthority()) && to.getRawPath().matches("/ordersheet/(?:seller/)?[A-Za-z0-9_-]+")
                        && !to.getRawPath().matches("(?i)/ordersheet/(?:seller/)?(submit|confirm|payment|pay|charge|buy)"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    // 결제 서비스도 주문 내역을 제공한다. 내역 경로에서만 맨 앞의 pay 레이블을 제외한다.
    private static boolean sensitiveHost(URI url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        boolean history = "https".equals(url.getScheme()) && host.startsWith("pay.") && "/pc/history".equals(url.getRawPath());
        return sensitive(history ? host.substring(4) : host);
    }


    private static boolean sensitive(String value) {
        String decoded = URLDecoder.decode(value, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return decoded.contains("%") || SENSITIVE.matcher(decoded).find();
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
        if ("approved".equals(step.effect()) || "write".equals(step.effect())) {
            return !step.free() && !step.wide() && List.of(BrowserScreenLink.TYPE, BrowserScreenLink.SELECT, BrowserScreenLink.CLICK).contains(step.action());
        }
        String kind = step.effect().split(":", 2)[0];
        return switch (step.action()) {
            case BrowserScreenLink.GOTO -> "link".equals(kind) && readable(step.href()) || "checkout".equals(kind)
                || "purchase-link".equals(kind) && orderSheet(source, step.href());
            case BrowserScreenLink.CLICK -> "purchase-script".equals(kind) && source.startsWith("https://") && "button".equals(step.target().kind())
                || List.of("details", "search", "purchase-details", "purchase-dialog").contains(kind)
                || step.free() && ("expand".equals(kind) || step.wide() && "wide".equals(kind));
            case BrowserScreenLink.TYPE -> "query".equals(kind) || "quantity".equals(kind);
            case BrowserScreenLink.SELECT -> "option".equals(kind);
            default -> false;
        };
    }
}
