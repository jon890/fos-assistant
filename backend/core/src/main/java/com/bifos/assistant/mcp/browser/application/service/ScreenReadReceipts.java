package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.browser.domain.ScreenReadReceiptScope;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.ToolResultSize;
import com.bifos.assistant.mcp.browser.domain.ScreenReadReceiptStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 모델에 내보낸 화면 읽기 결과의 번호를 짧게 보관한다. 화면의 뜻이나 제출 결과가 맞는지는 모델이 판단한다.
 *
 * <p>본문, 제목, 주소를 저장하지 않는다. 번호를 아는 것만으로는 다른 실행의 기록을 확인할 수 없다. 기록을 잃어도 결과 보고는 그대로 받는다.
 */
@Component
@RequiredArgsConstructor
public class ScreenReadReceipts {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final Duration PREPARE_TTL = Duration.ofSeconds(30);
    static final Duration TTL = Duration.ofMinutes(30);
    static final int MAX_ENTRIES = 1_000;
    static final int MAX_PER_USER = 100;
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern DOCUMENT = Pattern.compile("[0-9a-f]{64}");
    private final Clock clock;
    private final Map<String, Receipt> entries = new LinkedHashMap<>();


    /** 도구 요청의 같은 스레드에만 읽기 준비를 둔다. 요청 끝에서 항상 비운다. */
    private final ThreadLocal<ReadWindow> reading = new ThreadLocal<>();

    private record ReadWindow(ScreenReadReceiptScope scope, String callId, Receipt receipt, String digest) {
    }


    private record Receipt(ScreenReadReceiptScope scope, String tabId, String document, String callId, Instant issuedAt, Long contextLosses) {

        /** 실행이나 문서의 식별 값을 문자열 표현에 남기지 않는다. */
        @Override
        public String toString() {
            return "ScreenReadReceipt";
        }
    }


    /** 읽기 요청에만 준비를 연다. 같은 실행의 다른 도구도 이 번호를 받을 수 없다. */
    public void begin(McpCaller caller) {
        reading.remove();
        try {
            ScreenReadReceiptScope scope = scope(caller);
            if (scope.complete() && validCall(caller.context().toolCallId())) {
                reading.set(new ReadWindow(scope, caller.context().toolCallId(), null, null));
            }
        } catch (RuntimeException ex) {
            // 관측 기록을 만들 수 없으면 원래 읽기만 수행한다.
        }
    }


    public void end() {
        reading.remove();
    }


    /** 화면 읽기 결과를 아직 가리기 전이다. 원문 대신 지문만 현재 요청 안에 맡긴다. */
    public String prepare(McpCaller caller, ScreenRead screen, String result) {
        ReadWindow window = reading.get();
        if (window == null) {
            return result;
        }
        try {
            if (!sameCall(window, caller)) {
                end();
                return result;
            }
            reading.set(new ReadWindow(window.scope(), window.callId(), null, null));
            if (!eligible(caller, screen, result)) {
                return result;
            }
            var body = JSON.readTree(result);
            if (!(body instanceof ObjectNode fields) || !"ok".equals(fields.path("status").asString(""))
                || !fields.path("page_text").isString() || fields.path("page_text").asString().isBlank()
                || !fields.path("page_text").asString().equals(screen.read().text()) || fields.path("links_truncated").asBoolean(false)) {
                return result;
            }
            String tab = screen.tabId();
            String document = screen.read().document();
            if (tab == null || tab.isBlank() || tab.length() > 128 || document == null || !DOCUMENT.matcher(document).matches()) {
                return result;
            }
            Receipt receipt = new Receipt(window.scope(), tab, document, window.callId(), clock.instant(), caller.context().contextLosses());
            reading.set(new ReadWindow(window.scope(), window.callId(), receipt, Sha256.hex(result)));
        } catch (RuntimeException ex) {
            end();
        }
        return result;
    }


    private static boolean eligible(McpCaller caller, ScreenRead screen, String result) {
        return !caller.fromUnattendedWork() && screen != null && screen.read().status() == PageReadStatus.OK
            && !screen.read().paymentScreen() && !screen.read().authenticationRequired() && !screen.read().textTruncated()
            && !screen.read().elementsTruncated() && screen.unreadFrames().isEmpty() && !screen.textRest().changed() && !screen.textRest().restarted()
            && screen.textRest().before().isEmpty() && ToolResultSize.overLimit(result) <= 0;
    }


    /** 마지막 가리기를 지난 응답이 준비한 글과 같을 때만 번호를 낸다. 가리기가 번호까지 바꾸면 번호 없이 안전한 원래 응답을 유지한다. */
    public String finish(McpCaller caller, String result, UnaryOperator<String> mask) {
        ReadWindow window = reading.get();
        end();
        try {
            if (window == null || window.receipt() == null || !sameCall(window, caller)
                || !window.receipt().issuedAt().plus(PREPARE_TTL).isAfter(clock.instant()) || clock.instant().isBefore(window.receipt().issuedAt())
                || !Sha256.hex(result).equals(window.digest())) {
                return result;
            }
            var body = JSON.readTree(result);
            if (!(body instanceof ObjectNode fields) || fields.has("read_receipt")) {
                return result;
            }
            String token = UUID.randomUUID().toString().replace("-", "");
            fields.put("read_receipt", token);
            String withReceipt = JSON.writeValueAsString(fields);
            if (ToolResultSize.overLimit(withReceipt) > 0 || !withReceipt.equals(mask.apply(withReceipt))) {
                return result;
            }
            Receipt receipt = window.receipt();
            return remember(token, receipt.scope(), receipt.tabId(), receipt.document(), receipt.callId(), receipt.contextLosses())
                ? withReceipt : result;
        } catch (RuntimeException ex) {
            // 예외 글에 화면 내용이 섞일 수 있어 남기지 않는다.
            return result;
        }
    }


    private static boolean sameCall(ReadWindow window, McpCaller caller) {
        return window.scope().equals(scope(caller)) && window.callId().equals(caller.context().toolCallId());
    }


    /** 보고를 받아 저장한 실행에서만 호출한다. 없는 번호나 다른 사람의 번호는 같은 결과다. */
    public ScreenReadReceiptStatus observe(McpCaller caller, String token) {
        if (token == null || token.isBlank()) {
            return ScreenReadReceiptStatus.MISSING;
        }
        try {
            return observe(scope(caller), token, caller.context().toolCallId(), caller.context().contextLosses());
        } catch (RuntimeException ex) {
            return ScreenReadReceiptStatus.UNAVAILABLE;
        }
    }


    synchronized boolean remember(String token, ScreenReadReceiptScope scope, String tab, String document, String callId, Long losses) {
        if (scope == null || !scope.complete() || tab == null || tab.isBlank() || tab.length() > 128
            || document == null || !DOCUMENT.matcher(document).matches() || !validCall(callId) || !TOKEN.matcher(token).matches() || entries.containsKey(token)) {
            return false;
        }
        Instant now = clock.instant();
        entries.values().removeIf(receipt -> expired(receipt, now));
        long ownCount = entries.values().stream().filter(receipt -> scope.userId().equals(receipt.scope().userId())).count();
        if (ownCount >= MAX_PER_USER) {
            entries.entrySet().stream().filter(entry -> scope.userId().equals(entry.getValue().scope().userId()))
                .findFirst().map(Map.Entry::getKey).ifPresent(entries::remove);
        }
        entries.put(token, new Receipt(scope, tab, document, callId, now, losses));
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(entries.keySet().iterator().next());
        }
        return true;
    }


    synchronized ScreenReadReceiptStatus observe(ScreenReadReceiptScope scope, String token, String reportCallId, Long losses) {
        if (token == null || token.isBlank()) {
            return ScreenReadReceiptStatus.MISSING;
        }
        if (scope == null || !scope.complete() || !TOKEN.matcher(token).matches()) {
            return ScreenReadReceiptStatus.UNAVAILABLE;
        }
        Receipt receipt = entries.get(token);
        if (receipt == null || !receipt.scope().equals(scope) || reportCallId == null || reportCallId.isBlank()
            || receipt.callId().equals(reportCallId)) {
            return ScreenReadReceiptStatus.UNAVAILABLE;
        }
        if (expired(receipt, clock.instant()) || (receipt.contextLosses() != null && losses != null && !Objects.equals(receipt.contextLosses(), losses))) {
            return ScreenReadReceiptStatus.STALE;
        }
        return ScreenReadReceiptStatus.MATCHED;
    }


    private static boolean validCall(String value) {
        return value != null && !value.isBlank() && value.length() <= 128;
    }


    private static boolean expired(Receipt receipt, Instant now) {
        return !receipt.issuedAt().plus(TTL).isAfter(now) || now.isBefore(receipt.issuedAt());
    }


    private static ScreenReadReceiptScope scope(McpCaller caller) {
        return new ScreenReadReceiptScope(caller.user().id(), caller.executionId(), caller.originExecution().conversationId(),
            caller.originExecution().agentId(), caller.context().rootSessionId(), caller.context().sessionId(), caller.browserKey());
    }
}
