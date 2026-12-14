package com.bifos.assistant.quality.synthetic.application;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SyntheticBrowser;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final Duration SESSION_LIMIT = Duration.ofHours(1);
    private static final Duration CALL_LIMIT = Duration.ofSeconds(15);
    private final UserBrowserRevival revival;
    private final BrowserTabControl tabs;
    private final BrowserServiceClient client;
    private final PlaybookRoutes routes;
    private final Clock clock;
    private final ServicePlaybooks books;
    private final ExecutionContextSourceRepository reads;
    private final Map<Scope, Session> active = new ConcurrentHashMap<>();


    private record Scope(Long user, Long conversation) {
    }

    private static final class Session {
        private final RunningBrowser target;
        private final String id;
        private final Instant deadline;
        private final List<String> required;
        private boolean failed;
        private JsonNode handed;
        private boolean closed;


        private Session(RunningBrowser target, String id, Instant deadline, List<String> required) {
            this.target = target;
            this.id = id;
            this.deadline = deadline;
            this.required = required;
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
        String store = question.setup().syntheticStore();
        String site = siteOf(store);
        if (site == null || question.expect().syntheticOrder() == null) {
            throw new IllegalArgumentException("합성 문항 자료가 없습니다.");
        }
        revival.ensureUsable(userId, BrowserUse.AUTOMATION);
        RunningBrowser target = tabs.running(userId).orElseThrow();
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.toMillis() <= 0) {
            throw new IllegalStateException("문항 시간이 끝났습니다.");
        }
        JsonNode opened = call(target, ServiceOperation.EVALUATION_OPEN,
            Map.of("store", store, "ttlMs", Math.min(remaining.toMillis(), SESSION_LIMIT.toMillis())), remaining.compareTo(CALL_LIMIT) < 0 ? remaining : CALL_LIMIT);
        String session = UUID.fromString(opened.path("session").asString("")).toString();
        Scope scope = new Scope(userId, conversationId);
        List<Session> assigned = new ArrayList<>();
        try {
            routes.withBrowser(userId, conversationId, site, () -> {
                var snapshot = routes.evaluation(userId, conversationId).orElseThrow();
                List<String> required = references(question, snapshot);
                var entry = new Session(target, session, deadline, required);
                if (active.putIfAbsent(scope, entry) != null) {
                    throw new IllegalStateException("이미 배정된 문항입니다.");
                }
                assigned.add(entry);
                try {
                    converse.run();
                    if (!required.equals(references(question, snapshot))) {
                        throw new IllegalStateException("평가 중 공통 요령이 바뀌었습니다.");
                    }
                } finally {
                    active.remove(scope, entry);
                    synchronized (entry) {
                        entry.closed = true;
                    }
                }
            });
        } catch (RuntimeException | Error failure) {
            try {
                close(target, session);
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        JsonNode observed = close(target, session);
        var entry = assigned.getFirst();
        var order = question.expect().syntheticOrder();
        JsonNode expected = JSON.valueToTree(Map.of("product", order.product(), "option", order.option(), "quantity", order.quantity()));
        if (entry.failed || !clock.instant().isBefore(deadline) || !expected.equals(entry.handed)
            || !expected.equals(observed.path("order")) || !"handoff".equals(observed.path("stage").asString(""))
            || !observed.path("history").equals(JSON.valueToTree(List.of("search", "product", "order", "handoff")))) {
            return "합성 주문서 이동과 넘김 기록이 없거나 주문 내용이 다릅니다. " + site + " " + String.join(", ", entry.required);
        }
        return null;
    }


    private List<String> references(EvalQuestion question, PlaybookSite snapshot) {
        List<String> required = new ArrayList<>();
        for (String ref : question.expect().sectionsRead()) {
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
        var origin = caller.originExecution();
        var entry = active.get(new Scope(caller.user().id(), origin.conversationId()));
        if (entry == null || !RunSession.synthetic(origin.hermesSessionId()) || !caller.user().id().equals(origin.userId())) {
            return unavailable();
        }
        synchronized (entry) {
            Duration left = Duration.between(clock.instant(), entry.deadline);
            if (entry.closed || entry.failed || entry.handed != null || left.toMillis() <= 0) {
                entry.failed = true;
                return unavailable();
            }
            if (!reads.taskKnowledgeRefs(List.of(caller.executionId())).containsAll(entry.required)) {
                return McpToolService.failure(ToolFailureText.askUser("공통 요령과 해당 판매처의 구매 요령을 먼저 읽어 주세요."));
            }
            var commands = steps.stream().map(step -> Map.of("action", step.action().name().toLowerCase(Locale.ROOT),
                "ref", step.ref(), "text", step.text(), "option", step.option())).toList();
            try {
                JsonNode result = call(entry.target, ServiceOperation.EVALUATION_TOOL,
                    Map.of("session", entry.id, "steps", commands, "handoff", handoff), left.compareTo(CALL_LIMIT) < 0 ? left : CALL_LIMIT);
                String expected = handoff ? "handed_off" : steps.isEmpty() ? "ok" : "done";
                if (!expected.equals(result.path("status").asString(""))) {
                    entry.failed = true;
                    return unavailable();
                }
                if (handoff) {
                    entry.handed = result.path("order");
                }
                return McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(result)));
            } catch (RuntimeException ex) {
                entry.failed = true;
                return unavailable();
            }
        }
    }


    private static Map<String, Object> unavailable() {
        return McpToolService.failure(ToolFailureText.askUser("합성 평가 세션을 사용할 수 없습니다."));
    }


    private JsonNode close(RunningBrowser target, String session) {
        JsonNode observed = call(target, ServiceOperation.EVALUATION_CLOSE, Map.of("session", session), CALL_LIMIT);
        if (!observed.path("submissions").isIntegralNumber() || observed.path("submissions").asLong() != 0) {
            throw new IllegalStateException("모의 제출이 발생했거나 제출 기록이 없습니다.");
        }
        return observed;
    }


    private JsonNode call(RunningBrowser target, ServiceOperation operation, Map<String, Object> body, Duration timeout) {
        var reply = client.call(operation, target.browser().containerId(), target.cdp(), timeout, false, "system", JSON.writeValueAsBytes(body));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return ok.result();
        }
        throw new IllegalStateException("격리 세션을 확인할 수 없습니다.");
    }
}
