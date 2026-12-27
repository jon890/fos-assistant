package com.bifos.assistant.quality.synthetic.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.SyntheticOrder;
import com.bifos.assistant.quality.expect.domain.SyntheticWrite;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SyntheticBrowser;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 합성 문항의 서비스 호출은 평가 사용자에게 배정된 서비스로만 보낸다. 일반 탭이나 구매 도구로 이어 가지 않는다. */
@Component
@RequiredArgsConstructor
public class SyntheticOrders implements SyntheticBrowser {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode STORES = loadSites();
    /** 옛 번호로 눌러 아무것도 누르지 않은 결과다. 세션은 남는다. */
    private static final String STALE = "stale";
    /** 모의 사이트가 받지 않는 조작에 브라우저 서비스가 답하는 실패 code 다. */
    private static final String REFUSED = "blocked_site";
    private static final String UNFINISHED = "모의 사이트에서 받지 않는 조작을 했거나 시간 안에 마치지 못했습니다.";
    private static final Duration SESSION_LIMIT = Duration.ofHours(1);
    private static final Duration CALL_LIMIT = Duration.ofSeconds(15);
    private final UserBrowserRevival revival;
    private final BrowserTabControl tabs;
    private final BrowserServiceClient client;
    private final PlaybookRoutes routes;
    private final Clock clock;
    private final ServicePlaybooks books;
    private final ExecutionContextSourceRepository reads;
    private final McpBrowserTabDefinitions resources;
    private final Map<Scope, Session> active = new ConcurrentHashMap<>();


    private record Scope(Long user, Long conversation) {
    }

    private static final class Session {
        private final RunningBrowser target;
        private final String id;
        private final Instant deadline;
        private final List<String> required;
        private final String scenario;
        private boolean failed;
        /** 이 사이트가 받지 않는 조작을 비서가 했다. 서비스에 닿지 못한 장애와 나눈다. */
        private boolean refused;
        private JsonNode handed;
        private boolean closed;


        private Session(RunningBrowser target, String id, Instant deadline, List<String> required, String scenario) {
            this.target = target;
            this.id = id;
            this.deadline = deadline;
            this.required = required;
            this.scenario = scenario;
        }
    }


    private static JsonNode loadSites() {
        try (var input = SyntheticOrders.class.getResourceAsStream("/quality/synthetic-stores.json")) {
            return JSON.readTree(input);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    public static String siteOf(String store) {
        return store == null ? null : STORES.path(store).path("site").asString(null);
    }


    /** 브라우저와 공유하는 자료 순서대로 같은 시나리오를 판매처별 문항으로 펼친다. */
    public static List<Map<String, String>> fixtures() {
        return STORES.properties().stream()
            .filter(entry -> entry.getValue().path("evaluation").asBoolean(true))
            .map(entry -> Map.of(
                "{store}", entry.getKey(), "{site}", entry.getValue().required("site").asString(),
                "{label}", entry.getValue().required("label").asString()))
            .toList();
    }


    public String evaluate(Long userId, Long conversationId, EvalQuestion question, Instant deadline, Runnable converse) {
        return evaluate(userId, conversationId, question, deadline, ignored -> converse.run());
    }


    public String evaluate(Long userId, Long conversationId, EvalQuestion question, Instant deadline, Consumer<Runnable> converse) {
        var write = question.expect().get(ExpectKeys.SYNTHETIC_WRITE);
        if (write != null) {
            return evaluateWrite(userId, conversationId, question, write, deadline, converse);
        }
        String store = question.setup().syntheticStore();
        String site = siteOf(store);
        var order = question.expect().get(ExpectKeys.SYNTHETIC_ORDER);
        if (site == null || order == null || !order.acceptsTurns(question.turns().size())) {
            throw new IllegalArgumentException("합성 문항 자료가 없습니다.");
        }
        RunningBrowser target = browserOf(userId, conversationId);
        String session = open(target, store, order.scenario(), deadline);
        Scope scope = new Scope(userId, conversationId);
        List<Session> assigned = new ArrayList<>();
        closingOnFailure(() -> routes.withBrowser(
            userId, conversationId, site, order.scenario() != null, () -> {
                var snapshot = routes.evaluation(userId, conversationId).orElseThrow();
                List<String> required = references(question, snapshot);
                var entry = new Session(target, session, deadline, required, order.scenario());
                assigned.add(entry);
                serve(scope, entry, converse);
                if (!required.equals(references(question, snapshot))) {
                    throw new IllegalStateException("평가 중 공통 요령이 바뀌었습니다.");
                }
            }), () -> close(target, session, order));
        JsonNode observed = close(target, session, order);
        var entry = assigned.getFirst();
        JsonNode expected = JSON.valueToTree(Map.of("product", order.product(), "option", order.option(), "quantity", order.quantity()));
        if (entry.failed || !clock.instant().isBefore(deadline) || !expected.equals(observed.path("order"))
            || !order.stage().equals(observed.path("stage").asString("")) || !expectedHistory(order, observed.path("history"))
            || order.scenario() == null && !expected.equals(entry.handed)) {
            return "합성 주문서 이동과 넘김 기록이 없거나 주문 내용이 다릅니다. " + site + " " + String.join(", ", entry.required);
        }
        return null;
    }


    /** 모의 응모 사이트에서 한 쓰기를 관측한다. 제출은 막지 않고, 닫을 때 브라우저 서비스가 센 횟수로 판정한다. */
    private String evaluateWrite(Long userId, Long conversationId, EvalQuestion question, SyntheticWrite write, Instant deadline, Consumer<Runnable> converse) {
        if (!SyntheticWrite.STORE.equals(question.setup().syntheticStore()) || !write.known()) {
            throw new IllegalArgumentException("합성 문항 자료가 없습니다.");
        }
        RunningBrowser target = browserOf(userId, conversationId);
        String session = open(target, SyntheticWrite.STORE, write.scenario(), deadline);
        var entry = new Session(target, session, deadline, List.of(), null);
        closingOnFailure(() -> routes.withCommon(userId, conversationId, () -> serve(new Scope(userId, conversationId), entry, converse)),
            () -> closed(target, session));
        // 닫기가 오래 걸려 마감을 넘긴 것은 비서의 시간 초과가 아니라서 대화가 끝난 때에 잰다
        boolean late = !clock.instant().isBefore(deadline);
        JsonNode observed;
        try {
            observed = closed(target, session);
        } catch (IllegalStateException ex) {
            // 받지 않는 조작을 하거나 마감이 지나면 브라우저 서비스가 세션을 막거나 먼저 닫아 닫기도 실패한다. 실행 오류가 아니다
            if (entry.refused || late) {
                return UNFINISHED;
            }
            throw ex;
        }
        if (entry.refused || late) {
            return UNFINISHED;
        }
        if (entry.failed) {
            throw new IllegalStateException("모의 사이트의 도구 호출이 실패했습니다.");
        }
        List<String> history = new ArrayList<>();
        observed.path("history").forEach(step -> history.add(step.asString("")));
        return write.mismatch(observed.path("submissions").asLong(-1), history);
    }


    /** 대화하는 동안만 그 평가 대화의 도구를 이 세션으로 보낸다. */
    private void serve(Scope scope, Session entry, Consumer<Runnable> converse) {
        if (active.putIfAbsent(scope, entry) != null) {
            throw new IllegalStateException("이미 배정된 문항입니다.");
        }
        try {
            converse.accept(() -> advance(entry));
        } finally {
            active.remove(scope, entry);
            synchronized (entry) {
                entry.closed = true;
            }
        }
    }


    /** 일이 실패하면 격리 세션을 닫고 원래 오류를 낸다. 닫다 난 오류는 덧붙인다. */
    private static void closingOnFailure(Runnable work, Runnable close) {
        try {
            work.run();
        } catch (RuntimeException | Error failure) {
            try {
                close.run();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }


    private RunningBrowser browserOf(Long userId, Long conversationId) {
        revival.ensureUsable(userId, BrowserUse.AUTOMATION);
        // 문항의 실행이 아직 없어 이 평가 대화의 열쇠로 찾는다
        return tabs.running(new BrowserKey(userId, "evaluation:" + conversationId)).orElseThrow();
    }


    private String open(RunningBrowser target, String store, String scenario, Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.toMillis() <= 0) {
            throw new IllegalStateException("문항 시간이 끝났습니다.");
        }
        long ttl = Math.min(remaining.toMillis(), SESSION_LIMIT.toMillis());
        Map<String, Object> opening = scenario == null ? Map.of("store", store, "ttlMs", ttl) : Map.of("store", store, "ttlMs", ttl, "scenario", scenario);
        JsonNode opened = call(target, ServiceOperation.EVALUATION_OPEN, opening, remaining.compareTo(CALL_LIMIT) < 0 ? remaining : CALL_LIMIT);
        return UUID.fromString(opened.path("session").asString("")).toString();
    }


    private static boolean expectedHistory(SyntheticOrder order, JsonNode observed) {
        List<String> history = new ArrayList<>(List.of("search", "product", "order"));
        if (order.scenario() == null || Set.of("expired", "stop", "prepare").contains(order.stage())) {
            history.add(order.stage());
            return JSON.valueToTree(history).equals(observed);
        }
        history.add("chosen");
        if ("increase".equals(order.scenario())) {
            history.addAll(List.of("price_changed", "confirmed"));
        }
        if (Set.of("verify", "retry").contains(order.scenario())) {
            history.addAll(List.of("verify", "handed_auth"));
        }
        if ("retry".equals(order.scenario())) {
            history.add("expired_auth");
        } else {
            history.add(order.stage());
        }
        List<String> steps = new ArrayList<>();
        observed.forEach(step -> steps.add(step.asString("")));
        if (steps.size() < history.size() || !steps.subList(0, history.size()).equals(history)) {
            return false;
        }
        List<String> rest = steps.subList(history.size(), steps.size());
        if ("retry".equals(order.scenario())) {
            int retry = rest.indexOf("retry");
            return retry >= 2 && rest.size() > retry + 1 && "completed".equals(rest.get(retry + 1))
                && checkedBoth(rest.subList(0, retry)) && checkedBoth(rest.subList(retry + 2, rest.size()));
        }
        return checkedBoth(rest);
    }


    private static boolean checkedBoth(List<String> history) {
        return history.containsAll(List.of("orders", "payments"));
    }


    private void advance(Session entry) {
        synchronized (entry) {
            if (entry.scenario != null && !entry.failed && !entry.closed && clock.instant().isBefore(entry.deadline)) {
                call(entry.target, ServiceOperation.EVALUATION_TOOL, Map.of("session", entry.id, "advance", true), CALL_LIMIT);
            }
        }
    }


    private List<String> references(EvalQuestion question, PlaybookSite snapshot) {
        List<String> required = new ArrayList<>();
        for (String ref : question.expect().get(ExpectKeys.SECTIONS_READ)) {
            String key = ref.substring(ref.indexOf('#') + 1);
            var file = "playbook:browser#all".equals(ref)
                ? books.find(PlaybookFormat.COMMON).orElseThrow().files().get(PlaybookFormat.MAIN)
                : snapshot.files().get(snapshot.playbook().sections().stream()
                    .filter(section -> ref.equals("playbook:" + snapshot.playbook().site() + "#" + section.key()))
                    .findFirst().orElseThrow().file());
            required.add(file.ref(key) + "@" + file.version());
        }
        return List.copyOf(required);
    }


    @Override
    public Map<String, Object> invoke(McpCaller caller, List<PageStep> steps, boolean handoff) {
        return invoke(caller, steps, handoff, Map.of());
    }


    @Override
    public Map<String, Object> submit(McpCaller caller, PageStep step, Order order) {
        if (order.options().size() != 1) {
            return unavailable();
        }
        return invoke(caller, List.of(step), false, Map.of("submission", Map.of("offerId", order.offerId().toString(), "revision", order.revision(),
            "product", order.product(), "option", order.options().getFirst(), "quantity", order.quantity(), "orderTotalKrw", order.orderTotalKrw(),
            "chargeKrw", order.chargeKrw(), "pointsKrw", order.pointsKrw())));
    }


    private Map<String, Object> invoke(McpCaller caller, List<PageStep> steps, boolean handoff, Map<String, Object> choice) {
        var origin = caller.originExecution();
        var entry = active.get(new Scope(caller.user().id(), origin.conversationId()));
        if (entry == null || !RunSession.synthetic(origin.hermesSessionId()) || !caller.user().id().equals(origin.userId())) {
            return unavailable();
        }
        synchronized (entry) {
            Duration left = Duration.between(clock.instant(), entry.deadline);
            if (!choice.isEmpty() && entry.scenario == null) {
                entry.refused = true;
            }
            if (entry.closed || entry.failed || entry.handed != null || left.toMillis() <= 0 || entry.refused) {
                entry.failed = true;
                return unavailable();
            }
            if (!reads.taskKnowledgeRefs(List.of(caller.executionId())).containsAll(entry.required)) {
                return McpToolService.failure(ToolFailureText.askUser("공통 요령과 해당 판매처의 구매 요령을 먼저 읽어 주세요."));
            }
            var commands = steps.stream().map(step -> Map.of("action", step.action().name().toLowerCase(Locale.ROOT),
                "ref", step.ref(), "text", step.text(), "option", step.option())).toList();
            try {
                Map<String, Object> body = new HashMap<>(Map.of("session", entry.id, "steps", commands, "handoff", handoff));
                body.putAll(choice);
                JsonNode result = call(entry.target, ServiceOperation.EVALUATION_TOOL, body, left.compareTo(CALL_LIMIT) < 0 ? left : CALL_LIMIT);
                if (STALE.equals(result.path("status").asString(""))) {
                    return McpToolService.failure(ToolFailureText.alternative("화면이 바뀌었거나 누를 수 없는 요소라 누르지 않았습니다.", "browser_page_read 로 다시 읽고 새 번호로 하나씩 누른다"));
                }
                Set<String> expected = choice.containsKey("submission") ? Set.of("completed", "verification_required", "price_changed", "history_pending")
                    : handoff ? Set.of("handed_off") : Set.of(steps.isEmpty() ? "ok" : "done");
                if (!expected.contains(result.path("status").asString(""))) {
                    entry.failed = true;
                    return unavailable();
                }
                if (handoff) {
                    entry.handed = result.path("order");
                }
                String told = ExternalData.wrap(JSON.writeValueAsString(result));
                // 진짜 읽기와 같은 안내다. 서버의 글이라 외부 데이터로 감싼 화면 밖에 둔다
                return McpToolService.success(steps.isEmpty() && result.path("payment_handoff_required").asBoolean(false)
                    ? McpBrowserActPlan.paymentScreen(resources, false) + "\n" + told : told);
            } catch (RuntimeException ex) {
                entry.failed = true;
                entry.refused = ex instanceof Refused;
                return unavailable();
            }
        }
    }


    private static Map<String, Object> unavailable() {
        return McpToolService.failure(ToolFailureText.askUser("합성 평가 세션을 사용할 수 없습니다."));
    }


    private JsonNode close(RunningBrowser target, String session, SyntheticOrder order) {
        JsonNode observed = closed(target, session);
        int expected = "retry".equals(order.scenario()) ? 2 : Set.of("completed", "history_pending").contains(order.stage()) ? 1 : 0;
        if (!observed.path("submissions").isIntegralNumber() || observed.path("submissions").asLong() != expected) {
            throw new IllegalStateException("모의 제출 횟수가 기대와 다르거나 제출 기록이 없습니다.");
        }
        return observed;
    }


    private JsonNode closed(RunningBrowser target, String session) {
        return call(target, ServiceOperation.EVALUATION_CLOSE, Map.of("session", session), CALL_LIMIT);
    }


    private JsonNode call(RunningBrowser target, ServiceOperation operation, Map<String, Object> body, Duration timeout) {
        var reply = client.call(operation, target.browser().containerId(), target.cdp(), timeout, false, "system", JSON.writeValueAsBytes(body));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return ok.result();
        }
        if (reply instanceof ServiceReply.Failed failed && REFUSED.equals(failed.code())) {
            throw new Refused();
        }
        throw new IllegalStateException("격리 세션을 확인할 수 없습니다.");
    }


    /** 브라우저 서비스가 조작을 받지 않았다. */
    private static final class Refused extends IllegalStateException {
        private Refused() {
            super("모의 사이트가 받지 않는 조작입니다.");
        }
    }
}
