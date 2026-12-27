package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 통합 검사의 브라우저 서비스 로그인 동작이다. 화면 읽기({@code login.read})만 {@link FakeCdpTargets} 의 읽기 답으로 흉내 낸다. 판정은
 * {@link FakeCdpTargets#loginForm}, 화면 요약은 {@link FakeCdpTargets#loginScreen} 이고, 없으면 읽기 답의 주소로 칸과 글이 없는 최상위 화면이다.
 * 서비스처럼 공개 HTTP 작업 화면은 판단용 요청에서만 읽는다. 저장한 값 넣기는 {@link FakeCdpTargets#onSavedValueFill} 이 답한다. 다른 동작은 닿지 못한 것으로 실패한다.
 */
public final class FakeCdpLoginLink implements BrowserLoginLink {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdpTargets cdp;


    public FakeCdpLoginLink(FakeCdpTargets cdp) {
        this.cdp = cdp;
    }


    @Override
    public JsonNode call(Target target, Action action, String caller, Map<String, ?> request) {
        String tab = String.valueOf(request.get("tabId"));
        if (action != Action.READ || cdp.pages.stream().noneMatch(page -> page.id().equals(tab))) {
            throw new IllegalStateException("login operation failed");
        }
        Runnable during = cdp.onLoginRead;
        if (during != null) {
            cdp.onLoginRead = null;
            during.run();
        }
        String url = value(cdp.pageRead).path("url").asString("");
        boolean httpWork = url.startsWith("http://") && "work".equals(request.get("purpose"))
            && !BrowserScreenLink.SYSTEM.equals(caller) && !request.containsKey("authRefs");
        if (BrowserTabControl.nonPublicAddress(url) || (!url.startsWith("https://") && !httpWork)) {
            throw new Refused("blocked_site");
        }
        JsonNode form = cdp.loginForm == null ? JSON.valueToTree(Map.of("top", true, "url", url, "timeOrigin", 1, "newPassword", false,
            "fields", List.of())) : value(cdp.loginForm);
        ObjectNode screen = cdp.loginScreen == null ? (ObjectNode)JSON.valueToTree(Map.of("top", true, "timeOrigin", 1, "url", url, "title", "",
            "texts", List.of(), "elements", List.of(), "frames", List.of())) : (ObjectNode)value(cdp.loginScreen).deepCopy();
        return JSON.valueToTree(Map.of("documents", List.of(Map.of("id", "F1", "url", url, "timeOrigin", 1, "loader", "L1")),
            "frames", List.of(Map.of("frameId", "F1", "form", form, "screen", screen))));
    }


    @Override
    public JsonNode fillPicked(Target target, Map<String, ?> request) {
        if (cdp.onSavedValueFill == null) {
            throw new Refused("page_changed");
        }
        return JSON.valueToTree(Map.of("status", cdp.onSavedValueFill.apply(JSON.valueToTree(request))));
    }


    @Override
    public Runnable watch(Target target, String tabId, String mode, String host, Consumer<JsonNode> receive, Runnable lost) {
        throw new IllegalStateException("login subscription failed");
    }


    @Override
    public void clearCookies(Target target, List<String> domains) {
        // 통합 검사는 쿠키를 갖지 않는다
    }


    private static JsonNode value(String evaluated) {
        return evaluated == null ? JSON.createObjectNode() : JSON.readTree(evaluated).path("result").path("value");
    }
}
