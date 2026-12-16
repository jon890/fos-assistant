package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.LoginTopRead;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 로그인 흐름과 작업 탭 판정이 브라우저 서비스로 화면을 읽고 로그인 창을 여닫는 길이다(docs/features/browser/browser-service/design.md 의 「6단계 로그인
 * 값 넣기」). 판정 식과 화면 요약은 서비스의 {@code login.read} 한 번으로 받고 지금의 {@link LoginForm}, {@link LoginScreenDigest} 모양으로 옮긴다.
 *
 * <p>최상위 호스트를 모르면 판정만 먼저 읽고, 그 호스트의 등록 도메인을 붙여 같은 등록 도메인의 끼워진 화면까지 읽는다. 끼워진 화면을 고르는 상한과 차례는
 * CDP 로 읽던 때와 같다({@link LoginScreenScript#addInner}). 값을 넣는 길이 아직 CDP 로 같은 탭을 다시 읽으므로 두 길의 요소 번호가 같아야 한다.
 * 화면 글과 주소는 실패 사유와 로그에 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
class LoginReads {

    /** 읽기 식의 요소 번호를 함께 보낼 수 있는 상한이다. 서비스가 받는 상한과 같다. */
    static final int MAX_REFS = 32;

    private final BrowserTabControl tabs;
    private final BrowserUsage usage;
    private final BrowserLoginHold loginHold;
    private final BrowserLoginLink service;
    private final BrowserScreenLink screens;


    /**
     * 켜진 브라우저의 서비스에 일을 맡긴다. 그동안 브라우저를 쓰는 중으로 둔다. 꺼졌으면 빈 값이고, 일이 실패하면 던진다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    <T> Optional<T> with(Long userId, Function<Target, T> work) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            return Optional.ofNullable(work.apply(new Target(running.get().browser().containerId(), running.get().cdp())));
        }
    }


    /**
     * 그 탭의 용도다. 로그인 잠금이 지키는 탭(전용 로그인 창과 그 창이 연 팝업)은 {@code login}, 나머지는 작업 탭 {@code work} 다. 로그인 흐름이 아닌 호출자는 작업
     * 탭만 읽는다. 서비스도 전용 창인지와 용도가 다르면 거절한다.
     */
    String purpose(Long userId, String tab, String caller) {
        return BrowserScreenLink.LOGIN.equals(caller) && loginHold.guarded(userId).contains(tab) ? "login" : "work";
    }


    /** 최상위 판정만 읽는다. http 이거나 공개 웹 주소가 아닌 화면은 서비스가 거절해 던진다. */
    LoginTopRead top(Target target, String tab, String purpose, String caller) {
        return top(service.call(target, Action.READ, caller, Map.of("tabId", tab, "purpose", purpose)));
    }


    /** 판정과 같은 등록 도메인의 끼워진 화면까지 담은 화면 요약을 읽는다. 읽는 사이 최상위 호스트가 바뀌면 서비스가 거절해 던진다. */
    LoginScreenDigest screen(Target target, String tab, String purpose, List<String> refs, String caller) {
        String host = top(target, tab, purpose, caller).host();
        Map<String, Object> request = new HashMap<>(Map.of("tabId", tab, "purpose", purpose, "site", site(host), "host", host));
        if (!refs.isEmpty()) {
            request.put("refs", refs.stream().distinct().limit(MAX_REFS).toList());
        }
        return digest(service.call(target, Action.READ, caller, request));
    }


    /**
     * 그 탭의 지금 주소다. 서비스가 화면 읽기를 거절한 탭(http, 공개 웹이 아닌 주소)이 어떤 주소인지 판정할 때만 쓴다. 화면 글은 받지 않는다. 탭이 없으면 빈 값이다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    Optional<String> tabUrl(Target target, String tab) {
        return switch (screens.tabs(target, List.of())) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream().filter(each -> each.id().equals(tab))
                .map(BrowserScreenLink.Tab::url).findFirst();
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /**
     * 서비스가 아는 탭 번호 전부다. 다시 뜬 뒤 남은 로그인 창을 찾을 때만 쓴다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    List<String> tabIds(Target target) {
        return switch (screens.tabs(target, List.of())) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream().map(BrowserScreenLink.Tab::id).toList();
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /** 서비스의 읽기 결과에서 최상위 판정과 탭 주소를 꺼낸다. */
    static LoginTopRead top(JsonNode result) {
        JsonNode frames = result.path("frames");
        JsonNode documents = result.path("documents");
        if (!frames.isArray() || frames.isEmpty() || !documents.isArray() || documents.isEmpty() || !documents.get(0).path("url").isString()) {
            throw new IllegalStateException("login read answered an unexpected shape");
        }
        return new LoginTopRead(LoginFormScript.parseValue(frames.get(0).path("form")), documents.get(0).path("url").asString());
    }


    /**
     * 서비스의 읽기 결과를 화면 요약으로 옮긴다. 첫 문서가 최상위이고 나머지는 같은 등록 도메인의 끼워진 화면을 문서 차례(깊이 우선)로 담았다. CDP 로 읽던 때처럼
     * 끼워진 화면은 {@link LoginScreenScript#MAX_INNER} 개까지 더하고, 모양이 다른 화면은 뺀다.
     */
    static LoginScreenDigest digest(JsonNode result) {
        JsonNode frames = result.path("frames");
        if (!frames.isArray() || frames.isEmpty()) {
            throw new IllegalStateException("login read answered an unexpected shape");
        }
        LoginScreenDigest top = LoginScreenScript.parseValue(frames.get(0).path("screen"), true);
        List<LoginScreenDigest.Inner> inner = new ArrayList<>();
        List<LoginScreenDigest.Text> texts = new ArrayList<>(top.texts());
        List<LoginScreenDigest.Element> elements = new ArrayList<>(top.elements());
        for (int i = 1; i < frames.size() && inner.size() < LoginScreenScript.MAX_INNER; i++) {
            JsonNode frame = frames.get(i);
            String frameId = frame.path("frameId").asString("");
            LoginScreenDigest read;
            try {
                read = LoginScreenScript.parseValue(frame.path("screen"), false);
            } catch (IllegalStateException ex) {
                continue;
            }
            if (frameId.isEmpty() || !read.https()) {
                continue;
            }
            LoginScreenScript.addInner(inner, frameId, read, texts, elements);
        }
        return inner.isEmpty() ? top : new LoginScreenDigest(top.url(), top.title(), top.timeOrigin(), texts, elements, top.frames(), inner);
    }


    /** 그 호스트의 등록 도메인이다. 공개 접미사 목록에 없는 호스트는 호스트 그대로를 사이트로 본다. 로그인 흐름의 다른 곳과 같다. */
    static String site(String host) {
        return LoginSites.site(host).orElse(host);
    }


    static String host(String url) {
        return WebHosts.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }
}
