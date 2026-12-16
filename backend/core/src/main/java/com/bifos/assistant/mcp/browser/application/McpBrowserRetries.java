package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 브라우저 도구가 같은 까닭으로 기다렸다 다시 하라고 안내하는 횟수를 실행별로 센다. */
@Component
public final class McpBrowserRetries {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 한 실행에서 같은 까닭으로 다시 시도하게 하는 횟수다. */
    private static final int RETRY_LIMIT = 1;
    private static final Duration RETRY_DELAY = Duration.ofSeconds(2);
    private static final int TRACKED_RUNS = 1024;
    private final Map<Long, RetryBudget> budgets = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, RetryBudget> eldest) {
            return size() > TRACKED_RUNS;
        }
    };


    private static final class RetryBudget {
        private final Map<RetryKey, Integer> offered = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> stoppedServices = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> refusedAddresses = new LinkedHashMap<>();
        private Map<String, Object> browserStopped;
        private long retryAt;
    }

    private record RetryKey(String reason, String serviceId) {
    }

    /** 한 브리핑 서비스에서 상한을 썼을 때 다음 서비스로 넘어가는 데 쓰는 값이다. */
    public record ServiceBudget(String id, String exhaustedNext) {
    }


    public Optional<Map<String, Object>> serviceStopped(McpCaller caller, String serviceId) {
        synchronized (budgets) {
            RetryBudget budget = budgets.get(caller.executionId());
            return budget == null ? Optional.empty() : Optional.ofNullable(budget.stoppedServices.get(serviceId));
        }
    }


    public Optional<Map<String, Object>> browserStopped(McpCaller caller) {
        synchronized (budgets) {
            RetryBudget budget = budgets.get(caller.executionId());
            return budget == null ? Optional.empty() : Optional.ofNullable(budget.browserStopped);
        }
    }


    public Optional<Map<String, Object>> addressStopped(McpCaller caller, String url) {
        synchronized (budgets) {
            RetryBudget budget = budgets.get(caller.executionId());
            return budget == null ? Optional.empty() : Optional.ofNullable(budget.refusedAddresses.get(BrowserTabControl.urlHash(url)));
        }
    }


    public void stopAddress(McpCaller caller, String url, Map<String, Object> result) {
        Long runId = caller.executionId();
        if (runId != null) {
            synchronized (budgets) {
                budgets.computeIfAbsent(runId, ignored -> new RetryBudget()).refusedAddresses.put(BrowserTabControl.urlHash(url), result);
            }
        }
    }


    public Map<String, Object> stopBrowser(McpCaller caller, String status, String reason, String message) {
        Map<String, Object> result = stop(status, reason, message);
        Long runId = caller.executionId();
        if (runId != null) {
            synchronized (budgets) {
                budgets.computeIfAbsent(runId, ignored -> new RetryBudget()).browserStopped = result;
            }
        }
        return result;
    }


    /** 기다림 응답을 받은 다음 호출을 실제 브라우저에 보내기 전에 남은 시간만 기다린다. */
    public boolean awaitRetry(McpCaller caller) {
        long remaining;
        synchronized (budgets) {
            RetryBudget budget = budgets.get(caller.executionId());
            remaining = budget == null || budget.retryAt == 0 ? 0 : budget.retryAt - System.nanoTime();
        }
        try {
            if (remaining > 0) {
                Thread.sleep(Duration.ofNanos(remaining));
            }
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    public Map<String, Object> retry(McpCaller caller, String status, String reason, String message, String next, boolean stopsBrowser) {
        return retry(caller, status, reason, message, next, stopsBrowser, null);
    }


    public Map<String, Object> retry(McpCaller caller, String status, String reason, String message, String next, boolean stopsBrowser, ServiceBudget service) {
        Long runId = caller.executionId();
        if (runId == null) {
            return stop(status, "retry_exhausted", message);
        }
        RetryKey key = new RetryKey(reason, service == null ? null : service.id());
        int remaining;
        synchronized (budgets) {
            RetryBudget budget = budgets.computeIfAbsent(runId, ignored -> new RetryBudget());
            int offered = budget.offered.getOrDefault(key, 0);
            if (offered >= RETRY_LIMIT) {
                if (service != null) {
                    Map<String, Object> result = McpToolService.jsonFailure(
                        Map.of("status", status, "message", message, "reason", "retry_exhausted", "remaining_attempts", 0),
                        ToolFailureText.alternative(status, service.exhaustedNext()));
                    budget.stoppedServices.put(service.id(), result);
                    return result;
                }
                Map<String, Object> result = stop(status, "retry_exhausted", message);
                if (stopsBrowser) {
                    budget.browserStopped = result;
                }
                return result;
            }
            remaining = RETRY_LIMIT - offered;
            budget.offered.put(key, offered + 1);
            budget.retryAt = System.nanoTime() + RETRY_DELAY.toNanos();
        }
        // 기다리는 상태는 MCP 오류가 아니다. Hermes 가 같은 서버의 다른 도구까지 잠그지 않게 한다.
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", status, "message", message, "reason", reason,
            "remaining_attempts", remaining, "retry_after_seconds", RETRY_DELAY.toSeconds(),
            "next", ToolFailureText.alternative(status, next).endLine())));
    }


    public static Map<String, Object> stop(String status, String reason, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message, "reason", reason, "remaining_attempts", 0),
            ToolFailureText.askUser(status));
    }
}
