package com.bifos.assistant.mcp.browser.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.ToolResultSize;
import com.bifos.assistant.mcp.browser.domain.ScreenReadReceiptStatus;
import com.bifos.assistant.mcp.browser.domain.ScreenReadReceiptScope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ScreenReadReceiptsTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String DOC = "a".repeat(64);
    private static final String TOKEN = "1".repeat(32);
    private static final ScreenReadReceiptScope OWN = new ScreenReadReceiptScope(1L, 2L, 3L, 4L, "root", "session", new BrowserKey(1L, "work"));
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Clock clock = mock(Clock.class);
    private final ScreenReadReceipts receipts = new ScreenReadReceipts(clock);


    @Test
    @DisplayName("읽은 실행과 사용자, 대화, 에이전트, session, 브라우저가 모두 같은 보고만 읽기 번호를 확인한다")
    void isolatesScope() {
        when(clock.instant()).thenReturn(NOW);
        assertThat(receipts.remember(TOKEN, OWN, "tab", DOC, "read", 0L)).isTrue();
        assertThat(receipts.observe(OWN, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.MATCHED);
        assertThat(receipts.observe(OWN, TOKEN, "report-again", 0L)).isEqualTo(ScreenReadReceiptStatus.MATCHED);
        assertThat(receipts.observe(OWN, TOKEN, "read", 0L)).isEqualTo(ScreenReadReceiptStatus.UNAVAILABLE);
        List<ScreenReadReceiptScope> others = List.of(
            new ScreenReadReceiptScope(9L, 2L, 3L, 4L, "root", "session", new BrowserKey(9L, "work")),
            new ScreenReadReceiptScope(1L, 8L, 3L, 4L, "root", "session", OWN.browser()),
            new ScreenReadReceiptScope(1L, 2L, 8L, 4L, "root", "session", OWN.browser()),
            new ScreenReadReceiptScope(1L, 2L, 3L, 8L, "root", "session", OWN.browser()),
            new ScreenReadReceiptScope(1L, 2L, 3L, 4L, "other", "session", OWN.browser()),
            new ScreenReadReceiptScope(1L, 2L, 3L, 4L, "root", "other", OWN.browser()),
            new ScreenReadReceiptScope(1L, 2L, 3L, 4L, "root", "session", new BrowserKey(1L, "other")));
        assertThat(others).allSatisfy(scope -> assertThat(receipts.observe(scope, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.UNAVAILABLE));
        assertThat(receipts.observe(OWN, "2".repeat(32), "report", 0L)).isEqualTo(ScreenReadReceiptStatus.UNAVAILABLE);
        assertThat(receipts.observe(OWN, null, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.MISSING);
    }


    @Test
    @DisplayName("문서마다 서로 다른 번호를 주며 같은 번호의 읽기 기록을 다른 문서로 덮지 않는다")
    void preventsReplacingReceipt() {
        when(clock.instant()).thenReturn(NOW);
        assertThat(receipts.remember(TOKEN, OWN, "A", DOC, "read", 0L)).isTrue();
        assertThat(receipts.remember(TOKEN, OWN, "B", "b".repeat(64), "read-other", 0L)).isFalse();
        assertThat(receipts.remember("2".repeat(32), OWN, "B", "b".repeat(64), "read-other", 0L)).isTrue();
        assertThat(receipts.remember("3".repeat(32), OWN, "A", "not-a-document", "read", 0L)).isFalse();
        assertThat(receipts.observe(OWN, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.MATCHED);
    }


    @Test
    @DisplayName("유효 기한과 대화 유실이 확인된 번호는 오래된 읽기로만 답한다")
    void separatesStaleFromUnavailable() {
        when(clock.instant()).thenReturn(NOW);
        receipts.remember(TOKEN, OWN, "A", DOC, "read", 0L);
        assertThat(receipts.observe(OWN, TOKEN, "report", 1L)).isEqualTo(ScreenReadReceiptStatus.STALE);
        when(clock.instant()).thenReturn(NOW.plus(ScreenReadReceipts.TTL));
        assertThat(receipts.observe(OWN, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.STALE);
        assertThat(new ScreenReadReceipts(clock).observe(OWN, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.UNAVAILABLE);
    }


    @Test
    @DisplayName("한 사용자의 번호가 상한을 넘으면 그 사용자 번호만 먼저 버린다")
    void boundsPerUser() {
        when(clock.instant()).thenReturn(NOW);
        ScreenReadReceiptScope other = new ScreenReadReceiptScope(7L, 2L, 3L, 4L, "root", "session", new BrowserKey(7L, "work"));
        receipts.remember(TOKEN, other, "A", DOC, "read", 0L);
        for (int index = 0; index <= ScreenReadReceipts.MAX_PER_USER; index++) {
            receipts.remember("%032x".formatted(index), OWN, "A", DOC, "read", 0L);
        }
        assertThat(receipts.observe(OWN, "%032x".formatted(0), "report", 0L)).isEqualTo(ScreenReadReceiptStatus.UNAVAILABLE);
        assertThat(receipts.observe(other, TOKEN, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.MATCHED);
    }


    @Test
    @DisplayName("온전한 읽기 결과에만 임의 번호를 붙이고 가린 글, 실패, 빈 글, 긴 결과에는 붙이지 않는다")
    void attachesOnlyReturnedContent() throws InterruptedException {
        when(clock.instant()).thenReturn(NOW);
        McpCaller caller = mock(RETURNS_DEEP_STUBS);
        when(caller.user().id()).thenReturn(1L);
        when(caller.executionId()).thenReturn(2L);
        when(caller.originExecution().conversationId()).thenReturn(3L);
        when(caller.originExecution().agentId()).thenReturn(4L);
        when(caller.browserKey()).thenReturn(OWN.browser());
        when(caller.context()).thenReturn(new McpCallContext("root", "session", "read", 0L));
        PageRead page = new PageRead(PageReadStatus.OK, "example.com", "제목", "접수됨", false, List.of(), false, DOC);
        ScreenRead screen = new ScreenRead("A", page, null);
        String content = "{\"status\":\"ok\",\"page_text\":\"접수됨\"}";
        var result = JSON.readTree(prepare(caller, screen, content));
        String token = result.path("read_receipt").asString();
        assertThat(token).matches("[0-9a-f]{32}");
        assertThat(result.path("page_text").asString()).isEqualTo("접수됨");
        assertThat(receipts.observe(OWN, token, "report", 0L)).isEqualTo(ScreenReadReceiptStatus.MATCHED);
        assertThat(prepare(caller, screen, "{\"status\":\"ok\",\"page_text\":\"가림\"}")).doesNotContain("read_receipt");
        assertThat(prepare(caller, screen, "{\"status\":\"ok\",\"page_text\":\"\"}")).doesNotContain("read_receipt");
        assertThat(prepare(caller, new ScreenRead("A", PageRead.failed(PageReadStatus.UNKNOWN_TAB), null), content)).isEqualTo(content);
        assertThat(prepare(caller, screen, content.substring(0, content.length() - 1) + ",\"extra\":\"" + "a".repeat(48_000) + "\"}"))
            .doesNotContain("read_receipt");
        String prefix = content.substring(0, content.length() - 1) + ",\"extra\":\"";
        String nearLimit = prefix + "a".repeat(-ToolResultSize.overLimit(prefix + "\"}") - 1) + "\"}";
        assertThat(ToolResultSize.overLimit(nearLimit)).isLessThanOrEqualTo(0);
        assertThat(prepare(caller, screen, nearLimit)).isEqualTo(nearLimit);

        receipts.begin(caller);
        receipts.prepare(caller, screen, content);
        receipts.end();
        assertThat(receipts.finish(caller, content, value -> value)).isEqualTo(content);
        receipts.begin(caller);
        receipts.prepare(caller, screen, content);
        AtomicReference<String> otherThread = new AtomicReference<>();
        Thread.ofVirtual().start(() -> otherThread.set(receipts.finish(caller, content, value -> value))).join();
        assertThat(otherThread.get()).isEqualTo(content);
        assertThat(receipts.finish(caller, content, value -> value)).contains("read_receipt");
        receipts.begin(caller);
        receipts.prepare(caller, screen, content);
        receipts.begin(caller);
        assertThat(receipts.finish(caller, content, value -> value)).isEqualTo(content);
        receipts.begin(caller);
        receipts.prepare(caller, screen, content);
        when(caller.context()).thenReturn(new McpCallContext("root", "different", "read", 0L));
        assertThat(receipts.finish(caller, content, value -> value)).isEqualTo(content);
    }


    private String prepare(McpCaller caller, ScreenRead screen, String content) {
        receipts.begin(caller);
        String before = receipts.prepare(caller, screen, content);
        assertThat(before).isEqualTo(content);
        return receipts.finish(caller, before, value -> value);
    }
}
