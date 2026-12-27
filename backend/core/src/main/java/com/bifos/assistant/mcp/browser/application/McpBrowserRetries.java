package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.BrowserRetryService;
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
    /** 기억하는 막은 구매 화면의 수다. 넘으면 오래된 것부터 비운다. */
    private static final int BLOCKED_PAGES = 1024;
    private final Map<Long, RetryBudget> budgets = RunRetryBudget.trackedRuns();
    /** 구매 단추를 막은 화면이다. 막은 실행의 결과를 받아 답하는 다른 실행도 같은 화면을 넘기지 않게 실행과 따로 둔다. */
    private final Map<String, String> blockedPurchasePages = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > BLOCKED_PAGES;
        }
    };


    private static final class RetryBudget {
        private final Map<RetryKey, Integer> offered = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> stoppedServices = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> refusedAddresses = new LinkedHashMap<>();
        private final Map<String, Integer> purchaseChecks = new LinkedHashMap<>();
        private String failedNavigation;
        private Map<String, Object> browserStopped;
        private long retryAt;
    }

    private record RetryKey(String reason, String serviceId) {
    }


    /** 구매 단추를 확인하다 그 까닭으로 막은 횟수다. 실행 번호가 없으면 세지 못하므로 상한을 넘은 것으로 본다. */
    public int purchaseChecks(McpCaller caller, String key) {
        if (caller.executionId() == null) {
            return Integer.MAX_VALUE;
        }
        synchronized (budgets) {
            RetryBudget budget = budgets.get(caller.executionId());
            return budget == null ? 0 : budget.purchaseChecks.getOrDefault(key, 0);
        }
    }


    /** 구매 단추를 막은 횟수를 하나 올리고 그 값을 준다. */
    public int countPurchaseCheck(McpCaller caller, String key) {
        if (caller.executionId() == null) {
            return Integer.MAX_VALUE;
        }
        synchronized (budgets) {
            return budgets.computeIfAbsent(caller.executionId(), ignored -> new RetryBudget()).purchaseChecks.merge(key, 1, Integer::sum);
        }
    }


    /** 구매 단추를 막은 화면을 탭마다 하나 기억한다. */
    public void blockPurchasePage(String tabId, String page) {
        synchronized (blockedPurchasePages) {
            blockedPurchasePages.put(tabId, page);
        }
    }


    /** 그 탭이 구매 단추를 막은 화면 그대로인가. 다른 주소로 옮겨 갔으면 지운다. */
    public boolean purchasePageBlocked(String tabId, String page) {
        synchronized (blockedPurchasePages) {
            boolean blocked = page.equals(blockedPurchasePages.get(tabId));
            if (!blocked) {
                blockedPurchasePages.remove(tabId);
            }
            return blocked;
        }
    }


    public void forgetPurchasePage(String tabId) {
        synchronized (blockedPurchasePages) {
            blockedPurchasePages.remove(tabId);
        }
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
            if (budget == null) {
                return Optional.empty();
            }
            String hash = BrowserTabControl.urlHash(url);
            if (hash.equals(budget.failedNavigation)) {
                return Optional.of(stop("page_unreachable", "retry_exhausted", "이미 접속하지 못한 주소다."));
            }
            return Optional.ofNullable(budget.refusedAddresses.get(hash));
        }
    }


    /** 거절 목록과 별개로, 원인을 모르는 첫 실패에서 주소를 바꾸거나 검색할 기회를 한 번 준다. */
    public Map<String, Object> alternativeAddress(McpCaller caller, String url) {
        String status = "page_unreachable";
        String message = "주소에 접속하지 못했다. 원인은 확인할 수 없다.";
        Long run = caller.executionId();
        if (run != null) {
            synchronized (budgets) {
                RetryBudget budget = budgets.computeIfAbsent(run, ignored -> new RetryBudget());
                if (budget.failedNavigation == null) {
                    budget.failedNavigation = BrowserTabControl.urlHash(url);
                    return McpToolService.success(JSON.writeValueAsString(Map.of("status", status, "message", message,
                        "reason", "unknown_connection", "remaining_attempts", 1, "retry_after_seconds", 0,
                        "next", ToolFailureText.alternative(status, "같은 주소를 열지 말고 주소를 고치거나 검색으로 한 번만 다시 찾는다").endLine())));
                }
            }
        }
        return stop(status, "retry_exhausted", message);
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


    public Map<String, Object> retry(McpCaller caller, String status, String reason, String message, String next, boolean stopsBrowser, BrowserRetryService service) {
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
