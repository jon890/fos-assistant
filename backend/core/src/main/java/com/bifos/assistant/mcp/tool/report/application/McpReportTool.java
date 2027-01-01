package com.bifos.assistant.mcp.tool.report.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.service.ScreenReadReceipts;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.report.application.dto.ReportArguments;
import com.bifos.assistant.mcp.tool.report.application.dto.ReportFailure;
import com.bifos.assistant.mcp.tool.report.application.dto.ReportResult;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/**
 * 맡은 에이전트가 일을 끝내거나 멈추기 직전에 남기는 결과 보고 도구 {@code agent_report} 다(docs/features/agent/multi-task-card/design.md 의
 * 「맡은 에이전트의 결과 보고(PR2)」). 인자와 결과는 실행 기록에 남지 않는다({@code WithheldToolContent}).
 *
 * <p>하위 작업 자신의 실행만 보고한다. Hermes 내장 하위 에이전트는 자기 session 이 하위 작업 실행에 묶여 같은 실행으로 풀리므로, 루트 session 에서 부른
 * 호출만 받아 보고를 덮지 못하게 한다(spec DECISION55).
 */
@Component
@RequiredArgsConstructor
public class McpReportTool implements McpTool<ReportArguments> {
    private final WorkViews works;
    private final ScreenReadReceipts readReceipts;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_REPORT;
    }


    @Override
    public int order() {
        return 100;
    }


    @Override
    public Class<ReportArguments> arguments() {
        return ReportArguments.class;
    }


    /** 보고를 저장하고 결과를 돌려준다. */
    @Override
    public McpToolResult call(McpCaller caller, ReportArguments arguments) {
        ReportOutcome outcome = Objects.equals(caller.context().sessionId(), caller.context().rootSessionId())
            ? works.recordReport(caller.user().id(), caller.executionId(), arguments.toReport(), arguments.closesConnection())
            : ReportOutcome.notSubtask();
        return switch (outcome.kind()) {
            case SAVED -> McpToolResult.json(new ReportResult(true, null, arguments.readReceipt() == null && arguments.verified() == null
                ? null : readReceipts.observe(caller, arguments.readReceipt())));
            case CONNECTION_CLOSED -> McpToolResult.json(new ReportResult(false, "필요 없는 연결 카드를 닫았다. 결과는 답 글로 돌려준다"));
            case NOT_SUBTASK -> failed(ReportFailure.Code.NOT_ALLOWED, outcome.message(), "결과는 답 글로 돌려준다");
            case INVALID -> failed(ReportFailure.Code.INVALID_REPORT, outcome.message(), "고쳐서 agent_report 를 다시 부른다");
        };
    }


    private static McpToolResult failed(ReportFailure.Code code, String message, String next) {
        return McpToolResult.failed(new ReportFailure(code, message), ToolFailureText.alternative(message, next));
    }
}
