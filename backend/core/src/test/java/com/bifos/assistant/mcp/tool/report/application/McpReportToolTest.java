package com.bifos.assistant.mcp.tool.report.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Clock;
import com.bifos.assistant.mcp.browser.application.service.ScreenReadReceipts;
import com.bifos.assistant.mcp.browser.domain.ScreenReadReceiptStatus;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReportRules;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code agent_report} 의 인자를 보고로 옮기는 것과 결과의 모양을 본다. 저장과 권한은 app 의 {@code McpReportToolTest} 가 본다. */
class McpReportToolTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final WorkViews works = mock();
    private final McpCaller caller = mock(RETURNS_DEEP_STUBS);
    private final ScreenReadReceipts receipts = mock();
    private final McpToolRegistry registry = TestToolCatalogs.registryOf(new McpReportTool(works, receipts));


    @Test
    @DisplayName("빈 결과 한 줄과 모르는 state 는 인자 오류로 막지 않고 받은 그대로 보고 규칙에 넘겨, 고칠 방법이 든 INVALID_REPORT 로 답한다")
    void leavesMeaningToReportRules() {
        when(works.recordReport(any(), any(), any(), anyBoolean())).thenReturn(ReportOutcome.invalid("고칠 곳"));

        McpToolResult result = report("""
            {"summary": "", "kind": " Shopping ", "fields": [{"name": "칸", "state": "done", "wait_label": " "}], "view": {"site": "", "url": " "}}""");

        ArgumentCaptor<SubtaskReport> raw = ArgumentCaptor.captor();
        verify(works).recordReport(any(), any(), raw.capture(), eq(false));
        assertThat(raw.getValue()).isEqualTo(new SubtaskReport(" Shopping ", null, "",
            List.of(new SubtaskReport.Field("칸", null, null, "done", " ", false, null)), null, new SubtaskReport.Link("", " "), null, null, false, null, false));
        assertThat(result.error()).isTrue();
        JsonNode body = JSON.readTree(result.text());
        assertThat(body.propertyNames()).containsExactly("code", "message", "next");
        assertThat(body.path("code").asString()).isEqualTo("INVALID_REPORT");
        assertThat(body.path("message").asString()).isEqualTo("고칠 곳");
        assertThat(body.path("next").asString()).contains("고쳐서 agent_report 를 다시 부른다");
    }


    @Test
    @DisplayName("확인 여부와 본 근거는 비우면 null 이고, 적으면 그대로 보고에 옮긴다")
    void passesVerification() {
        when(works.recordReport(any(), any(), any(), anyBoolean())).thenReturn(ReportOutcome.saved());

        report("{\"summary\": \"응모했다\", \"verified\": false, \"evidence\": \"내 응모가 열리지 않음\"}");
        report("{\"summary\": \"조사했다\", \"verified\": null}");

        ArgumentCaptor<SubtaskReport> raw = ArgumentCaptor.captor();
        verify(works, times(2)).recordReport(any(), any(), raw.capture(), eq(false));
        assertThat(raw.getAllValues()).extracting(SubtaskReport::verified, SubtaskReport::evidence)
            .containsExactly(tuple(false, "내 응모가 열리지 않음"), tuple(null, null));
    }


    @Test
    @DisplayName("저장하면 saved 만, 연결 카드만 닫으면 saved 거짓과 안내를 돌려준다")
    void answersSavedOrClosed() {
        when(works.recordReport(any(), any(), any(), eq(false))).thenReturn(ReportOutcome.saved());
        when(works.recordReport(any(), any(), any(), eq(true))).thenReturn(ReportOutcome.connectionClosed());

        assertThat(report("{\"summary\": \"끝\", \"achieved\": null}").text()).isEqualTo("{\"saved\":true}");
        assertThat(report("{\"summary\": \"끝\", \"connection_not_needed\": true}").text())
            .isEqualTo("{\"saved\":false,\"note\":\"필요 없는 연결 카드를 닫았다. 결과는 답 글로 돌려준다\"}");
    }


    @Test
    @DisplayName("화면 읽기 번호의 확인 결과는 보고를 바꾸거나 다시 시키지 않는다")
    void returnsReceiptObservationAfterSavedReport() {
        when(works.recordReport(any(), any(), any(), anyBoolean())).thenReturn(ReportOutcome.saved());
        when(receipts.observe(eq(caller), eq("unknown"))).thenReturn(ScreenReadReceiptStatus.UNAVAILABLE);
        JsonNode result = JSON.readTree(report("""
            {"summary":"접수 확인", "verified":true, "evidence":"접수됨", "read_receipt":"unknown"}
            """).text());
        assertThat(result.path("saved").asBoolean()).isTrue();
        assertThat(result.path("read_receipt_status").asString()).isEqualTo("UNAVAILABLE");
        ArgumentCaptor<SubtaskReport> raw = ArgumentCaptor.captor();
        verify(works).recordReport(any(), any(), raw.capture(), eq(false));
        assertThat(raw.getValue().verified()).isTrue();
        assertThat(raw.getValue().evidence()).isEqualTo("접수됨");
    }


    @Test
    @DisplayName("내장 하위 session 에서는 읽기 번호를 제시해도 보고나 확인을 할 수 없다")
    void rejectsNestedSessionBeforeCheckingReceipt() {
        when(caller.context().sessionId()).thenReturn("child");
        when(caller.context().rootSessionId()).thenReturn("root");
        McpToolResult result = registry.call(McpToolName.AGENT_REPORT, caller,
            JSON.readTree("{\"summary\":\"끝\",\"read_receipt\":\"unknown\"}"));
        assertThat(result.error()).isTrue();
        verifyNoInteractions(works, receipts);
    }


    @Test
    @DisplayName("같은 읽기 번호가 확인되어도 완료 문구와 이번 신청을 찾지 못한 목록을 결과 판단으로 대신하지 않는다")
    void keepsModelJudgementWithMatchedReceipt() {
        ScreenReadReceipts actual = new ScreenReadReceipts(Clock.systemUTC());
        McpToolRegistry actualRegistry = TestToolCatalogs.registryOf(new McpReportTool(works, actual));
        when(works.recordReport(any(), any(), any(), anyBoolean())).thenReturn(ReportOutcome.saved());
        when(caller.user().id()).thenReturn(1L);
        when(caller.executionId()).thenReturn(2L);
        when(caller.originExecution().conversationId()).thenReturn(3L);
        when(caller.originExecution().agentId()).thenReturn(4L);
        when(caller.browserKey()).thenReturn(new BrowserKey(1L, "work"));
        when(caller.context().rootSessionId()).thenReturn("root");
        when(caller.context().sessionId()).thenReturn("root");

        when(caller.context().toolCallId()).thenReturn("read1");
        String completion = readReceipt(actual, "완료 문구", "a".repeat(64));
        when(caller.context().toolCallId()).thenReturn("report1");
        var completed = JSON.createObjectNode().put("summary", "완료 문구 확인, 볼 내역 없음").put("verified", true)
            .put("evidence", "완료 문구를 봄, 내역 확인 아님").put("read_receipt", completion);
        assertThat(JSON.readTree(actualRegistry.call(McpToolName.AGENT_REPORT, caller, completed).text())
            .path("read_receipt_status").asString()).isEqualTo("MATCHED");

        when(caller.context().toolCallId()).thenReturn("read2");
        String partial = readReceipt(actual, "지난 신청 한 건", "b".repeat(64));
        when(caller.context().toolCallId()).thenReturn("report2");
        var unchecked = JSON.createObjectNode().put("summary", "이번 신청은 확인하지 못함").put("verified", false)
            .put("evidence", "다른 신청만 보임").put("read_receipt", partial);
        assertThat(JSON.readTree(actualRegistry.call(McpToolName.AGENT_REPORT, caller, unchecked).text())
            .path("read_receipt_status").asString()).isEqualTo("MATCHED");

        ArgumentCaptor<SubtaskReport> raw = ArgumentCaptor.captor();
        verify(works, times(2)).recordReport(any(), any(), raw.capture(), eq(false));
        assertThat(raw.getAllValues()).extracting(SubtaskReport::verified, SubtaskReport::evidence)
            .containsExactly(tuple(true, "완료 문구를 봄, 내역 확인 아님"), tuple(false, "다른 신청만 보임"));
        assertThat(raw.getAllValues().get(1).undone()).isFalse();
    }


    private String readReceipt(ScreenReadReceipts actual, String pageText, String document) {
        var page = new PageRead(PageReadStatus.OK, "example.com", "응모", pageText, false, List.of(), false, document);
        String body = JSON.writeValueAsString(JSON.createObjectNode().put("status", "ok").put("page_text", pageText));
        actual.begin(caller);
        String prepared = actual.prepare(caller, new ScreenRead("tab", page, null), body);
        return JSON.readTree(actual.finish(caller, prepared, value -> value)).path("read_receipt").asString();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{}", "{\"summary\": 1}", "{\"summary\": \"끝\", \"extra\": 1}", "{\"summary\": \"끝\", \"achieved\": \"yes\"}",
        "{\"summary\": \"끝\", \"fields\": [{\"name\": \"칸\"}]}", "{\"summary\": \"끝\", \"view\": {\"label\": \"곳\", \"url\": \"https://example.com\"}}"})
    @DisplayName("빠진 필수 칸, 모르는 키, 틀린 타입은 인자 오류다")
    void rejectsWrongShape(String arguments) {
        assertThatThrownBy(() -> report(arguments)).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("칸이 50개를 넘으면 인자 오류이고, 50개까지는 보고 규칙이 줄이라고 답하게 넘긴다")
    void limitsParsedFields() {
        when(works.recordReport(any(), any(), any(), anyBoolean())).thenReturn(ReportOutcome.invalid("칸을 묶어"));
        String field = "{\"name\": \"칸\", \"state\": \"applied\"}";

        assertThat(report("{\"summary\": \"끝\", \"fields\": [" + String.join(",", Collections.nCopies(50, field)) + "]}").error()).isTrue();
        assertThatThrownBy(() -> report("{\"summary\": \"끝\", \"fields\": [" + String.join(",", Collections.nCopies(51, field)) + "]}"))
            .isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("모델에게 알리는 칸의 상태와 실패한 보고의 글자 수가 보고 규칙과 같다")
    void announcesReportRules() {
        McpToolDefinition definition = TestToolCatalogs.definition(registry, McpToolName.AGENT_REPORT);

        assertThat(definition.inputSchema().properties().get("fields").items().properties().get("state").values()).isEqualTo(SubtaskReport.STATES);
        assertThat(definition.inputSchema().required()).containsExactly("summary");
        assertThat(definition.description()).contains("summary 를 " + SubtaskReportRules.UNACHIEVED_SUMMARY_MAX_CHARS + "자 안으로");
    }


    private McpToolResult report(String arguments) {
        when(caller.context().sessionId()).thenReturn("root");
        when(caller.context().rootSessionId()).thenReturn("root");
        return registry.call(McpToolName.AGENT_REPORT, caller, JSON.readTree(arguments));
    }
}
