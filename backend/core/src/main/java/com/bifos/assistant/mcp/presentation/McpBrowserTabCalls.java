package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.port.SyntheticBrowser;
import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.mcp.presentation.McpController.ToolHandler;
import jakarta.annotation.PostConstruct;
import com.bifos.assistant.mcp.browser.application.dto.HandedButton;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.browser.application.service.MoneyPressGate;
import com.bifos.assistant.usage.execution.application.ToolPurposes;
import java.util.ArrayList;
import java.util.UUID;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.type.LogicalType;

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
    /** 간편인증 카드 요청이다. 사람이 볼 카드를 띄우므로 먼저 살펴보기 트리에서는 받지 않는다({@link #NAMES} 밖). */
    static final String SIMPLE_AUTH = McpBrowserSimpleAuthRequestTool.NAME;
    /**
     * 먼저 살펴보기 트리에서도 쓰기 설정과 관계없이 받는 도구다. 목록, 읽기, 사진은 화면을 바꾸지 않고, 열기, 닫기, 쓰기가 아닌 누르기는 승인
     * 없이 한다(ADR-20261128 / agent-browser, ADR-20261201 / browser-write-approval). 살펴보기는 꺼진 브라우저를 켜지 않는다.
     */
    static final Set<String> NAMES = checkTreeNames();
    /** 답에 화면 글이 담길 수 있는 도구다. */
    static final Set<String> SCREEN_ANSWERS = Stream.concat(NAMES.stream(), Stream.of(SIMPLE_AUTH, CONNECT, McpPaymentTools.HANDOFF))
        .collect(Collectors.toUnmodifiableSet());
    private static final Pattern REF = Pattern.compile("^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$");
    /** 넘기는 까닭이다. {@code payment} 는 모델이 누르는 순간 돈이 나가는 단추로 판단한 것이다. 서버는 단추 이름으로 다시 판정하지 않는다. */
    static final String HANDOFF_REASON = "handoff_reason";
    /** 넘길 마지막 단추가 구매 단추인지다. 빠지면 인자 오류가 아니라 적어서 다시 부르라고 답한다. 결제 화면과 승인한 구매에서는 없어도 된다. */
    static final String HANDOFF_PURCHASE_BUTTON = "handoff_purchase_button";
    private static final Set<String> HANDOFF_REASONS = Set.of("payment", "other");
    /** 누르기의 결과를 담은 인자다. 모양만 여기서 보고, 있어야 하는지는 {@link McpBrowserTabTools} 가 본다. */
    static final String MONEY = "money";
    private static final Map<String, MoneyPress.Kind> MONEY_KINDS = Map.of("none", MoneyPress.Kind.NONE, "payment", MoneyPress.Kind.PAYMENT,
        "transfer", MoneyPress.Kind.TRANSFER);
    private final McpBrowserTabTools tools;
    private final McpServiceConnectTool connects;
    private final McpBrowserTurnWaitTool turnWait;
    private final McpBrowserLoginNeededTool loginNeeded;
    private final McpBrowserSimpleAuthRequestTool simpleAuth;
    private final ToolPurposes purposes;
    private final McpBrowserTabDefinitions definitions;
    private final SyntheticBrowser synthetic;
    private final LoginBoundary boundary;
    private Map<String, ToolHandler> screenHandlers;


    private static Set<String> checkTreeNames() {
        var names = new HashSet<>(BrowserScreenTools.NAMES);
        names.add(TURN_WAIT);
        names.add(LOGIN_NEEDED);
        return Set.copyOf(names);
    }


    @PostConstruct
    void registerScreenHandlers() {
        var handlers = new HashMap<>(Map.<String, ToolHandler>of(
            READ, this::read, SCREENSHOT, this::screenshot, OPEN, this::open, CLICK, this::click, ACT, this::act));
        handlers.keySet().retainAll(definitions.leads().keySet());
        screenHandlers = Map.copyOf(handlers);
    }


    /** {@link #SCREEN_ANSWERS} 의 답을 비서에게 주기 전에 경계를 지나게 한다. 도구마다 따로 가리지 않는다. 인자 오류는 그대로다. */
    Map<String, Object> guarded(McpCaller caller, Map<String, Object> body) {
        if (!(body.get("result") instanceof Map<?, ?> result)) {
            return body;
        }
        Map<String, Object> guarded = new LinkedHashMap<>(body);
        Map<String, Object> answer = new LinkedHashMap<>();
        result.forEach((key, value) -> answer.put(String.valueOf(key), value));
        guarded.put("result", boundary.withoutIdentity(caller, answer));
        return guarded;
    }


    ToolHandler screenHandler(String name) {
        return screenHandlers.get(name);
    }


    /**
     * 인자는 선택 {@code message}(문자열)와 선택 {@code url}, {@code account}(문자열, 화면 열기와 같은 길이 상한)이다. null 은 빠진 것과 같다. 문자열이
     * 아니거나, 빈 주소이거나, {@code url} 없이 {@code account} 만 있거나, 다른 인자가 있으면 거절한다(in-chat-login 설계 「PR10 저장한 로그인 먼저」 의
     * 도구 인자, 「로그인 알림 앞의 계정 화면 확인」).
     */
    Map<String, Object> loginNeeded(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments == null || arguments.isNull()) {
            return response(id, loginNeeded.notify(caller, null, null));
        }
        if (!arguments.isObject()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode message = present(arguments.get(McpBrowserLoginNeededTool.MESSAGE));
        JsonNode url = present(arguments.get(McpBrowserLoginNeededTool.URL));
        JsonNode account = present(arguments.get(McpBrowserLoginNeededTool.ACCOUNT));
        boolean onlyKnown = arguments.propertyNames().stream().allMatch(name -> McpBrowserLoginNeededTool.MESSAGE.equals(name)
            || McpBrowserLoginNeededTool.URL.equals(name) || McpBrowserLoginNeededTool.ACCOUNT.equals(name));
        if (!onlyKnown || message != null && !message.isString() || !validUrl(url) || !validUrl(account) || account != null && url == null) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, loginNeeded.notify(caller, message == null ? null : message.asString(), url == null ? null : url.asString().strip(),
            account == null ? null : account.asString().strip()));
    }


    /** 빠졌거나, 빈 글이 아닌 화면 열기 길이 상한 안의 문자열 주소인가. */
    private static boolean validUrl(JsonNode value) {
        return value == null || value.isString() && !value.asString().isBlank() && value.asString().length() <= McpBrowserTabTools.MAX_URL;
    }


    Map<String, Object> simpleAuth(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (McpBrowserSimpleAuthRequestTool.missingApp(arguments)) {
            return response(id, McpBrowserSimpleAuthRequestTool.askApp());
        }
        return McpBrowserSimpleAuthRequestTool.callOf(arguments).map(call -> response(id, simpleAuth.request(caller, call)))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    /** 빠졌거나 null 인 인자는 null 이다. */
    private static JsonNode present(JsonNode node) {
        return node == null || node.isNull() ? null : node;
    }


    Map<String, Object> turnWait(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments != null && !arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, turnWait.await(caller));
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
        return withoutPurpose(caller, arguments).filter(args -> args.isEmpty() || args.size() == 1 && (findable(args.get("find")) || continuable(args.get("text_from"))))
            .map(args -> response(id, isolated(caller) ? synthetic.invoke(caller, List.of(), false)
                : args.isEmpty() ? tools.read(caller)
                    : args.has("find") ? tools.find(caller, args.get("find").asString().strip()) : tools.readOn(caller, args.get("text_from").asString())))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    /** 앞 읽기가 준 다음 위치다. 서비스가 만든 모양이 아니면 받지 않는다. */
    private static boolean continuable(JsonNode place) {
        return place != null && place.isString() && ScreenRead.TextRest.isPlace(place.asString());
    }


    /** 찾을 이름은 비교에만 쓰는 짧은 글이다. */
    private static boolean findable(JsonNode find) {
        return find != null && find.isString() && !find.asString().isBlank() && find.asString().length() <= McpBrowserTabTools.MAX_FIND;
    }


    Map<String, Object> screenshot(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments != null && (!arguments.isObject() || !arguments.isEmpty())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.screenshot(caller));
    }


    Map<String, Object> click(McpCaller caller, JsonNode id, JsonNode given) {
        return withoutPurpose(caller, given).filter(args -> args.size() == 2 && REF.matcher(args.path("ref").asString("")).matches()
            && args.path("purchase_button").isBoolean())
            .map(args -> response(id, isolated(caller)
                ? synthetic.invoke(caller, List.of(PageStep.click(args.path("ref").asString())), false)
                : args.path("purchase_button").asBoolean() ? tools.purchaseClick(caller, args.path("ref").asString())
                    : tools.click(caller, args.path("ref").asString())))
            .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
    }


    Map<String, Object> act(McpCaller caller, JsonNode id, JsonNode given) {
        Optional<JsonNode> rest = withoutPurpose(caller, given);
        if (rest.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode arguments = rest.get();
        if (arguments.path("steps").valueStream().anyMatch(step -> "dialog".equals(step.path("action").asString("")))) {
            // 창에 답하는 단계 하나와 선택 money 만 받는다. 다른 단계나 구매, 넘기기 인자와 섞이면 인자 오류다
            JsonNode effect = arguments.get(MONEY);
            MoneyPress press = effect == null ? null : press(effect).orElse(null);
            boolean alone = arguments.path("steps").size() == 1 && arguments.size() == (effect == null ? 1 : 2) && (effect == null || press != null);
            return DialogStep.read(arguments.path("steps").path(0).toString()).filter(step -> alone && !isolated(caller))
                .map(step -> response(id, tools.answerDialog(caller, step.dialog(), step.accept(), step.text(), press)))
                .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
        }
        JsonNode handoff = arguments.get("handoff_required");
        JsonNode reason = arguments.get(HANDOFF_REASON);
        JsonNode handedPurchase = arguments.get(HANDOFF_PURCHASE_BUTTON);
        JsonNode purchase = arguments.get("purchase");
        JsonNode submission = arguments.get("submission");
        // 결제로 넘길 때만 받는 주문서 요약이다.
        JsonNode sheet = arguments.get("order");
        Optional<Optional<PaymentHandoffs.Order>> order = McpPaymentCalls.orderOf(sheet);
        Optional<List<PageStep>> steps = steps(arguments.get("steps"));
        JsonNode money = arguments.get(MONEY);
        MoneyPress press = money == null ? null : press(money).orElse(null);
        if (steps.isEmpty() || money != null && press == null || order.isEmpty() || handoff != null && !handoff.isBoolean() || purchase != null && !purchase.isBoolean()
            || reason != null && (!reason.isString() || !HANDOFF_REASONS.contains(reason.asString()))
            || arguments.size() != 1 + (handoff == null ? 0 : 1) + (reason == null ? 0 : 1) + (purchase == null ? 0 : 1)
                + (submission == null ? 0 : 1) + (sheet == null ? 0 : 1) + (money == null ? 0 : 1) + (handedPurchase == null ? 0 : 1)
            || handedPurchase != null && !handedPurchase.isBoolean()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        boolean stop = handoff != null && handoff.asBoolean();
        if ((reason != null || handedPurchase != null) && !stop) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        // 모델이 누르는 순간 돈이 나가는 단추로 판단해 넘겼다. 넘긴 카드를 결제 묶음으로 만든다
        boolean payment = reason != null && "payment".equals(reason.asString());
        // 결제 묶음으로 넘길 것이면 넘기는 까닭을 적지 않았어도 주문 요약을 받는다. 결제 쪽 거절이 주문 요약을 더해 다시 넘기라고 안내한다
        if (sheet != null && !payment && !MoneyPressGate.handsMoney(steps.get(), stop, press)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        if (submission != null) {
            if (stop || purchase == null || !purchase.asBoolean()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            return order(submission, steps.get()).map(observed -> response(id, isolated(caller)
                ? synthetic.submit(caller, steps.get().getFirst(), observed) : tools.submit(caller, steps.get(), observed, press)))
                .orElseGet(() -> invalidParams(id, INVALID_ARGUMENTS));
        }
        if (purchase != null && purchase.asBoolean() && !isolated(caller)) {
            return stop ? invalidParams(id, INVALID_ARGUMENTS) : response(id, tools.purchase(caller, steps.get(), press));
        }
        return response(id, isolated(caller) ? synthetic.invoke(caller, steps.get(), stop)
            : tools.act(caller, steps.get(), stop ? new HandedButton(payment, handedPurchase == null ? null : handedPurchase.asBoolean()) : null,
                order.get().orElse(null), press));
    }


    /** 창에 답하는 단계다. 적힌 타입 그대로만 받고 모르는 칸이 있으면 받지 않는다. */
    private record DialogStep(String action, Long dialog, Boolean accept, String text) {


        private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, text -> Stream.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean)
                .forEach(shape -> text.setCoercion(shape, CoercionAction.Fail)))
            .build();

        /** 번호와 고른 답이 없거나 맞지 않으면 빈 값이다. 글은 확인으로 답할 때만 받는다. */
        static Optional<DialogStep> read(String json) {
            try {
                return Optional.of(JSON.readValue(json, DialogStep.class)).filter(DialogStep::valid);
            } catch (JacksonException ex) {
                return Optional.empty();
            }
        }


        private boolean valid() {
            return dialog != null && dialog > 0 && accept != null
                && (text == null || accept && !text.isEmpty() && text.length() <= McpBrowserTabTools.MAX_DIALOG);
        }
    }


    /** 누르기의 결과다. 세 칸이 모두 정한 모양이 아니면 빈 값이고 인자 오류다. */
    static Optional<MoneyPress> press(JsonNode raw) {
        JsonNode effect = raw.path("effect");
        MoneyPress.Kind kind = MONEY_KINDS.get(raw.path("kind").asString(""));
        if (!raw.isObject() || raw.size() != 3 || kind == null || !raw.path("kind").isString() || !raw.path("purchase_button").isBoolean()
            || !effect.isString() || effect.asString().isBlank()
            || effect.asString().codePointCount(0, effect.asString().length()) > McpBrowserTabTools.MAX_EFFECT) {
            return Optional.empty();
        }
        return Optional.of(new MoneyPress(kind, raw.path("purchase_button").booleanValue(), effect.asString()));
    }


    static Optional<Order> order(JsonNode raw, List<PageStep> steps) {
        if (steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK || !raw.isObject()
            || !Set.of("offerId", "revision", "product", "store", "options", "matchedOptions", "quantity", "pointsKrw", "card", "destination", "orderTotalKrw",
                "chargeKrw", "humanConfirms").containsAll(raw.propertyNames())
            || !raw.path("options").isArray() || !raw.path("matchedOptions").isArray()
            || raw.has("humanConfirms") && !raw.path("humanConfirms").isBoolean()) {
            return Optional.empty();
        }
        try {
            List<String> options = new ArrayList<>();
            for (var option : raw.path("options")) {
                options.add(label(option));
            }
            List<String> matchedOptions = new ArrayList<>();
            for (var option : raw.path("matchedOptions")) {
                matchedOptions.add(label(option));
            }
            return Optional.of(new Order(UUID.fromString(label(raw.path("offerId"))), number(raw, "revision"), label(raw.path("product")),
                label(raw.path("store")), options, matchedOptions, Math.toIntExact(number(raw, "quantity")), number(raw, "pointsKrw"),
                raw.has("card") ? label(raw.get("card")) : null, raw.has("destination") ? label(raw.get("destination")) : null,
                number(raw, "orderTotalKrw"), number(raw, "chargeKrw"), raw.has("humanConfirms") ? raw.path("humanConfirms").booleanValue() : null));
        } catch (IllegalArgumentException | ArithmeticException ex) {
            return Optional.empty();
        }
    }


    private static String label(JsonNode value) {
        if (!value.isString() || value.stringValue().isBlank() || value.stringValue().length() > 420) {
            throw new IllegalArgumentException("invalid order label");
        }
        return value.stringValue();
    }


    private static long number(JsonNode raw, String key) {
        var value = raw.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new IllegalArgumentException("invalid order amount");
        }
        return value.longValue();
    }


    private static boolean isolated(McpCaller caller) {
        return RunSession.synthetic(caller.originExecution().hermesSessionId());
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
     * 고르기만 {@code option} 을 받고 누르기는 둘 다 받지 않는다. 창에 답하는 단계는 {@link DialogStep} 가 받는다.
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
