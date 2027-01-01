package com.bifos.assistant.mcp.tool.report.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code agent_report} 의 인자다. 모르는 키와 틀린 타입은 인자 오류다. 값의 뜻(빈 결과 한 줄, 모르는 {@code state}, 칸 수)은
 * {@code SubtaskReportRules} 가 고칠 방법과 함께 거절하므로 글을 받은 그대로 넘긴다.
 *
 * @param kind 모르는 값은 버리므로 값 목록을 스키마에 두지 않고 설명에만 적는다(spec DECISION39)
 */
public record ReportArguments(
    @ToolField(asGiven = true) @Nullable String kind,
    @ToolField(asGiven = true) @Nullable String basis,
    @Nullable Boolean achieved,
    @ToolField(name = "site_blocked") @Nullable Boolean siteBlocked,
    @ToolField(name = "connection_not_needed") @Nullable Boolean connectionNotNeeded,
    @ToolField(minLength = 1, asGiven = true) String summary,
    @Nullable List<Field> fields,
    @ToolField(name = "next_action") @Nullable NextAction nextAction,
    @Nullable View view,
    @Nullable Boolean steps,
    @Nullable Boolean verified,
    @ToolField(asGiven = true) @Nullable String evidence,
    @ToolField(name = "read_receipt", value = "본 화면의 읽기 번호(read_receipt)가 있으면 그대로 적는다. 번호 확인은 읽은 기록만 뜻하고 일의 결과가 맞는지는 뜻하지 않는다.", asGiven = true)
    @Nullable String readReceipt) {


    /** 받는 칸 수의 겉 상한이다. 보고의 상한(12개)을 넘는 목록은 도구가 "칸을 묶어" 로 거절하도록 여기서는 넉넉히 받는다. */
    private static final int FIELDS_PARSE_MAX = 50;

    public ReportArguments {
        if (fields != null && fields.size() > FIELDS_PARSE_MAX) {
            throw new McpArgumentsRejected();
        }
    }


    /** 필요 없는 연결 카드를 닫아 달라는 보고인가. */
    public boolean closesConnection() {
        return Boolean.TRUE.equals(connectionNotNeeded);
    }


    public SubtaskReport toReport() {
        return new SubtaskReport(kind, basis, summary, fields == null ? List.of() : fields.stream().map(Field::toField).toList(),
            nextAction == null ? null : new SubtaskReport.Link(nextAction.label(), nextAction.url()),
            view == null ? null : new SubtaskReport.Link(view.site(), view.url()), null, null, steps, achieved, siteBlocked, verified, evidence);
    }


    /** 바꾼 칸 하나다. {@code stage} 도 {@code kind} 처럼 모르는 값을 버린다. */
    public record Field(
        @ToolField(asGiven = true) String name,
        @ToolField(asGiven = true) @Nullable String before,
        @ToolField(asGiven = true) @Nullable String after,
        @ToolField(values = {
            "applied", "waiting", "not_yet"}, asGiven = true) String state,
        @ToolField(name = "wait_label", asGiven = true) @Nullable String waitLabel,
        @Nullable Boolean sensitive,
        @ToolField(asGiven = true) @Nullable String stage){

        private SubtaskReport.Field toField() {
            return new SubtaskReport.Field(name, before, after, state, waitLabel, Boolean.TRUE.equals(sensitive), stage);
        }
    }

    /** 사람이 이어서 할 단추다. */
    public record NextAction(@ToolField(asGiven = true) String label, @ToolField(asGiven = true) String url) {
    }

    /** 결과를 보러 갈 사이트다. */
    public record View(@ToolField(asGiven = true) String site, @ToolField(asGiven = true) String url) {
    }
}
