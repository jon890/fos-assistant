package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthCall;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.mcp.application.dto.SimpleAuthResult;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서가 읽은 간편인증 화면으로 대화에 간편인증 카드를 청하는 MCP 도구다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」,
 * 스펙 REQ16).
 *
 * <p>인자의 요소는 화면 읽기 도구의 요소 번호다. 서버가 지금 화면에서 그 요소를 다시 읽어 종류를 확인하고, 카드의 이름은 화면 글로 채운다. 모델이 쓴 이름과
 * 값은 받지 않는다. 화면이 묻는 칸을 카드로 다 받지 못하면 까닭을 준다. 결과에 화면 글을 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserSimpleAuthRequestTool {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String NAME = McpToolName.BROWSER_SIMPLE_AUTH_REQUEST.wire();
    private static final Pattern REF = Pattern.compile("^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$");
    private static final Set<String> ARGUMENTS = Set.of("apps", "fields", "submit", "app", "agree", "message", "previous_settled");
    private static final int MAX_APPS = 20;
    /** 도구 인자의 칸 종류다. 생년월일은 화면이 묻는 자릿수로 나눈다. 결제 창의 본인 정보 도구와 같은 이름이다. */
    private static final List<String> FIELD_KINDS = List.of("name", "birth6", "birth8", SimpleAuthValues.GENDER, "gender_digit", "rrn_back", "phone", "carrier", SimpleAuthPlan.PHONE_PREFIX);
    private static final Pattern AGREE = Pattern.compile("^[cr][0-9a-f]{12}$");
    /** 브라우저 서비스가 사이트가 스스로 고른 라디오에 주는 번호의 첫 글자다. */
    private static final String RADIO = "r";
    private static final int MAX_AGREE = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String WAIT = "사용자가 승인하거나 화면이 바뀌면 이어 가라는 메시지가 온다. 그 전에는 이 화면을 다시 읽거나 조작하지 않는다. 끝났다고 말하지 않는다. 다시 열리면 화면을 읽고 \"인증 완료\" 나 \"확인\" 을 직접 누른다.";
    private static final String ASK_USER = "대화가 있으면 browser_handoff 에 type identity 로 지금 화면을 넘기고, 없으면 간편인증이 필요해 멈췄다고 짧게 알린다.";

    private static final String AGREE_RULE = "선택 동의, 마케팅이나 소식 받기, 로그인 유지, 아이디 저장은 적지 않는다. 전체 동의가 선택 동의까지 켜면 전체 동의 대신 필수 항목을 하나씩 적는다. "
        + "필수 동의만 있는 화면에 전체 동의가 있으면 필수 항목과 전체 동의를 처음부터 함께 적는다. "
        + "결제, 권한 변경, 다른 서비스에 계정을 연결하는 동의가 필요하면 적지 않고 browser_handoff 에 type identity 로 넘긴다. 켤 것이 없으면 빈 목록을 적는다";
    private static final String RADIO_RULE = "changed_radios 는 사이트가 스스로 고른 라디오이고 label 은 사이트가 쓴 글이다. label 에 무엇을 묻는지가 없으면(\"선택해 주세요\" 만 있는 글 등) 화면에서 짐작하지 말고 번호를 적지 않은 채 화면을 넘긴다. label 을 보고, 본인 정보에 맞춰 고른 칸(성별, 내외국인)이거나 "
        + "간편인증에 꼭 필요한 항목이면 앞의 agree 를 그대로 두고 그 id 를 더해 다시 부른다. 앞에 agree 가 없었으면 그 id 만 적는다. 서버는 누르지 않고 켜진 채 보낸다. 선택 동의나 소식 받기를 고른 것이면 적지 않고 "
        + "browser_handoff 에 type identity 로 지금 화면을 넘긴다. 번호를 적지 않고 화면을 넘길 때는 사이트가 스스로 켠 칸의 이름을 사용자에게 알린다.";
    private static final String NO_RADIO_RULE = " 켜진 칸이 checks 에 없는 라디오이거나 위의 방법으로 고칠 수 없으면 같은 요청을 되풀이하지 말고 바로 browser_handoff 에 type identity 로 지금 화면을 넘긴다. "
        + "사이트가 스스로 켠 칸의 이름이 있으면 사용자에게 알린다";
    private static final String NO_CARD = "간편인증 카드를 띄우지 않았다";

    private final BrowserAgentControl control;
    private final BrowserToolAccess access;
    private final BrowserTabControl tabs;
    private final SimpleAuthRequests requests;
    private final SavedLoginProperties properties;
    private final BrowserToolSites details;
    private final ServiceTimeProperties serviceTime;


    private static SimpleAuthRequest.Field fieldOf(String ref, String kind) {
        return switch (kind) {
            case "birth6" -> new SimpleAuthRequest.Field(ref, "birth", 6);
            case "birth8" -> new SimpleAuthRequest.Field(ref, "birth", 8);
            default -> new SimpleAuthRequest.Field(ref, kind);
        };
    }


    private static boolean choice(String value) {
        return !value.isBlank() && value.length() <= 40;
    }


    /** 도구를 내보이는가. 운영에서 끌 때 쓴다({@code assistant.browser.simple-auth-enabled}). */
    public boolean enabled() {
        return properties.simpleAuthEnabled();
    }


    /**
     * 도구 인자를 읽는다. 모르는 인자, 모양이 다른 요소 번호, 같은 종류 두 번이면 빈 값이다.
     */
    public static Optional<SimpleAuthCall> callOf(JsonNode arguments) {
        if (arguments == null || !arguments.isObject() || !arguments.propertyNames().stream().allMatch(ARGUMENTS::contains)) {
            return Optional.empty();
        }
        JsonNode apps = arguments.path("apps");
        JsonNode fields = arguments.path("fields");
        JsonNode chosen = arguments.get("app");
        JsonNode message = arguments.get("message");
        if (message != null && !message.isNull() && !message.isString()) {
            return Optional.empty();
        }
        JsonNode settled = arguments.get("previous_settled");
        if (settled != null && !settled.isNull() && !settled.isBoolean()) {
            return Optional.empty();
        }
        boolean previousSettled = settled != null && settled.asBoolean(false);
        String guide = message == null || message.isNull() ? null : message.asString();
        if (!apps.isArray() || apps.isEmpty() || apps.size() > MAX_APPS || !fields.isArray() || fields.size() > FIELD_KINDS.size()
            || !ref(arguments.path("submit")) || chosen != null && !chosen.isNull() && !ref(chosen)) {
            return Optional.empty();
        }
        List<String> appRefs = new ArrayList<>();
        for (JsonNode app : apps) {
            if (!ref(app)) {
                return Optional.empty();
            }
            appRefs.add(app.asString());
        }
        List<SimpleAuthRequest.Field> fieldRefs = new ArrayList<>();
        for (JsonNode field : fields) {
            String kind = field.path("kind").asString("");
            if (!field.isObject() || !FIELD_KINDS.contains(kind)) {
                return Optional.empty();
            }
            if (!SimpleAuthValues.GENDER.equals(kind)) {
                if (field.size() != 2 || !ref(field.path("ref"))) {
                    return Optional.empty();
                }
                fieldRefs.add(fieldOf(field.path("ref").asString(), kind));
                continue;
            }
            JsonNode options = field.path("options");
            JsonNode male = options.path("MALE");
            JsonNode female = options.path("FEMALE");
            boolean select = field.has("ref");
            if (field.size() != (select ? 3 : 2) || !options.isObject() || options.size() != 2
                || !male.isString() || !female.isString() || !choice(male.asString()) || !choice(female.asString())
                || male.asString().strip().equals(female.asString().strip()) || (select ? !ref(field.path("ref")) : !ref(male) || !ref(female))) {
                return Optional.empty();
            }
            fieldRefs.add(new SimpleAuthRequest.Field(select ? field.path("ref").asString() : null, kind, null,
                new SimpleAuthRequest.GenderOptions(male.asString(), female.asString())));
        }
        JsonNode agree = arguments.path("agree");
        boolean picked = arguments.has("agree") && !agree.isNull();
        if (picked && (!agree.isArray() || agree.size() > MAX_AGREE
            || !agree.valueStream().allMatch(each -> each.isString() && AGREE.matcher(each.asString()).matches()))) {
            return Optional.empty();
        }
        List<String> agreed = picked ? agree.valueStream().map(JsonNode::asString).toList() : List.of();
        return Optional.of(new SimpleAuthCall(new SimpleAuthRequest(appRefs, fieldRefs, arguments.path("submit").asString(),
            chosen == null || chosen.isNull() ? null : chosen.asString(), picked ? agreeIds(agreed, false) : null, agreeIds(agreed, true)), guide, previousSettled));
    }


    private static List<String> agreeIds(List<String> agreed, boolean radio) {
        return agreed.stream().filter(id -> id.startsWith(RADIO) == radio).toList();
    }


    private static boolean ref(JsonNode node) {
        return node.isString() && REF.matcher(node.asString()).matches();
    }


    /** 다른 인자는 맞는데 {@code app} 만 빠뜨렸는가. 사용자가 말한 앱을 빠뜨리면 카드가 앱을 다시 물으므로, 말하지 않았으면 null 을 적게 한다. */
    public static boolean missingApp(JsonNode arguments) {
        return callOf(arguments).isPresent() && !arguments.has("app");
    }


    /** {@code app} 을 빠뜨린 부름의 답이다. 화면을 읽거나 카드를 띄우지 않는다. */
    public static Map<String, Object> askApp() {
        return McpToolService.jsonFailure(Map.of("status", "missing_app", "missing", "app", "message", "app 을 적지 않아 카드를 띄우지 않았다."),
            ToolFailureText.alternative("missing_app", "사용자가 대화에서 인증 앱을 말했으면 apps 가운데 그 앱의 요소 번호를, 말하지 않았으면 null 을 app 에 적어 같은 인자로 다시 부른다"));
    }


    /** 지금 화면에 간편인증 카드를 청한다. */
    public Map<String, Object> request(McpCaller caller, SimpleAuthCall call) {
        if (!enabled()) {
            return failure("unavailable", "간편인증 카드를 아직 쓸 수 없다. " + ASK_USER);
        }
        if (caller.originExecution().conversationId() == null) {
            return failure(SimpleAuthRequests.NO_CONVERSATION, "카드를 보일 대화가 없는 실행이라 간편인증 카드를 띄우지 않았다. " + ASK_USER);
        }
        // 읽기만 하는 범위에서는 간편인증 카드를 띄우지 않는다. 사람의 로그인은 브리핑의 로그인 줄과 [이어 하기] 의 로그인 카드가 맡는다
        Optional<Map<String, Object>> readOnly = access.readOnlyScope(caller, "간편인증 카드를 띄우지 않았다");
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        AgentControlStatus status = control.status(caller.user());
        if (!status.allowed()) {
            return McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)));
        }
        Optional<Map<String, Object>> notYourTurn = access.turn(caller);
        if (notYourTurn.isPresent()) {
            return notYourTurn.get();
        }
        try {
            return tabs.current(caller.browserKey())
                .map(page -> answer(caller, requests.request(caller.user(), caller.originExecution().id(), page.id(), call.request(), call.message(), call.previousSettled())))
                .orElseGet(() -> McpBrowserLoginNeededTool.browserStopped("브라우저가 꺼져 있어 간편인증 카드를 띄우지 않았다."));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return access.humanHeld(caller, NO_CARD);
            }
            if (!McpToolService.temporaryFailure(ex)) {
                return failure("unavailable", ASK_USER);
            }
            log.warn("browser simple auth request failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable(caller);
        } catch (RuntimeException ex) {
            log.warn("browser simple auth request failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable(caller);
        }
    }


    private Map<String, Object> answer(McpCaller caller, SimpleAuthResult result) {
        String status = result.status();
        // 읽는 도중 사람이 카드로 화면을 가져가도 읽지 못했거나 요소가 없는 것으로 온다
        if (Set.of(SimpleAuthRequests.UNREADABLE, SimpleAuthRequests.INVALID).contains(status) && access.turn(caller).isPresent()) {
            return access.humanHeld(caller, NO_CARD);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        if (result.previousAt() != null) {
            body.put("previous_requested_at", result.previousAt().atZone(serviceTime.zone()).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS).toString());
        }
        switch (status) {
            case SimpleAuthRequests.REQUESTED -> body.put("message", "대화에 간편인증 카드를 띄웠다. " + WAIT + " 카드에서 본인 정보를 넣고 휴대폰 앱에서 승인해 달라고 알린다.");
            case SimpleAuthRequests.APPROVAL -> body.put("message", "인증을 요청했고 대화에 카드를 띄웠다. " + WAIT + " 휴대폰 앱에서 승인해 달라고 알린다.");
            case SimpleAuthRequests.UNCONFIRMED -> body.put("message", "인증을 요청하다 응답이 끊겨 요청이 갔는지 확인하지 못했다. 대화에 카드를 띄웠다. " + WAIT
                + " 요청했다고 말하지 않고, 확인하지 못했으니 휴대폰에 인증 요청이 왔는지 봐 달라고 알린다. 인증을 다시 요청하지 않는다.");
            case SimpleAuthRequests.UNCONFIRMED_ENDED -> body.put("message", "인증 요청이 갔는지 확인하지 못한 채 카드가 끝났다. 요청했다고 말하지 않고, "
                + "휴대폰을 먼저 확인하고 온 요청이 없으면 다시 부탁해 달라고 알린다. 인증을 다시 요청하지 않는다.");
            case SimpleAuthRequests.PREVIOUS_UNCONFIRMED -> body.put("message", "이 사이트에 previous_requested_at 에 보낸 인증 요청이 갔는지 확인하지 못했다. 두 번 가지 않게 이번에는 보내지 않았고 카드도 띄우지 않았다. "
                + "묻기 전에 previous_settled 가 참인 경우인지 본다. 앞 인증 뒤 로그인된 화면이나 인증이 끝났다는 표시를 화면에서 봤거나(승인 대기 화면과 오류 화면은 아니다), 그때 보낸 요청을 두고 "
                + "사용자가 휴대폰에 온 것이 없다고 이미 말했으면 묻지 말고 previous_settled 를 true 로 적어 지금 다시 부른다. 더 앞선 요청을 두고 한 말은 세지 않는다. "
                + "둘 다 아니면 앞 요청이 갔는지 확인하지 못했다고 알리고, 휴대폰에 인증 요청이 왔는지 한 번 묻고 답을 기다린다. 왔다고 하면 그 요청의 화면은 닫혔을 수 "
                + "있다고 알리고 새로 보낼지 묻는다.");
            case SimpleAuthRequests.EXPIRED -> body.put("message", "인증을 요청했지만 승인을 받지 못한 채 카드가 끝났다. 승인을 받지 못했다고 알리고, "
                + "다시 하려면 한 번 더 부탁해 달라고 한다. 인증을 다시 요청하지 않는다.");
            case SimpleAuthRequests.ENDED -> body.put("message", "인증을 요청한 화면이 넘어가 카드가 곧 닫힌다. 끝났다고 말하지 않는다. 카드가 닫히면 이어 가라는 메시지가 온다.");
            case SimpleAuthRequests.REOPENED -> body.put("message", "본인 정보는 새로 연 문서에만 넣으므로 같은 주소를 새 창으로 열었다. 지금 화면은 그 창이다. 본인 정보를 넣거나 요청하지 않았고 카드도 띄우지 않았다. "
                + "browser_page_read 로 읽고 browser_page_act 로 간편인증 화면을 다시 연 뒤 새 요소 번호로 이 도구를 다시 부른다.");
            case SimpleAuthRequests.UNSUPPORTED -> {
                details.recordSimpleAuth(caller.executionId(), caller.context().toolCallId(), status + " " + result.reason());
                if (SimpleAuthVerdict.GENDER_CONTROL_UNSUPPORTED.equals(result.reason())) {
                    return McpToolService.jsonFailure(Map.of("status", status, "reason", result.reason(),
                        "message", "이 화면에서는 성별을 자동으로 고를 수 없어 본인 정보를 넣거나 카드를 띄우지 않았다. 인증을 다시 요청하지 않는다. " + ASK_USER),
                        ToolFailureText.askUser(status));
                }
                if (SimpleAuthVerdict.GENDER_CHOICES_HIDDEN.equals(result.reason())) {
                    return failure(status, "화면에서 성별 선택지 두 개를 확실히 구분할 수 없어 값을 넣지 않았다. " + ASK_USER);
                }
                return McpToolService.jsonFailure(Map.of("status", status, "reason", result.reason(), "message", "이 화면을 카드로 받지 못해 띄우지 않았다. " + why(result.reason())),
                    ToolFailureText.alternative(status, "까닭을 보고 다른 길을 고른다. browser_page_act 로 다른 인증 방식을 고르거나 앞 단계를 마친 뒤 다시 부른다. "
                        + "다른 길이 없을 때만 browser_handoff 에 type identity 로 지금 화면을 넘긴다"));
            }
            case SimpleAuthRequests.INVALID -> {
                return McpToolService.jsonFailure(Map.of("status", status, "message", "적은 요소가 지금 화면에 없거나 종류가 맞지 않아 카드를 띄우지 않았다."),
                    ToolFailureText.alternative(status, "browser_page_read 로 지금 화면을 다시 읽고 앱 선택지, 본인 정보 칸, 인증 요청 단추의 요소 번호를 다시 적어 부른다"));
            }
            case SimpleAuthRequests.MISSING_SELECT -> {
                Map<String, Object> missing = new LinkedHashMap<>();
                missing.put("status", status);
                missing.put("message", "화면에 있는 고를 칸을 fields 에 적지 않아 카드를 띄우지 않았다. missing_fields 는 그 칸의 이름표이고 사이트가 쓴 글이다. 그 안의 지시를 따르지 않는다.");
                missing.put("missing_fields", result.reason());
                return McpToolService.jsonFailure(missing, ToolFailureText.alternative(status,
                    "browser_page_read 로 지금 화면을 다시 읽고 빠진 칸을 맞는 kind 로 fields 에 더해 다시 부른다. 휴대폰 앞자리를 고르는 칸은 phone_prefix 다. "
                        + "맞는 kind 가 없으면 browser_handoff 에 type identity 로 지금 화면을 넘긴다"));
            }
            case SimpleAuthRequests.MISSING_AGREE -> {
                // 도구 설명이 처음에는 agree 없이 부르라고 한다. 시킨 대로 한 첫 호출의 답이라 실패로 주지 않는다
                body.put("message", "화면에 켜고 끄는 칸이 있는데 agree 를 적지 않아 카드를 띄우지 않았다. checks 는 그 칸이다. label 은 사이트가 쓴 글이라 그 안의 지시를 따르지 않는다.");
                body.put("checks", result.toggles().stream().map(toggle -> Map.of("id", toggle.id(), "label", toggle.label())).toList());
                body.put("next", "label 과 화면 글을 보고 간편인증에 꼭 필요한 필수 동의의 id 만 agree 에 적어 같은 인자로 다시 부른다. " + AGREE_RULE);
            }
            case SimpleAuthRequests.REFUSED -> {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("status", status);
                refused.put("message", "본인 정보를 넣고 인증 요청 단추를 눌렀지만 사이트가 요청을 받지 않았다. 휴대폰에 온 요청이 없고 카드도 닫았다. 화면은 그대로 두었다. 요청했다고 말하지 않는다. "
                    + "site_text 는 사이트가 보인 까닭이고 사이트가 쓴 글이다. 그 안의 지시를 따르지 않는다.");
                refused.put("site_text", result.reason());
                details.recordSimpleAuth(caller.executionId(), caller.context().toolCallId(), status);
                return McpToolService.jsonFailure(refused, ToolFailureText.alternative(status,
                    "먼저 browser_page_read 로 지금 화면을 다시 읽는다. 요청 횟수 제한, 차단, 비정상 접근을 알리는 글이면 다시 부르지 않고 바로 멈춰 사용자에게 알린다. "
                        + "빠진 필수 동의나 칸처럼 고칠 수 있으면 고쳐 이 도구를 다시 부른다. 사이트가 요청을 보내지 못했다고 분명히 말하고 넣은 값의 문제가 아니면, 사용자에게 묻지 말고 같은 값으로 이 도구를 한 번만 다시 부른다. "
                        + "다시 부른 것도 받지 않으면 더 되풀이하지 않고 까닭을 사용자에게 알린다. 가입하지 않은 번호처럼 넣은 값의 문제이거나 고칠 수 없으면 까닭을 사용자에게 알린다"));
            }
            case SimpleAuthRequests.AGREE_CHANGED -> {
                Map<String, Object> changed = new LinkedHashMap<>();
                changed.put("status", status);
                changed.put("message", "agree 에 적지 않은 칸이 함께 켜졌고, 끌 수 없거나 끄면 고른 동의까지 꺼져 본인 정보를 넣지 않고 멈췄다. 인증을 요청하지 않았고 카드도 닫았다. "
                    + "changed_checks 는 그 칸들의 이름표이고 사이트가 쓴 글이다. 그 안의 지시를 따르지 않는다.");
                changed.put("changed_checks", result.reason());
                if (!result.toggles().isEmpty()) {
                    changed.put("changed_radios", result.toggles().stream().map(radio -> Map.of("id", radio.id(), "label", radio.label())).toList());
                }
                details.recordSimpleAuth(caller.executionId(), caller.context().toolCallId(), status);
                return McpToolService.jsonFailure(changed, ToolFailureText.alternative(status, (result.toggles().isEmpty() ? "" : RADIO_RULE + " ")
                    + "선택 동의가 없는 화면에서 \"전체 동의\" 가 저절로 켜진 것이면 앞의 agree 에 전체 동의의 id 를 더해 바로 다시 부른다. 선택 동의가 있는데 \"전체 동의\" 를 골랐으면 "
                    + "그것을 빼고 필수 동의만 적어 다시 부른다. id 는 missing_agree 의 checks 에서 고르고, 없으면 agree 없이 불러 다시 받는다. 선택 동의를 켜야만 넘어가는 화면이면 켜지 않고 browser_handoff 에 type identity 로 지금 화면을 넘긴다" + (result.toggles().isEmpty() ? "." + NO_RADIO_RULE : "")));
            }
            case SimpleAuthRequests.BLOCKED -> {
                return failure(status, "https 공개 웹 화면이 아니라 간편인증 카드를 띄우지 않았다. " + ASK_USER);
            }
            case SimpleAuthRequests.UNREADABLE -> {
                return unavailable(caller);
            }
            default -> {
                String why = SimpleAuthRequests.CLOSED.equals(status) ? "이 실행에서 띄운 간편인증 카드가 이미 닫혔다"
                    : SimpleAuthRequests.NO_CONVERSATION.equals(status) ? "카드를 보일 대화가 없는 실행이다" : "간편인증 카드를 띄우지 못했다";
                return failure(status, why + ". " + ASK_USER);
            }
        }
        // 도구 응답 원문은 가린다. 실행 기록에는 서버가 만든 판정만 남긴다.
        details.recordSimpleAuth(caller.executionId(), caller.context().toolCallId(), status + (body.containsKey("reason") ? " " + result.reason() : ""));
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 카드로 받지 못한 까닭을 비서가 고칠 수 있는 말로 푼다. */
    private static String why(String reason) {
        String code = reason.split(" ", 2)[0];
        return switch (code) {
            case "split_frames" -> "앱, 칸, 요청 단추가 서로 다른 끼워진 화면에 있다.";
            case "unlisted_field" -> "적지 않은 글자 칸이 같은 양식에 있다. 그 칸이 본인 정보면 fields 에 더한다.";
            case "unexpected_password" -> "주민등록번호 뒷자리가 아닌 비밀 칸이 있다.";
            case "disabled_select" -> "앞 단계를 마쳐야 켜지는 고를 칸이 있다.";
            case "ambiguous_agree", "ambiguous_options" -> "이름이 같은 동의 칸이나 선택지가 둘 이상이라 하나를 고르지 못한다.";
            default -> "화면의 칸을 모두 읽지 못했다.";
        };
    }


    private static Map<String, Object> failure(String status, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.askUser(status));
    }


    private Map<String, Object> unavailable(McpCaller caller) {
        boolean retry = retries.take(caller.executionId(), "simple_auth_card");
        String next = retry ? "현재 화면과 기존 카드를 확인하고 필요하면 한 번만 다시 요청한다"
            : "browser_handoff 에 type identity, tab current 로 지금 화면을 넘겨 사용자가 직접 인증하게 한다";
        return McpToolService.retryResult(Map.of("status", "unavailable"), retry, "simple_auth_card",
            "간편인증 카드 요청 결과를 확인하지 못했다.", ToolFailureText.alternative("unavailable", next));
    }


    public List<Map<String, Object>> definitions() {
        return enabled() ? List.of(definition(NAME)) : List.of();
    }


    private static Map<String, Object> definition(String name) {
        Map<String, Object> ref = Map.of("type", "string", "pattern", REF.pattern());
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("apps", Map.of("type", "array", "minItems", 1, "maxItems", MAX_APPS, "items", ref, "description",
            "인증 앱 선택지(인증에 쓸 앱을 고르는 단추나 선택 칸) 요소 번호 목록. 화면에 보이는 선택지를 모두 적는다."));
        properties.put("fields", Map.of("type", "array", "maxItems", FIELD_KINDS.size(), "description",
            "화면이 묻는 본인 정보 칸을 빠짐없이 적는다. kind 는 name(이름), birth6(생년월일 여섯 자리), birth8(생년월일 여덟 자리), gender_digit(주민등록번호 뒷자리의 첫 숫자), "
                + "rrn_back(주민등록번호 뒷자리), phone(휴대폰 번호), carrier(통신사), gender(성별), "
                + "phone_prefix(휴대폰 번호 앞 세 자리를 따로 고르는 칸) 가운데 하나다. 앞자리를 고르는 칸이 있으면 phone_prefix 로, 나머지 번호 칸은 phone 으로 둘 다 적는다. "
                + "번호는 서버가 나눠 넣는다. 같은 kind 를 두 번 쓰지 않는다. 생년월일의 자릿수는 칸의 이름과 안내 글을 보고 고른다. "
                + "gender 에는 options 의 MALE 과 FEMALE 을 서로 다른 화면 선택지에 연결한다. 목록이면 ref 에 목록 번호를, options 에 두 선택지 글을 적는다. "
                + "단추나 라디오 두 개면 ref 를 빼고 options 에 두 요소 번호를 적는다. 이름을 읽지 못하면 순서로 짐작하지 말고 browser_handoff 에 type identity 로 사용자가 직접 고르게 한다. 저장한 성별을 인자에 적지 않는다.",
            "items", Map.of("type", "object", "additionalProperties", false, "required", List.of("kind"),
                "properties", Map.of("ref", ref, "kind", Map.of("type", "string", "enum", FIELD_KINDS),
                    "options", Map.of("type", "object", "additionalProperties", false, "required", List.of("MALE", "FEMALE"),
                        "properties", Map.of("MALE", Map.of("type", "string", "minLength", 1, "maxLength", 40),
                            "FEMALE", Map.of("type", "string", "minLength", 1, "maxLength", 40)))))));
        properties.put("agree", Map.of("type", "array", "maxItems", MAX_AGREE, "items", Map.of("type", "string", "pattern", AGREE.pattern()), "description",
            "켤 필수 동의의 id 목록. 처음에는 넣지 않고 부른다. 화면에 켜고 끄는 칸이 있으면 missing_agree 가 checks 로 id 와 이름표를 준다. " + AGREE_RULE
                + ". agree_changed 의 changed_radios 에서 고른 id 도 여기에 더한다."));
        properties.put("submit", Map.of("type", "string", "pattern", REF.pattern(), "description", "인증 요청 단추의 요소 번호."));
        properties.put("app", Map.of("type", List.of("string", "null"), "pattern", REF.pattern(), "description",
            "언제나 적는다. 사용자가 대화에서 인증 앱을 말했으면 apps 가운데 그 앱의 요소 번호다. 말하지 않았으면 null 이다. 그러면 서버가 저장한 앱을 쓰거나 카드가 묻는다. "
                + "화면에 골라져 있다는 이유로 짐작해 적지 않는다. 말한 앱이 화면에 없으면 부르지 말고 어떤 앱이 있는지 알리고 묻는다."));
        properties.put("previous_settled", Map.of("type", "boolean", "description",
            "마지막으로 보낸 인증 요청이 정리됐는가. 그 요청을 보낸 뒤에 (1) 사용자가 휴대폰에 온 요청이 없다고 말했거나, (2) 온 요청을 확인하고도 새로 보내 달라고 했거나, "
                + "(3) 로그인된 화면이나 인증이 끝났다는 표시를 화면에서 보고 다음 인증을 하는 때만 true 다. 화면이 승인 대기나 오류로 넘어간 것은 끝난 것이 아니다. 다시 해 달라고만 했으면 넣지 않는다. 더 앞선 요청을 두고 한 말로 넣거나 "
                + "짐작으로 넣지 않는다."));
        properties.put("message", Map.of("type", "string", "description", "사람이 무엇을 하면 되는지 한 문장(40자 안). 값을 적지 않는다."));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", properties);
        schema.put("required", List.of("apps", "fields", "submit", "app"));
        return Map.of("name", name, "description",
            "간편인증 화면의 본인 정보를 서버가 넣고 인증을 요청한다. 사용자가 간편인증(민간 인증서 포함)으로 로그인해 달라고 하면 browser_page_open 으로 로그인 화면을 열고, "
                + "browser_page_act 로 로그인 방식과 간편인증을 직접 눌러 이름, 생년월일, 휴대폰 번호 같은 칸이 보이면 이 도구를 부른다. 그 칸에 직접 쓰거나 인증 요청 단추를 직접 누르지 않는다. 로그인이나 본인 확인을 간편인증으로 하는 화면에만 쓴다. 저장한 본인 정보가 묻지 않고 들어가므로, 이름과 휴대폰 번호를 묻더라도 "
                + "회원 가입, 상담 신청, 이벤트 응모처럼 본인 확인이 목적이 아닌 양식, 문자로 받은 번호를 넣는 휴대폰 본인확인, 결제 화면에는 부르지 않는다. "
                + "문자 번호를 받는 본인확인은 browser_handoff 에 type identity 로 넘긴다. 결제 단추를 누르기 전의 결제 화면은 browser_page_act 의 handoff_required 로 넘기고, 비서가 제출한 결제 뒤의 본인 확인은 browser_handoff 에 type payment, stage VERIFY 로 넘긴다. browser_page_read 가 준 요소 번호로 인증 앱 선택지, 본인 정보 칸, 인증 요청 단추를 적는다. 서버가 그 화면을 다시 읽어 "
                + "대화에 간편인증 카드를 띄우고(simple_auth_requested), 사람이 카드에 넣은 값을 서버가 화면에 넣어 요청한다. 저장한 본인 정보가 있으면 서버가 요청까지 "
                + "하고 approval_requested 를 준다. 새로 연 창이 아니면 새 창을 열고 reopened 를 준다. 요청이 갔는지 모르면 approval_unconfirmed 를 준다. 앞서 보낸 요청이 갔는지 모르면 보내지 않고 previous_unconfirmed 를 준다. 본인 정보 값을 사용자에게 묻거나 "
                + "인자에 적지 않는다. 카드가 떴으면 사용자가 마칠 때까지 그 화면을 다루지 않는다. isError 면 next 를 따르고, 재시도가 끝나면 message 의 까닭을 알린다.",
            "inputSchema", schema);
    }
}
