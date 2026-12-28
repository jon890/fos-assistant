package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    /** 주소로 가기의 마감이다. 문서가 바뀔 때까지의 기다림 상한(10초)에 빈 화면을 만들고 창에 붙는 시간을 더했다. */
    static final Duration NAVIGATE_DEADLINE = Duration.ofSeconds(12);
    /** 조작의 단계 하나에 주는 시간이다. 서비스가 요소 하나를 다루는 기다림 상한과 같다. */
    static final Duration STEP_DEADLINE = Duration.ofSeconds(10);
    /** 조작의 마감에 더하는 여유다. 창을 고르고 응답을 서명해 돌려줄 시간이다. */
    static final Duration ACT_MARGIN = Duration.ofSeconds(5);
    /** 서비스가 받는 마감의 상한이다. 이미지의 {@code protocol.ts} 가 원본이다. */
    static final Duration MAX_DEADLINE = Duration.ofSeconds(120);
    /** 여는 항목을 누른 뒤 서비스가 이동과 새 창을 지키는 시간의 상한이다. 이미지의 {@code entry.ts} 가 원본이다(1초와 5초). */
    static final Duration ENTRY_GUARD = Duration.ofSeconds(6);
    /** 멈춤의 마감이다. 서비스는 화면 동작의 줄을 서지 않고 바로 답한다. */
    static final Duration STOP_DEADLINE = Duration.ofSeconds(2);
    /** 문서 한 건의 마감이다. 옮기기 전 문서 읽기의 시간 초과와 같다. */
    static final Duration DOCUMENT_DEADLINE = Duration.ofSeconds(10);
    /** 사진의 base64 글자 수 상한이다. 약 2MB 다. */
    static final int MAX_IMAGE_BASE64 = 2 * 1024 * 1024 * 4 / 3;
    /** 문서 한 건의 본문 바이트 상한이다. */
    static final int MAX_DOCUMENT_BYTES = 2_000_000;
    /** 서비스가 받는 요청 본문의 바이트 상한이다. 이미지의 {@code server.ts} 가 원본이고, 넘으면 서비스가 읽지 않고 연결을 끊는다. */
    static final int MAX_BODY_BYTES = 1024 * 1024;
    /** 조작을 시킨 대화의 번호를 넣는 칸이다. 번호가 커도 숫자가 바뀌지 않게 글로 보낸다. */
    static final String CONVERSATION = "conversation";
    /** 본문에 {@link #CONVERSATION} 칸이 더하는 바이트의 상한이다. */
    private static final int CONVERSATION_BYTES = 64;

    private static final Pattern TAB_ID = Pattern.compile("^[A-Za-z0-9]{1,128}$");
    private static final Set<String> STOPPED = Set.of(CHANGED, CLEARED, TAKEN, FAILED, REFUSED);
    private static final Set<String> ENTRY_STOPPED = Set.of(CHANGED, REFUSED, UNGUARDED, TAKEN, FAILED);
    private static final Set<String> DIALOG_KINDS = Set.of("alert", "confirm", "prompt", "beforeunload");
    /** 창 글의 글자 수 상한이다. 이미지의 {@code STREAM.dialogChars} 와 같다. */
    private static final int MAX_DIALOG_MESSAGE = 500;
    /** 닫은 창을 받는 수의 상한이다. 이미지의 {@code dialog-guard.ts} 가 더 적게 보낸다. */
    private static final int MAX_CLOSED_DIALOGS = 10;
    /** 덮은 요소 위의 단추를 받는 수와 이름 하나의 글자 수 상한이다. 이미지의 {@code page-command.ts}, {@code page-text.ts} 와 같다. */
    private static final int MAX_COVER_ELEMENTS = 20;
    private static final int MAX_COVER_TEXT = 80;
    private static final Set<String> COVER_KINDS = Set.of("button", "link");
    private static final Pattern COVER_REF = Pattern.compile("^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$");
    private static final String JPEG = "image/jpeg";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    // 앞 이미지와 호환되도록 pluginTabs와 busyRootTabIds.relay는 빈 배열로 보낸다.
    private final BrowserServiceClient client;


    @Override
    public Reply<Tabs> tabs(Target target) {
        byte[] body = json(Map.of("pluginTabs", List.of()));
        return reply(ServiceOperation.SCREEN_TABS, client.call(
            ServiceOperation.SCREEN_TABS, target.browser(), DEADLINE, true, TOOL, body), List.of(), BrowserServiceScreens::readTabs);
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
        judged(body, rules);
        boolean photo = operation == ServiceOperation.SCREEN_SCREENSHOT;
        if (!photo && rules.find() != null) {
            body.put("find", rules.find());
        }
        if (!photo && rules.textFrom() != null) {
            body.put("textFrom", rules.textFrom());
        }
        return reply(operation, client.call(operation, target.browser(), DEADLINE, true, TOOL, json(body)),
            rules.ownedSites(), result -> readScreen(result, photo));
    }


    @Override
    public Reply<Document> document(Target target, String url, List<OwnedSite> ownedSites) {
        byte[] body = json(Map.of("url", url, "ownedSites", ownedSites));
        return reply(ServiceOperation.DOCUMENT_READ, client.call(
            ServiceOperation.DOCUMENT_READ, target.browser(), DOCUMENT_DEADLINE, true, TOOL, body), ownedSites,
            BrowserServiceScreens::readDocument);
    }


    @Override
    public Reply<Navigated> navigate(Target target, String url, List<OwnedSite> ownedSites, Set<String> excludedTabIds) {
        Map<String, Object> request = new LinkedHashMap<>(Map.of("url", url, "ownedSites", ownedSites, "pluginTabs", List.of()));
        if (excludedTabIds != null) {
            request.put("excludedTabIds", List.copyOf(excludedTabIds));
            request.put("closeAlerts", true);
        }
        by(target, request);
        byte[] body = json(request);
        return reply(ServiceOperation.SCREEN_NAVIGATE, client.call(
            ServiceOperation.SCREEN_NAVIGATE, target.browser(), NAVIGATE_DEADLINE, false, TOOL, body), ownedSites,
            BrowserServiceScreens::readNavigated);
    }


    @Override
    public int fitting(Act act, Rules rules) {
        // 이름이 겹치는 대상은 단계마다 화면 전체의 요소 줄을 넣어 본문이 단계 수만큼 커진다
        int size = json(body(act, List.of(), rules)).length + CONVERSATION_BYTES;
        int count = 0;
        for (ActStep each : act.steps()) {
            size += JSON.writeValueAsString(step(each)).getBytes(StandardCharsets.UTF_8).length + (count == 0 ? 0 : 1);
            if (size > MAX_BODY_BYTES) {
                break;
            }
            count++;
        }
        return count;
    }


    @Override
    public Reply<Acted> act(Target target, Act act, Rules rules) {
        Map<String, Object> body = body(act, act.steps().stream().map(BrowserServiceScreens::step).toList(), rules);
        by(target, body);
        // 단계마다 요소 하나를 다루는 기다림 상한이 있다. 서비스의 마감 상한을 넘기지 않는다
        Duration deadline = STEP_DEADLINE.multipliedBy(act.steps().size()).plus(ACT_MARGIN);
        return reply(ServiceOperation.SCREEN_ACT, client.call(ServiceOperation.SCREEN_ACT, target.browser(),
            deadline.compareTo(MAX_DEADLINE) > 0 ? MAX_DEADLINE : deadline, false, TOOL, json(body)), rules.ownedSites(),
            result -> readActed(result, act.steps().size()));
    }


    @Override
    public Reply<Answered> answer(Target target, DialogAnswer answer, Rules rules) {
        Map<String, Object> step = new LinkedHashMap<>(Map.of("action", "dialog", "dialog", answer.dialog(), "accept", answer.accept()));
        if (answer.text() != null) {
            step.put("text", answer.text());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("actId", answer.actId());
        body.put("tabId", answer.tabId());
        body.put("steps", List.of(step));
        judged(body, rules);
        by(target, body);
        return reply(ServiceOperation.SCREEN_ACT, client.call(ServiceOperation.SCREEN_ACT, target.browser(), DEADLINE, false, TOOL,
            json(body)), rules.ownedSites(), result -> readAnswered(result, answer));
    }


    @Override
    public Reply<Entered> entry(Target target, Entry entry, Rules rules) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("actId", entry.actId());
        body.put("tabId", entry.tabId());
        body.put("documentUrl", entry.documentUrl());
        body.put("document", entry.document());
        body.put("target", target(entry.target()));
        body.put("site", entry.site());
        judged(body, rules);
        by(target, body);
        // 요소 하나를 누르는 기다림 상한에 누른 뒤 지키는 시간을 더한다
        return reply(ServiceOperation.SCREEN_ENTRY, client.call(ServiceOperation.SCREEN_ENTRY, target.browser(),
            STEP_DEADLINE.plus(ENTRY_GUARD).plus(ACT_MARGIN), false, TOOL, json(body)), rules.ownedSites(), BrowserServiceScreens::readEntered);
    }


    @Override
    public Reply<Void> stop(Target target, String actId) {
        byte[] body = json(Map.of("actId", actId));
        return reply(ServiceOperation.SCREEN_STOP, client.call(
            ServiceOperation.SCREEN_STOP, target.browser(), STOP_DEADLINE, true, TOOL, body), List.of(), result -> Optional.empty());
    }


    @Override
    public Reply<Void> trim(Target target, int maxAttached, Set<String> guardedTabIds, boolean finishing) {
        byte[] body = json(Map.of("pluginTabs", List.of(), "maxAttached", maxAttached, "guardedTabIds", List.copyOf(guardedTabIds),
            "finishing", finishing));
        return reply(ServiceOperation.SCREEN_TRIM, client.call(
            ServiceOperation.SCREEN_TRIM, target.browser(), DEADLINE, false, SYSTEM, body), List.of(), result -> Optional.empty());
    }


    @Override
    public Reply<Void> recover(Target target, String tabId) {
        byte[] body = json(Map.of("tabId", tabId));
        return reply(ServiceOperation.SCREEN_RECOVER, client.call(
            ServiceOperation.SCREEN_RECOVER, target.browser(), DEADLINE, false, TOOL, body), List.of(), result -> Optional.empty());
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
                    tabId(failed.body().path("tabId")).orElse(""), readDialogs(failed.body()));
            }
            case ServiceReply.Ok ok -> {
                boolean empty = operation == ServiceOperation.SCREEN_TRIM || operation == ServiceOperation.SCREEN_RECOVER
                    || operation == ServiceOperation.SCREEN_STOP;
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
            result.path("afterUrl").asString(), photo ? null : result.path("page"), photo ? image : null, readDialogs(result)));
    }


    private static Optional<Navigated> readNavigated(JsonNode result) {
        Optional<String> tab = tabId(result.path("tabId"));
        if (tab.isEmpty() || !result.path("beforeUrl").isString() || !result.path("arrivedUrl").isString()) {
            return Optional.empty();
        }
        return Optional.of(new Navigated(tab.get(), result.path("beforeUrl").asString(), result.path("arrivedUrl").asString(),
            readDialogs(result)));
    }


    /**
     * 조작의 답을 읽는다. 한 단계 수가 보낸 단계 수 안에 있고, 시작한 단계의 줄 수가 한 단계 수와 맞아야 한다. 다 했으면 줄 수가 한 단계 수와 같고, 멈췄으면 멈춘
     * 단계의 줄이 하나 더 있을 수 있다.
     */
    private static Optional<Acted> readActed(JsonNode result, int sent) {
        Optional<String> tab = tabId(result.path("tabId"));
        JsonNode done = result.path("done");
        JsonNode rows = result.path("steps");
        String stopped = result.has("stopped") ? result.path("stopped").asString("") : null;
        if (tab.isEmpty() || !done.isIntegralNumber() || !rows.isArray() || stopped != null && !STOPPED.contains(stopped)) {
            return Optional.empty();
        }
        int count = done.asInt();
        boolean whole = stopped == null ? count == sent && rows.size() == count
            : count >= 0 && count <= sent && (rows.size() == count || rows.size() == count + 1) && rows.size() <= sent;
        if (!whole) {
            return Optional.empty();
        }
        List<ActedStep> steps = new ArrayList<>();
        for (JsonNode row : rows) {
            Optional<ActTarget> target = readTarget(row.path("target"));
            if (target.isEmpty() || !row.path("beforeUrl").isString() || !row.path("document").isString()) {
                return Optional.empty();
            }
            steps.add(new ActedStep(row.path("beforeUrl").asString(), row.path("document").asString(), target.get()));
        }
        Optional<String> opened = tabId(result.path("openedTabId"));
        if (result.has("openedTabId") && (opened.isEmpty() || opened.equals(tab))) {
            return Optional.empty();
        }
        Optional<FileRefusal> refused = Arrays.stream(FileRefusal.values())
            .filter(each -> each.name().toLowerCase(Locale.ROOT).equals(result.path("refused").asString(""))).findFirst();
        if (REFUSED.equals(stopped) != refused.isPresent()) {
            return Optional.empty();
        }
        return Optional.of(new Acted(tab.get(), count, stopped, List.copyOf(steps), opened.orElse(null), readDialogs(result),
            FAILED.equals(stopped) && steps.size() == count + 1 ? readCover(result.path("cover")) : null, refused.orElse(null),
            result.path("moved").asBoolean(false), result.path("loading").asBoolean(false)));
    }


    /** 창에 답한 결과를 읽는다. 답했거나 결과를 모르면 답한 창과 고른 답이 있어야 하고, 고른 답은 보낸 것과 같아야 한다. */
    private static Optional<Answered> readAnswered(JsonNode result, DialogAnswer sent) {
        Optional<String> tab = tabId(result.path("tabId")).filter(sent.tabId()::equals);
        String stopped = result.has("stopped") ? result.path("stopped").asString("") : null;
        if (tab.isEmpty() || result.path("done").asInt(-1) != (stopped == null ? 1 : 0)) {
            return Optional.empty();
        }
        if (TAKEN.equals(stopped)) {
            return Optional.of(new Answered(tab.get(), null, stopped));
        }
        JsonNode accept = result.path("answered").path("accept");
        if (stopped != null && !UNKNOWN.equals(stopped) || !accept.isBoolean() || accept.asBoolean() != sent.accept()) {
            return Optional.empty();
        }
        return readDialog(result.path("answered")).map(dialog -> new Answered(tab.get(), dialog, stopped));
    }


    /** 누르려던 요소를 덮은 요소다. 이 칸을 모르는 앞 이미지이거나 모양이 틀리면 null 이고, 가려진 것을 모르는 실패로 다룬다. */
    private static Cover readCover(JsonNode cover) {
        if (!cover.isObject() || !cover.path("role").isString() || !cover.path("name").isString() || !cover.path("elements").isArray()) {
            return null;
        }
        List<CoverElement> elements = new ArrayList<>();
        for (JsonNode row : cover.path("elements")) {
            String ref = row.path("ref").asString("");
            String kind = row.path("kind").asString("");
            if (elements.size() < MAX_COVER_ELEMENTS && COVER_REF.matcher(ref).matches() && COVER_KINDS.contains(kind)) {
                elements.add(new CoverElement(ref, kind, coverText(row.path("label"))));
            }
        }
        return new Cover(coverText(cover.path("role")), coverText(cover.path("name")),
            List.copyOf(elements));
    }


    private static String coverText(JsonNode node) {
        String text = node.asString("");
        return text.length() > MAX_COVER_TEXT ? text.substring(0, MAX_COVER_TEXT) : text;
    }


    /** 여는 항목 누르기의 답을 읽는다. 눌렀으면 멈춘 까닭이 없고, 누르지 않았으면 까닭이 있어야 한다. 끊은 이동과 닫은 창의 수는 0 이상이다. */
    private static Optional<Entered> readEntered(JsonNode result) {
        Optional<String> tab = tabId(result.path("tabId"));
        Optional<ActTarget> target = readTarget(result.path("target"));
        JsonNode clicked = result.path("clicked");
        JsonNode cut = result.path("cut");
        JsonNode closed = result.path("closed");
        String stopped = result.has("stopped") ? result.path("stopped").asString("") : null;
        if (tab.isEmpty() || target.isEmpty() || !clicked.isBoolean() || !cut.isIntegralNumber() || cut.asInt() < 0 || !closed.isIntegralNumber()
            || closed.asInt() < 0 || !result.path("beforeUrl").isString() || !result.path("document").isString()
            || !result.path("afterUrl").isString()) {
            return Optional.empty();
        }
        if (clicked.asBoolean() ? stopped != null : stopped == null || !ENTRY_STOPPED.contains(stopped)) {
            return Optional.empty();
        }
        return Optional.of(new Entered(tab.get(), clicked.asBoolean(), stopped, cut.asInt(), closed.asInt(), result.path("beforeUrl").asString(),
            result.path("document").asString(), target.get(), result.path("afterUrl").asString()));
    }


    private static Optional<ActTarget> readTarget(JsonNode target) {
        JsonNode state = target.path("state");
        boolean known = state.isBoolean() || state.isString() && ("unknown".equals(state.asString()) || state.asString().isEmpty());
        if (!target.path("ref").isString() || !target.path("kind").isString() || !target.path("label").isString()
            || !target.path("human").isBoolean() || !known) {
            return Optional.empty();
        }
        return Optional.of(new ActTarget(target.path("ref").asString(), target.path("kind").asString(), target.path("label").asString(),
            target.path("human").asBoolean(), state.isBoolean() ? (Object)state.asBoolean() : state.asString(), null));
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


    /** 동작이 만난 창이다. 이 칸을 모르는 앞 이미지의 답에는 없다. 모르는 종류의 창은 버린다. */
    private static PageDialogs readDialogs(JsonNode node) {
        List<PageDialog> closed = new ArrayList<>();
        for (JsonNode each : node.path("dialogs")) {
            if (closed.size() < MAX_CLOSED_DIALOGS) {
                readDialog(each).ifPresent(closed::add);
            }
        }
        return new PageDialogs(readDialog(node.path("dialog")).orElse(null), List.copyOf(closed));
    }


    private static Optional<PageDialog> readDialog(JsonNode dialog) {
        String kind = dialog.path("kind").asString("");
        String message = dialog.path("message").asString("");
        if (!DIALOG_KINDS.contains(kind)) {
            return Optional.empty();
        }
        JsonNode cut = dialog.path("truncated");
        // 잘린 글로는 무엇을 묻는지 다 알 수 없어 번호를 버린다. 이 칸을 모르는 앞 이미지는 상한에서 자르고, 글자 하나가 걸리면 한 칸 앞에서 자른다
        boolean truncated = message.length() > MAX_DIALOG_MESSAGE
            || (cut.isBoolean() ? cut.booleanValue() : message.length() >= MAX_DIALOG_MESSAGE - 1);
        long number = truncated ? 0 : dialog.path("id").asLong(0);
        Optional<String> tab = tabId(dialog.path("tabId")).filter(id -> number > 0);
        return Optional.of(new PageDialog(kind, message.length() > MAX_DIALOG_MESSAGE ? message.substring(0, MAX_DIALOG_MESSAGE) : message,
            tab.isPresent() ? number : null, tab.orElse(null), tab.isPresent() ? text(dialog.path("url")) : null,
            tab.isPresent() && dialog.path("arrived").asBoolean(false)));
    }


    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }


    private static Optional<String> tabId(JsonNode node) {
        return node.isString() && TAB_ID.matcher(node.asString()).matches() ? Optional.of(node.asString()) : Optional.empty();
    }


    /** 이 조작을 시킨 대화를 본문에 넣는다. 서비스가 그 뒤에 받은 파일을 이 대화의 것으로 적는다. 모르면 넣지 않는다. */
    static void by(Target target, Map<String, Object> body) {
        if (target.conversationId() != null) {
            body.put(CONVERSATION, String.valueOf(target.conversationId()));
        }
    }


    /** 읽기와 사진, 조작에 붙이는 판정 목록을 본문에 넣는다. */
    private static void judged(Map<String, Object> body, Rules rules) {
        if (rules.assignedTab() != null) {
            body.put("purchaseAssigned", true);
            if (body.putIfAbsent("tabId", rules.assignedTab()) != null && !rules.assignedTab().equals(body.get("tabId"))) {
                throw new IllegalArgumentException("assigned tab changed");
            }
        }
        body.put("ownedSites", rules.ownedSites());
        body.put("pluginTabs", List.of());
        body.put("excludedTabIds", List.copyOf(rules.excludedTabIds()));
        if (rules.closesAlerts()) {
            body.put("closeAlerts", true);
        }
        body.put("busyRootTabIds", Map.of("relay", List.of(), "login", List.copyOf(rules.busyRootTabIds())));
    }


    private static Map<String, Object> body(Act act, List<Map<String, Object>> steps, Rules rules) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("actId", act.actId());
        body.put("tabId", act.tabId());
        body.put("documentUrl", act.documentUrl());
        body.put("document", act.document());
        body.put("steps", steps);
        judged(body, rules);
        return body;
    }


    /** 단계 하나의 칸이다. 없는 칸은 보내지 않는다. */
    private static Map<String, Object> step(ActStep step) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("action", step.action());
        row.put("target", target(step.target()));
        if (step.text() != null) {
            row.put("text", step.text());
        }
        if (step.option() != null) {
            row.put("option", step.option());
        }
        if (step.href() != null) {
            row.put("href", step.href());
        }
        if (step.free()) {
            row.put("free", true);
        }
        if (step.effect() != null) {
            row.put("effect", step.effect());
        }
        if (step.allowHuman()) {
            row.put("allowHuman", true);
        }
        if (!step.files().isEmpty()) {
            row.put("files", step.files().stream().map(UploadFile::id).toList());
        }
        return row;
    }


    /** 대상 줄의 칸이다. 화면 전체의 요소 줄은 있을 때만 보낸다. */
    private static Map<String, Object> target(ActTarget sent) {
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("ref", sent.ref());
        target.put("kind", sent.kind());
        target.put("label", sent.label());
        target.put("human", sent.human());
        target.put("state", sent.state());
        if (sent.rows() != null) {
            target.put("rows", sent.rows());
        }
        if (sent.clickMatch() != null) {
            target.put("clickMatch", Map.of("key", sent.clickMatch().key(), "names", sent.clickMatch().names()));
        }
        return target;
    }


    private static byte[] json(Map<String, Object> body) {
        return JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
    }
}
