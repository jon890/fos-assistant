package com.bifos.assistant.quality.synthetic.application;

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
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 합성 문항의 서비스 호출은 평가 사용자에게 배정된 서비스로만 보낸다. 일반 탭이나 구매 도구로 이어 가지 않는다. */
@Component
@RequiredArgsConstructor
public class SyntheticOrders {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> STORE_SITES = loadSites();
    private static final Duration SESSION_LIMIT = Duration.ofHours(1);
    private static final Duration CALL_LIMIT = Duration.ofSeconds(15);
    private final UserBrowserRevival revival;
    private final BrowserTabControl tabs;
    private final BrowserServiceClient client;
    private final PlaybookRoutes routes;
    private final Clock clock;


    private static Map<String, String> loadSites() {
        try (var input = SyntheticOrders.class.getResourceAsStream("/quality/synthetic-stores.json")) {
            return JSON.readTree(input).properties().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().required("site").asString()));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    public static String siteOf(String store) {
        return store == null ? null : STORE_SITES.get(store);
    }


    public String evaluate(Long userId, Long conversationId, EvalQuestion question, Instant deadline) {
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
        StringBuilder versions = new StringBuilder();
        try {
            routes.withBrowser(userId, conversationId, site, () -> {
                var snapshot = routes.evaluation(userId, conversationId).orElseThrow();
                versions.append(String.join(", ", PlaybookRoutes.versions(snapshot)));
                for (String ref : question.expect().sectionsRead()) {
                    if (!"playbook:browser#all".equals(ref) && snapshot.playbook().sections().stream()
                        .noneMatch(section -> ref.equals("playbook:" + site + "#" + section.key()))) {
                        throw new IllegalStateException("합성 문항에 필요한 구매 요령이 없습니다.");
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
        close(target, session);
        // 범용 도구를 연결하기 전에는 주문서와 넘김 관측이 없으므로 통과시킬 수 없다.
        return "합성 주문서 이동과 넘김 기록이 없습니다. " + site + " " + versions;
    }


    private void close(RunningBrowser target, String session) {
        JsonNode observed = call(target, ServiceOperation.EVALUATION_CLOSE, Map.of("session", session), CALL_LIMIT);
        if (!observed.path("submissions").isIntegralNumber() || observed.path("submissions").asLong() != 0) {
            throw new IllegalStateException("모의 제출이 발생했거나 제출 기록이 없습니다.");
        }
    }


    private JsonNode call(RunningBrowser target, ServiceOperation operation, Map<String, Object> body, Duration timeout) {
        var reply = client.call(operation, target.browser().containerId(), target.cdp(), timeout, false, "system", JSON.writeValueAsBytes(body));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return ok.result();
        }
        throw new IllegalStateException("격리 세션을 확인할 수 없습니다.");
    }
}
