package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 지금 화면을 다루는 동작의 요청을 만들고 응답의 모양을 확인한다(docs/features/browser/browser-service/design.md 의 「서비스 내부 계약」).
 *
 * <p>서명이 확인된 응답이라도 약속한 칸이 없거나 모양이 다르면 닿지 못한 것으로 답한다. 부르는 쪽이 모양이 다른 내용을 화면 글이나 사진으로 쓰지 않게 하려는 것이다.
 * 실패 응답의 {@code connectorId} 는 보낸 목록에 있는 번호일 때만 돌려준다. 로그에는 동작 이름과 원인 code 만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserServiceScreens implements BrowserScreenLink {

    /** 읽기와 사진, 창 동작의 마감이다. 옮기기 전 CDP 명령 하나의 시간 초과와 같다. */
    static final Duration DEADLINE = Duration.ofSeconds(10);
    /** 문서 한 건의 마감이다. 옮기기 전 문서 읽기의 시간 초과와 같다. */
    static final Duration DOCUMENT_DEADLINE = Duration.ofSeconds(10);
    /** 원격 화면의 조회는 왕복 전체가 이 시간 안에 끝나야 한다. */
    static final Duration SCREEN_ROUND_TRIP = Duration.ofMillis(200);
    /** 사진의 base64 글자 수 상한이다. 약 2MB 다. */
    static final int MAX_IMAGE_BASE64 = 2 * 1024 * 1024 * 4 / 3;
    /** 문서 한 건의 본문 바이트 상한이다. */
    static final int MAX_DOCUMENT_BYTES = 2_000_000;

    private static final Pattern TAB_ID = Pattern.compile("^[A-Za-z0-9]{1,128}$");
    private static final String JPEG = "image/jpeg";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserServiceClient client;


    @Override
    public Reply<Tabs> tabs(Target target, List<PluginTab> pluginTabs) {
        byte[] body = json(Map.of("pluginTabs", plugins(pluginTabs)));
        return reply(ServiceOperation.SCREEN_TABS, client.call(
            ServiceOperation.SCREEN_TABS, target.containerId(), target.cdp(), DEADLINE, true, TOOL, body), List.of(), BrowserServiceScreens::readTabs);
    }


    @Override
    public Reply<Tabs> tabsForScreen(Target target, List<PluginTab> pluginTabs) {
        byte[] body = json(Map.of("pluginTabs", plugins(pluginTabs)));
        return reply(ServiceOperation.SCREEN_TABS, client.callOnce(
            ServiceOperation.SCREEN_TABS, target.containerId(), target.cdp(), SCREEN_ROUND_TRIP, SCREEN, body), List.of(), BrowserServiceScreens::readTabs);
    }


    @Override
    public Reply<Screen> read(Target target, Rules rules) {
        return screen(ServiceOperation.SCREEN_READ, target, rules);
    }


    @Override
    public Reply<Screen> screenshot(Target target, Rules rules) {
        return screen(ServiceOperation.SCREEN_SCREENSHOT, target, rules);
    }


    private Reply<Screen> screen(ServiceOperation operation, Target target, Rules rules) {
        Map<String, Object> body = new LinkedHashMap<>();
        // 그룹 차단 목록은 없어졌다. 이미지가 이 칸을 요구하는 동안 빈 목록으로 보낸다
        body.put("blockedSites", List.of());
        body.put("ownedSites", rules.ownedSites());
        body.put("pluginTabs", plugins(rules.pluginTabs()));
        body.put("excludedTabIds", List.copyOf(rules.excludedTabIds()));
        body.put("busyRootTabIds", Map.of("relay", List.copyOf(rules.relayTabIds()), "login", List.copyOf(rules.loginTabIds())));
        boolean photo = operation == ServiceOperation.SCREEN_SCREENSHOT;
        return reply(operation, client.call(operation, target.containerId(), target.cdp(), DEADLINE, true, TOOL, json(body)),
            rules.ownedSites(), result -> readScreen(result, photo));
    }


    @Override
    public Reply<Document> document(Target target, String url, List<OwnedSite> ownedSites) {
        byte[] body = json(Map.of("url", url, "blockedSites", List.of(), "ownedSites", ownedSites));
        return reply(ServiceOperation.DOCUMENT_READ, client.call(
            ServiceOperation.DOCUMENT_READ, target.containerId(), target.cdp(), DOCUMENT_DEADLINE, true, TOOL, body), ownedSites,
            BrowserServiceScreens::readDocument);
    }


    @Override
    public Reply<Tab> ensure(Target target, List<PluginTab> pluginTabs) {
        byte[] body = json(Map.of("pluginTabs", plugins(pluginTabs)));
        return reply(ServiceOperation.SCREEN_ENSURE, client.call(
            ServiceOperation.SCREEN_ENSURE, target.containerId(), target.cdp(), DEADLINE, false, TOOL, body), List.of(),
            result -> tabId(result.path("tabId")).map(id -> new Tab(id, result.path("url").asString(""))));
    }


    @Override
    public Reply<Void> trim(
        Target target, List<PluginTab> pluginTabs, int maxAttached, Set<String> guardedTabIds, boolean finishing, boolean onlyOverflow) {
        byte[] body = json(Map.of("pluginTabs", plugins(pluginTabs), "maxAttached", maxAttached, "guardedTabIds", List.copyOf(guardedTabIds),
            "finishing", finishing, "onlyOverflow", onlyOverflow));
        return reply(ServiceOperation.SCREEN_TRIM, client.call(
            ServiceOperation.SCREEN_TRIM, target.containerId(), target.cdp(), DEADLINE, false, SYSTEM, body), List.of(), result -> Optional.empty());
    }


    @Override
    public Reply<Void> recover(Target target, String tabId) {
        byte[] body = json(Map.of("tabId", tabId));
        return reply(ServiceOperation.SCREEN_RECOVER, client.call(
            ServiceOperation.SCREEN_RECOVER, target.containerId(), target.cdp(), DEADLINE, false, TOOL, body), List.of(), result -> Optional.empty());
    }


    @Override
    public Reply<String> openTemporary(Target target) {
        return reply(ServiceOperation.SCREEN_TEMPORARY_OPEN, client.call(
            ServiceOperation.SCREEN_TEMPORARY_OPEN, target.containerId(), target.cdp(), DEADLINE, false, LOGIN, json(Map.of())), List.of(),
            result -> tabId(result.path("tabId")));
    }


    /**
     * 서비스의 답을 포트의 결과로 옮긴다. 결과가 없는 동작({@code Void})은 {@code read} 가 빈 값을 주고 그대로 성공이다.
     */
    private static <T> Reply<T> reply(
        ServiceOperation operation, ServiceReply reply, List<OwnedSite> sent, Function<JsonNode, Optional<T>> read) {
        return switch (reply) {
            case ServiceReply.Unreachable unreachable -> new Unreachable<>();
            case ServiceReply.Failed failed -> {
                String connector = failed.body().path("connectorId").asString("");
                // 보낸 목록에 없는 플러그인 번호는 안내에 쓰지 않는다
                boolean known = sent.stream().anyMatch(site -> site.connectorId().equals(connector));
                yield new Refused<>(failed.code(), failed.body().path("kind").asString(""), known ? connector : "",
                    tabId(failed.body().path("tabId")).orElse(""));
            }
            case ServiceReply.Ok ok -> {
                boolean empty = operation == ServiceOperation.SCREEN_TRIM || operation == ServiceOperation.SCREEN_RECOVER;
                Optional<T> value = empty ? Optional.empty() : read.apply(ok.result());
                if (!empty && value.isEmpty()) {
                    log.warn("browser service reply has an unexpected shape op={}", operation.operationName());
                    yield new Unreachable<>();
                }
                yield new Done<>(value.orElse(null));
            }
        };
    }


    private static Optional<Tabs> readTabs(JsonNode result) {
        JsonNode current = result.path("currentTabId");
        if (!result.path("tabs").isArray() || !(current.isNull() || tabId(current).isPresent())) {
            return Optional.empty();
        }
        List<Tab> tabs = new ArrayList<>();
        for (JsonNode tab : result.path("tabs")) {
            Optional<String> id = tabId(tab.path("id"));
            if (id.isEmpty() || !tab.path("url").isString()) {
                return Optional.empty();
            }
            tabs.add(new Tab(id.get(), tab.path("url").asString()));
        }
        return Optional.of(new Tabs(current.isNull() ? null : current.asString(), List.copyOf(tabs)));
    }


    private static Optional<Screen> readScreen(JsonNode result, boolean photo) {
        Optional<String> tab = tabId(result.path("tabId"));
        JsonNode openers = result.path("openerTabIds");
        if (tab.isEmpty() || !openers.isArray() || !result.path("beforeUrl").isString() || !result.path("documentUrl").isString()
            || !result.path("afterUrl").isString()) {
            return Optional.empty();
        }
        List<String> parents = new ArrayList<>();
        for (JsonNode opener : openers) {
            Optional<String> id = tabId(opener);
            if (id.isEmpty()) {
                return Optional.empty();
            }
            parents.add(id.get());
        }
        String image = result.path("imageBase64").asString("");
        if (photo && (!JPEG.equals(result.path("mimeType").asString("")) || image.isEmpty() || image.length() > MAX_IMAGE_BASE64)) {
            return Optional.empty();
        }
        if (!photo && !result.path("page").isObject()) {
            return Optional.empty();
        }
        return Optional.of(new Screen(tab.get(), List.copyOf(parents), result.path("beforeUrl").asString(), result.path("documentUrl").asString(),
            result.path("afterUrl").asString(), photo ? null : result.path("page"), photo ? image : null));
    }


    private static Optional<Document> readDocument(JsonNode result) {
        int status = result.path("status").asInt(0);
        if (!result.path("afterUrl").isString() || status < 100 || status > 599) {
            return Optional.empty();
        }
        byte[] html = null;
        if (result.has("htmlBase64")) {
            try {
                html = Base64.getDecoder().decode(result.path("htmlBase64").asString(""));
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
            if (html.length > MAX_DOCUMENT_BYTES) {
                return Optional.empty();
            }
        }
        return Optional.of(new Document(result.path("afterUrl").asString(), status, text(result.path("location")), html,
            text(result.path("contentType"))));
    }


    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }


    private static Optional<String> tabId(JsonNode node) {
        return node.isString() && TAB_ID.matcher(node.asString()).matches() ? Optional.of(node.asString()) : Optional.empty();
    }


    private static List<Map<String, Object>> plugins(List<PluginTab> tabs) {
        return tabs.stream().map(tab -> Map.<String, Object>of("id", tab.id(), "active", tab.active(), "guarded", tab.guarded())).toList();
    }


    private static byte[] json(Map<String, Object> body) {
        return JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
    }
}
