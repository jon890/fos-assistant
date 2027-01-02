package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageFileField;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.dto.UnreadFrames;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 읽기 식의 답을 해석한다. 식은 컨테이너 안의 브라우저 서비스가 돌리고 원본은 이미지의 {@code browser/service/page/page-read.ts} 다. 답은 페이지가 만든
 * 값이라 정한 칸만, 정한 길이까지 옮긴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PageReadScript {

    /** 모델에 줄 보이는 글의 글자 수 상한이다. */
    static final int MAX_TEXT = 20_000;
    private static final int MAX_FIELD_VALUE = 8_000;
    private static final int MAX_FIELD_VALUES = 16_000;
    /** 모델에 줄 요소 수의 상한이다. */
    static final int MAX_ELEMENTS = 150;
    /** 끼워진 화면에서 더하는 요소 수의 상한이다. {@link #MAX_ELEMENTS} 와 따로 센다. */
    static final int MAX_FRAME_ELEMENTS = 50;
    /**
     * 요소가 상한을 넘은 화면에서 더 넣을 사람만 할 단추와 링크 수의 상한이다. 구매·결제 단추가 긴 메뉴 뒤에 있어도 넘기기 카드를 띄울 수 있게 한다(「PR3
     * 사람 몫 자동 멈춤」).
     */
    static final int MAX_HUMAN_EXTRA = 30;
    /** {@link #MAX_HUMAN_EXTRA} 가운데 결제·구매 단추({@code payment}) 몫이다. 등록·신청 단추가 앞에 많아도 구매 단추가 남는다. */
    static final int MAX_PAYMENT_EXTRA = 10;
    /** 요소 번호의 끝이다. {@link #REF} 가 받는 가장 큰 번호이고, 읽기 식은 이 번호 뒤의 요소를 보지 않는다. */
    static final int MAX_REF = 9999;
    private static final int MAX_LABEL = 80;
    /** 고르기 칸 하나의 선택지 이름 수 상한이다. 연도 목록 하나가 들어간다(design DECISION13). */
    static final int MAX_OPTIONS = 100;
    /** 한 화면에서 돌려줄 선택지 이름 수 상한이다. */
    static final int MAX_ALL_OPTIONS = 400;
    private static final int MAX_TITLE = 300;
    /** 파일 칸이 받는 형식의 글자 수와 들어 있는 파일 이름 수의 상한이다. 이미지의 {@code page-list.ts} 와 같다. */
    private static final int MAX_ACCEPT = 200;
    private static final int MAX_CHOSEN = 10;
    /** 접속하지 못한 주소 대신 Chrome 이 띄우는 오류 화면의 문서 주소 머리다. 페이지 스크립트가 아니라 브라우저가 정한다. */
    private static final String CHROME_ERROR = "chrome-error://";
    private static final List<String> KINDS = List.of("link", "button", "input", "select", "textarea", "editor");
    /** 화면을 잠근 규칙의 코드 모양이다. */
    private static final Pattern SCREEN_RULE = Pattern.compile("^[a-z_]{1,40}(?::[a-z_]{1,40})?(?:,[a-z_]{1,40}){0,15}$");
    /** 화면에 보이는 인증번호의 모양이다. 다른 글이 이 칸으로 오면 버린다. */
    private static final Pattern SHOWN_CODE_FORM = Pattern.compile("(?=.*\\d)[0-9A-Za-z][0-9A-Za-z -]{3,13}");
    /** 식이 문서 차례대로 매긴 요소 번호다. 같은 등록 도메인의 끼워진 화면의 요소에는 화면 번호({@code f<화면>})가 앞에 붙는다. */
    private static final Pattern REF = Pattern.compile("^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$");
    private static final List<String> REASONS = List.of("secret", "payment", "blocked");
    /** 지금 눌리지 않는 까닭이다. 다른 요소가 덮음, 접힌 상자 안, 꺼짐 차례다. */
    private static final Set<String> BLOCKS = Set.of("covered", "folded", "disabled");

    /** 읽지 못한 끼워진 화면의 호스트 모양과, 한 까닭에서 받는 호스트의 수다. 이미지의 {@code frames.ts} 와 같다. */
    private static final Pattern FRAME_SITE = Pattern.compile("^[a-z0-9.-]{1,253}$");
    private static final int MAX_FRAME_SITES = 5;

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /**
     * {@code Runtime.evaluate} 의 답을 읽는다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static PageRead parse(JsonNode result, String site) {
        return parse(result, site, url -> true);
    }


    /** 서비스가 나눠 준 글의 나머지를 읽는다. 모양이 다른 위치는 버린다. */
    static ScreenRead.TextRest rest(JsonNode value) {
        String next = value.path("text_next").asString("");
        return new ScreenRead.TextRest(ScreenRead.TextRest.isPlace(next) ? next : "", value.path("text_restarted").asBoolean(false),
            value.path("text_changed").asBoolean(false), value.path("text_before").asString(""), value.path("text_after").asString(""));
    }


    /** 화면에 보이는데 읽지 못한 끼워진 화면을 읽는다. 모르는 까닭과 모양이 다른 줄은 버린다. */
    static List<UnreadFrames> unreadFrames(BrowserScreenLink.Screen screen) {
        List<UnreadFrames> found = new ArrayList<>();
        for (JsonNode row : screen.page().path("unread_frames")) {
            int count = row.path("count").asInt(0);
            if (count < 1) {
                continue;
            }
            List<String> sites = new ArrayList<>();
            for (JsonNode site : row.path("sites")) {
                if (site.isString() && FRAME_SITE.matcher(site.asString()).matches() && sites.size() < MAX_FRAME_SITES) {
                    sites.add(site.asString());
                }
            }
            UnreadFrames.Reason.of(row.path("reason").asString("")).ifPresent(reason -> found.add(new UnreadFrames(reason, count, sites)));
        }
        return List.copyOf(found);
    }


    /**
     * 브라우저 서비스가 돌려준 읽기 식의 원값을 읽는다. 서비스는 {@code Runtime.evaluate} 의 답에서 값만 꺼내 준다. 판정은 {@link #parse(JsonNode, String, Predicate)}
     * 와 같다.
     */
    static PageRead parseValue(JsonNode value, String site, Predicate<String> allowed) {
        ObjectNode result = JSON.createObjectNode();
        result.putObject("result").set("value", value);
        return parse(result, site, allowed);
    }


    /**
     * {@link #parse(JsonNode, String)} 에 더해, 식이 돌 때의 {@code location.href} 가 {@code allowed} 를 지나지 않으면
     * {@link PageReadStatus#PAGE_CHANGED} 로 버린다. 탭 목록의 주소와 달리 페이지가 꾸미지 못한다. 그 주소가 Chrome 오류 화면이면 열려던 주소에
     * 접속하지 못한 것이라 {@link PageReadStatus#PAGE_UNREACHABLE} 이다. 이때 탭 목록에는 열려던 주소가 그대로 남는다.
     */
    static PageRead parse(JsonNode result, String site, Predicate<String> allowed) {
        if (result == null || result.has("exceptionDetails") || !result.path("result").path("value").isObject()) {
            throw new IllegalStateException("page read script failed");
        }
        JsonNode value = result.path("result").path("value");
        if (value.path("url").asString("").startsWith(CHROME_ERROR)) {
            return PageRead.failed(PageReadStatus.PAGE_UNREACHABLE);
        }
        if (!allowed.test(value.path("url").asString(""))) {
            return PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        List<Map<String, Object>> elements = new ArrayList<>();
        int[] options = {0};
        int remainingValues = MAX_FIELD_VALUES;
        boolean allowValues = value.path("payment_screen").isBoolean() && !value.path("payment_screen").asBoolean()
            && value.path("authentication_required").isBoolean() && !value.path("authentication_required").asBoolean();
        int payments = 0;
        int others = 0;
        int framed = 0;
        for (JsonNode row : value.path("elements")) {
            String kind = row.path("kind").asString("");
            String ref = row.path("ref").asString("");
            if (!KINDS.contains(kind) || !REF.matcher(ref).matches()) {
                continue;
            }
            if (ref.startsWith("f")) {
                if (framed >= MAX_FRAME_ELEMENTS) {
                    continue;
                }
                framed++;
            } else if (elements.size() - framed >= MAX_ELEMENTS) {
                // 상품 아래쪽의 구매 준비 단추(위임 가능하고 사람 몫이 아닌 단추)도 읽기 식에서 결제 단추와 같은 몫으로 남긴다.
                boolean purchase = row.path("delegatable").asBoolean(false) && !row.path("human_only").asBoolean(false);
                boolean payment = purchase || "payment".equals(row.path("reason").asString(""));
                if (!purchase && !row.path("human_only").asBoolean(false)) {
                    continue;
                }
                if (payment && payments < MAX_PAYMENT_EXTRA) {
                    payments++;
                } else if (others < MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA) {
                    others++;
                } else {
                    continue;
                }
            }
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("ref", ref);
            element.put("kind", kind);
            if (row.has("effect")) {
                element.put("effect", row.path("effect").asString("blocked"));
            }
            element.put("label", clip(row.path("label").asString(""), MAX_LABEL));
            if ("input".equals(kind)) {
                element.put("input_type", clip(row.path("input_type").asString("text"), 20));
            }
            JsonNode file = row.path("file");
            if (file.isObject()) {
                List<String> chosen = file.path("chosen").valueStream().limit(MAX_CHOSEN).map(name -> clip(name.asString(""), MAX_LABEL)).toList();
                element.put("file", new PageFileField(clip(file.path("accept").asString(""), MAX_ACCEPT), file.path("multiple").asBoolean(false), chosen));
            }
            if (row.path("disabled").asBoolean(false)) {
                element.put("disabled", true);
            }
            if (row.path("readonly").asBoolean(false)) {
                element.put("readonly", true);
            }
            String reason = row.path("reason").asString("");
            String href = "link".equals(kind) ? row.path("href").asString("") : "";
            if (!href.isEmpty() && !allowed.test(href)) {
                // 목적지가 공개 웹 주소가 아닌 링크는 누르지 않고 사람에게 넘긴다. 목적지는 모델에 주지 않는다.
                // 화면 쪽이 결제나 비밀 칸으로 분류했으면 그 분류를 남긴다. 「javascript:」 결제 링크가 blocked 로 바뀌면 그 분류를 보는 경계가 놓친다
                boolean classified = row.path("human_only").asBoolean(false) && REASONS.contains(reason) && !"blocked".equals(reason);
                element.put("human_only", true);
                element.put("reason", classified ? reason : "blocked");
            } else if (row.path("human_only").asBoolean(false)) {
                element.put("human_only", true);
                element.put("reason", REASONS.contains(reason) ? reason : "unclear");
            } else if (row.path("free_click").asBoolean(false) && !row.path("toggle").asBoolean(false) && !row.path("disabled").asBoolean(false)
                && ("link".equals(kind) ? !href.isEmpty() : "button".equals(kind))) {
                // 사람 몫으로 바꾼 요소에는 붙이지 않는다(design DECISION7). 링크는 누르지 않고 이 주소로 옮긴다. 모델에는 주지 않는다
                if (!row.path("effect").asString("").startsWith("purchase-")) {
                    element.put("free_click", true);
                }
                if (!href.isEmpty()) {
                    element.put(PageRead.HREF, href);
                }
            } else if (!href.isEmpty() && !row.path("toggle").asBoolean(false) && !row.path("disabled").asBoolean(false)
                && !sameDocument(href, value.path("url").asString(""))) {
                // 그냥 누르지 못하는 링크도 목적지를 남긴다. 누르기 전에 주문서로 가는 링크인지 본다. 모델에는 주지 않는다
                element.put(PageRead.HREF, href);
            }
            if (row.path("delegatable").asBoolean(false) && (href.isEmpty() || allowed.test(href))) {
                element.put("delegatable", true);
            }
            // 눌리지 않는 요소에만 붙인다. 요소마다 참을 붙이면 읽을 때마다 모델 입력이 커진다
            if (!row.path(PageRead.PRESSABLE).asBoolean(true)) {
                element.put(PageRead.PRESSABLE, false);
                String blocked = row.path(PageRead.BLOCKED_BY).asString("");
                if (BLOCKS.contains(blocked)) {
                    element.put(PageRead.BLOCKED_BY, blocked);
                }
            }
            states(row, kind, element, options);
            // role=radio 로 만든 라디오는 종류가 단추로 온다. 끼워진 화면이면 골랐는지 표시가 있다
            if ("input".equals(kind) || "textarea".equals(kind) || "select".equals(kind) || row.path("radio").asBoolean(false)) {
                remainingValues -= fieldValue(row, kind, element, allowValues, remainingValues);
            }
            if (!href.isEmpty() && allowed.test(href) && !sameDocument(href, value.path("url").asString(""))) {
                element.put(PageRead.DESTINATION, href);
            }
            JsonNode form = row.path(PageRead.SUBMITS);
            String identity = form.path("form").asString("");
            submits(form.path("method").asString(""), form.path("target").asString(""), form.path("url").asString(""))
                .filter(allowed).filter(url -> identity.matches("[0-9a-f]{32}"))
                .ifPresent(url -> element.put(PageRead.SUBMITS, new BrowserScreenLink.Submission(url, identity)));
            String clickKey = row.path(PageRead.CLICK_KEY).asString("");
            if ("button".equals(kind) && !clickKey.isEmpty() && clickKey.length() <= 8192) {
                element.put(PageRead.CLICK_KEY, clickKey);
            }
            elements.add(element);
        }
        String text = value.path("text").asString("");
        // 사이트는 식이 실제로 돈 문서의 주소에서 얻는다. 앞서 조회한 탭 목록의 주소는 그 사이 바뀌었을 수 있다
        String documentSite = WebHosts.host(value.path("url").asString(""));
        if (documentSite.isEmpty()) {
            // 식이 돈 문서의 주소를 확인하지 못하면 어느 사이트의 글인지 알 수 없어 버린다
            return PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        return new PageRead(PageReadStatus.OK, documentSite, clip(value.path("title").asString(""), MAX_TITLE), clip(text, MAX_TEXT),
            value.path("text_truncated").asBoolean(false) || text.length() > MAX_TEXT, elements,
            value.path("elements_truncated").asBoolean(false), screen(value.path("url").asString(""), value.path("document").asString("")),
            "", value.path("payment_screen").asBoolean(false), value.path("authentication_required").asBoolean(false),
            screenRule(value.path("payment_rule").asString("")), screenRule(value.path("authentication_rule").asString("")));
    }


    /** 단추가 든 화면에서 https 로 보내는 POST 양식의 주소다. 다른 창이나 바깥 화면으로 내는 양식의 주소는 받지 않는다. */
    private static Optional<String> submits(String method, String target, String url) {
        return "post".equals(method) && (target.isEmpty() || "_self".equalsIgnoreCase(target)) && url.startsWith("https://")
            ? Optional.of(url) : Optional.empty();
    }


    /** 서비스가 정해 둔 코드 모양만 받는다. 화면 글이 로그와 실행 기록에 섞이지 않게 한다. */
    private static String screenRule(String rule) {
        return SCREEN_RULE.matcher(rule).matches() ? rule : "";
    }


    private static int fieldValue(JsonNode row, String kind, Map<String, Object> element, boolean allowValues, int remaining) {
        String code = row.path(PageRead.SHOWN_CODE).asString("");
        if ("input".equals(kind) && SHOWN_CODE_FORM.matcher(code).matches()) {
            element.put(PageRead.SHOWN_CODE, code);
            return 0;
        }
        String value = row.path("value").asString("");
        boolean withheld = row.path("value_withheld").asBoolean(false) || "secret".equals(element.get("reason"));
        if (withheld || (!allowValues && row.path("value").isString())) {
            element.put("value_withheld", true);
            if (row.path("value_present").asBoolean(false) || !value.isEmpty()) {
                element.put("value_present", true);
            }
        } else if (allowValues && !"select".equals(kind) && row.path("value").isString() && !element.containsKey("human_only")) {
            String masked = PersonalDataPatterns.maskFieldText(value);
            String clipped = clip(masked, Math.min(MAX_FIELD_VALUE, remaining));
            element.put("value", clipped);
            if (!masked.equals(value) || row.path("value_redacted").asBoolean(false)) {
                element.put("value_redacted", true);
            }
            if (clipped.length() < masked.length() || row.path("value_truncated").asBoolean(false)) {
                element.put("value_truncated", true);
            }
            return clipped.length();
        } else if (allowValues && row.path("value_empty").asBoolean(false)) {
            element.put("value_empty", true);
        }
        return 0;
    }


    /** 켜짐과 펼침 상태, 고르기 칸의 고른 이름과 선택지 이름을 옮긴다. */
    private static void states(JsonNode row, String kind, Map<String, Object> element, int[] options) {
        if (("button".equals(kind) || "link".equals(kind)) && row.path("expanded").isBoolean()) {
            element.put("expanded", row.path("expanded").asBoolean());
        }
        if (row.path("toggle").asBoolean(false) && !"select".equals(kind)) {
            element.put("toggle", true);
            if (row.path("radio").asBoolean(false)) {
                element.put("radio", true);
            }
            if (row.path("checked").isBoolean()) {
                element.put("checked", row.path("checked").asBoolean());
            }
        }
        if (!"select".equals(kind)) {
            return;
        }
        if (row.path("selected").isString()) {
            element.put("selected", clip(row.path("selected").asString(), MAX_LABEL));
        }
        List<String> names = new ArrayList<>();
        boolean truncated = row.path("options_truncated").asBoolean(false);
        for (JsonNode option : row.path("options")) {
            if (names.size() >= MAX_OPTIONS || options[0] >= MAX_ALL_OPTIONS) {
                truncated = true;
                break;
            }
            names.add(clip(option.asString(""), MAX_LABEL));
            options[0]++;
        }
        element.put("options", names);
        if (truncated) {
            element.put("options_truncated", true);
        }
    }


    /**
     * 문서 지문이다. 식이 돈 주소와 그 문서가 열린 시각({@code performance.timeOrigin})의 SHA-256 이다. 다른 주소로 가거나 새로 고치면
     * 바뀌고, 광고나 뉴스처럼 같은 문서 안의 글과 요소가 바뀌는 것으로는 바뀌지 않는다. 승인 지문은 여기에 대상 요소를 더한다
     * ({@link PageRead#screen(List)}, 「PR3 화면 묶음 조작」).
     */
    static String screen(String url, String document) {
        return Sha256.hex(url + "\n" + document);
    }


    /**
     * 페이지가 준 글을 {@code max} 자(UTF-16 단위)까지 옮긴다. 이모지 같은 서로게이트 쌍이 상한에 걸리면 그 쌍 앞에서 자르고, 페이지 글에 원래
     * 있던 짝 없는 서로게이트는 U+FFFD 로 바꾼다. 짝 없는 서로게이트가 도구 답에 들어가면 Jackson 이 그 글자를 유니코드 이스케이프로 적고 Hermes 의 MCP
     * 클라이언트가 그 JSON 을 해석하지 못한다. 읽기 식도 같은 규칙으로 잘라, 요소 이름이 식이 다시 센 이름과 같게 남는다.
     */
    static String clip(String value, int max) {
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                if (out.length() + 2 > max) {
                    break;
                }
                out.append(c).append(value.charAt(++i));
            } else {
                out.append(Character.isSurrogate(c) ? '\uFFFD' : c);
            }
        }
        return out.toString();
    }


    /** 두 주소가 조각(#) 앞까지 같은가. 같은 문서 안의 자리 옮기기다. 읽은 주소를 모르면 다른 문서로 본다. */
    private static boolean sameDocument(String target, String current) {
        return !current.isBlank() && withoutFragment(target).equals(withoutFragment(current));
    }


    private static String withoutFragment(String address) {
        int at = address.indexOf('#');
        return at < 0 ? address : address.substring(0, at);
    }
}
