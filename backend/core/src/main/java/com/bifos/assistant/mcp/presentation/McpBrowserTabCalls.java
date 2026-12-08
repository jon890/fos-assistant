package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.browser.application.McpBrowserWorkTabs;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.usage.execution.application.ToolPurposes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 「내 브라우저」 탭 도구의 인자 모양을 확인하고 {@link McpBrowserTabTools} 로 넘긴다. 스키마를 벗어난 인자는 다른 도구처럼 JSON-RPC 인자
 * 오류다. 값의 뜻(목록에 있는 탭인지, 공개 웹 주소인지)은 도구 결과의 실패로 답한다.
 *
 * <p>열기, 읽기, 누르기, 조작은 선택 인자 {@code purpose} 를 받는다. 다른 인자를 확인하기 전에 떼어 그 호출의 조작 목적으로 {@link ToolPurposes} 에
 * 맡기고, 그 도구의 끝 사건 줄에 적힌다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 */
@Component
@RequiredArgsConstructor
public class McpBrowserTabCalls {
    static final String TABS = McpBrowserTabTools.TABS;
    static final String CLOSE = McpBrowserTabTools.CLOSE;
    static final String OPEN = McpBrowserTabTools.OPEN;
    static final String READ = McpBrowserTabTools.READ;
    static final String ACT = McpBrowserTabTools.ACT;
    static final String SCREENSHOT = McpBrowserTabTools.SCREENSHOT;
    static final String CLICK = McpBrowserTabTools.CLICK;
    /** 대화에서 부탁한 사이트 연결이다. 사람이 볼 카드를 띄우므로 먼저 살펴보기 트리에서는 받지 않는다({@link #NAMES} 밖). */
    static final String CONNECT = McpServiceConnectTool.NAME;
    /** 브라우저 차례를 기다린다. 화면을 다루지 않으므로 먼저 살펴보기 트리에서도 받는다. */
    static final String TURN_WAIT = McpBrowserTurnWaitTool.NAME;
    /**
     * 비서가 로그인이 필요하다고 알린다. 카드를 띄우지만 먼저 살펴보기 트리에서도 받는다. 지운 옛 로그인 신호가 그 트리의 읽기에서도 카드를 냈으므로 그 동작을 줄이지
     * 않는다(in-chat-login 설계 「PR9 비서의 로그인 알림」).
     */
    static final String LOGIN_NEEDED = McpBrowserLoginNeededTool.NAME;
    /**
     * 먼저 살펴보기 트리에서도 쓰기 설정과 관계없이 받는 도구다. 목록, 읽기, 사진은 화면을 바꾸지 않고, 열기, 닫기, 쓰기가 아닌 누르기는 승인
     * 없이 한다(ADR-20261128 / agent-browser, ADR-20261201 / browser-write-approval). 살펴보기는 꺼진 브라우저를 켜지 않는다.
     */
    static final String KEEP = McpBrowserWorkTabs.KEEP;
    static final Set<String> NAMES = Set.of(TABS, READ, CLOSE, OPEN, ACT, SCREENSHOT, CLICK, TURN_WAIT, LOGIN_NEEDED, KEEP);
    private static final Pattern REF = Pattern.compile("^e[1-9][0-9]{0,3}$");
    private static final int MAX_TAB_ID = 64;
    private final McpBrowserTabTools tools;
    private final McpServiceConnectTool connects;
    private final McpBrowserTurnWaitTool turnWait;
    private final McpBrowserLoginNeededTool loginNeeded;
    private final ToolPurposes purposes;
    private final McpBrowserWorkTabs workTabs;


    Map<String, Object> tabs(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments != null && !arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.list(caller));
    }


    Map<String, Object> loginNeeded(McpCaller caller, JsonNode id, JsonNode arguments) {
        return McpBrowserLoginNeededTool.tabOf(arguments).map(tab -> response(id, loginNeeded.notify(caller, tab)))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> turnWait(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments != null && !arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, turnWait.await(caller));
    }


    Map<String, Object> close(McpCaller caller, JsonNode id, JsonNode arguments) {
        return tabIds(arguments).map(ids -> response(id, tools.close(caller, ids))).orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> open(McpCaller caller, JsonNode id, JsonNode arguments) {
        return withoutPurpose(caller, arguments).flatMap(McpBrowserTabCalls::url).map(url -> response(id, tools.open(caller, url)))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> connect(McpCaller caller, JsonNode id, JsonNode arguments) {
        return Optional.ofNullable(arguments).flatMap(McpServiceConnectTool::requestOf)
            .map(request -> response(id, connects.connect(caller, request))).orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> read(McpCaller caller, JsonNode id, JsonNode arguments) {
        return withoutPurpose(caller, arguments).flatMap(McpBrowserTabCalls::tabId).map(tab -> response(id, tools.read(caller, tab)))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> keep(McpCaller caller, JsonNode id, JsonNode arguments) {
        return tabId(arguments).map(tab -> response(id, workTabs.keep(caller, tab))).orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> screenshot(McpCaller caller, JsonNode id, JsonNode arguments) {
        return tabId(arguments).map(tab -> response(id, tools.screenshot(caller, tab))).orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> click(McpCaller caller, JsonNode id, JsonNode given) {
        Optional<JsonNode> rest = withoutPurpose(caller, given);
        if (rest.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode arguments = rest.get();
        JsonNode tabValue = arguments.get("tab_id");
        String ref = arguments.path("ref").asString("");
        if (arguments.size() != 2 || tabValue == null || !tabValue.isString() || tabValue.asString().isBlank()
            || tabValue.asString().length() > MAX_TAB_ID || !REF.matcher(ref).matches()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.click(caller, tabValue.asString().strip(), ref));
    }


    Map<String, Object> act(McpCaller caller, JsonNode id, JsonNode given) {
        Optional<JsonNode> rest = withoutPurpose(caller, given);
        if (rest.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode arguments = rest.get();
        JsonNode tabValue = arguments.get("tab_id");
        JsonNode handoff = arguments.get("handoff_required");
        boolean validFields = handoff == null ? arguments.size() == 2 : arguments.size() == 3 && handoff.isBoolean();
        Optional<String> tab = validFields && tabValue != null && tabValue.isString() && !tabValue.asString().isBlank()
            && tabValue.asString().length() <= MAX_TAB_ID ? Optional.of(tabValue.asString().strip()) : Optional.empty();
        Optional<List<PageStep>> steps = steps(arguments.get("steps"));
        if (tab.isEmpty() || steps.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.act(caller, tab.get(), steps.get(), handoff != null && handoff.asBoolean()));
    }


    /**
     * 선택 인자 {@code purpose} 를 떼어 나머지 인자를 돌려준다. 있으면 그 호출의 조작 목적으로 맡긴다. 인자가 객체가 아니거나 {@code purpose} 가 글이
     * 아니거나 {@link McpBrowserTabTools#MAX_PURPOSE} 자(코드 포인트, 스키마의 maxLength 와 같은 단위)를 넘으면 빈 값이고 인자 오류다.
     */
    private Optional<JsonNode> withoutPurpose(McpCaller caller, JsonNode arguments) {
        if (!(arguments instanceof ObjectNode object)) {
            return Optional.empty();
        }
        JsonNode purpose = object.get(McpBrowserTabTools.PURPOSE);
        if (purpose == null) {
            return Optional.of(object);
        }
        if (!purpose.isString() || purpose.asString().isEmpty()
            || purpose.asString().codePointCount(0, purpose.asString().length()) > McpBrowserTabTools.MAX_PURPOSE) {
            return Optional.empty();
        }
        ObjectNode rest = object.deepCopy();
        rest.remove(McpBrowserTabTools.PURPOSE);
        purposes.record(caller.executionId(), caller.context() == null ? null : caller.context().toolCallId(), purpose.asString());
        return Optional.of(rest);
    }


    /**
     * {@code steps} 는 1개에서 {@link McpBrowserTabTools#MAX_STEPS} 개의 {@code {ref, action, text?, option?}} 다. 글자 넣기만 {@code text} 를,
     * 고르기만 {@code option} 을 받고 누르기는 둘 다 받지 않는다.
     */
    static Optional<List<PageStep>> steps(JsonNode value) {
        if (value == null || !value.isArray() || value.isEmpty() || value.size() > McpBrowserTabTools.MAX_STEPS) {
            return Optional.empty();
        }
        List<PageStep> steps = new ArrayList<>();
        for (JsonNode item : value) {
            String ref = item.path("ref").asString("");
            String action = item.path("action").asString("");
            JsonNode text = item.get("text");
            if (!item.isObject() || !REF.matcher(ref).matches()) {
                return Optional.empty();
            }
            if ("click".equals(action) && item.size() == 2) {
                steps.add(PageStep.click(ref));
            } else if ("type".equals(action) && item.size() == 3 && text != null && text.isString() && !text.asString().isEmpty()
                && text.asString().length() <= McpBrowserTabTools.MAX_TEXT) {
                steps.add(PageStep.type(ref, text.asString()));
            } else if ("select".equals(action) && item.size() == 3 && item.path("option").isString() && !item.path("option").asString().isEmpty()
                && item.path("option").asString().length() <= McpBrowserTabTools.MAX_OPTION) {
                steps.add(PageStep.select(ref, item.path("option").asString()));
            } else {
                return Optional.empty();
            }
        }
        return Optional.of(List.copyOf(steps));
    }


    /** {@code tab_id} 는 {@value #MAX_TAB_ID} 자까지의 비지 않은 글 하나다. */
    static Optional<String> tabId(JsonNode arguments) {
        JsonNode value = arguments.get("tab_id");
        if (arguments.size() != 1 || value == null || !value.isString() || value.asString().isBlank()
            || value.asString().length() > MAX_TAB_ID) {
            return Optional.empty();
        }
        return Optional.of(value.asString().strip());
    }


    /** {@code tab_ids} 는 1개에서 {@link McpBrowserTabTools#MAX_CLOSE} 개의 비지 않은 글이다. 다른 키가 있으면 빈 값이다. */
    static Optional<List<String>> tabIds(JsonNode arguments) {
        JsonNode value = arguments.get("tab_ids");
        if (arguments.size() != 1 || value == null || !value.isArray() || value.isEmpty() || value.size() > McpBrowserTabTools.MAX_CLOSE) {
            return Optional.empty();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode item : value) {
            if (!item.isString() || item.asString().isBlank() || item.asString().length() > MAX_TAB_ID) {
                return Optional.empty();
            }
            ids.add(item.asString().strip());
        }
        return Optional.of(List.copyOf(ids));
    }


    /** {@code url} 은 {@link McpBrowserTabTools#MAX_URL} 자까지의 비지 않은 글 하나다. */
    static Optional<String> url(JsonNode arguments) {
        JsonNode value = arguments.get("url");
        if (arguments.size() != 1 || value == null || !value.isString()) {
            return Optional.empty();
        }
        String url = value.asString().strip();
        return url.isEmpty() || url.length() > McpBrowserTabTools.MAX_URL ? Optional.empty() : Optional.of(url);
    }
}
