package com.bifos.assistant.mcp.tool.task.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 새 예약 작업의 칸이다. 시각은 {@code cron} 과 {@code fire_at} 가운데 하나만 받는다. 지켜보기는 되풀이해야 해서 {@code cron} 만 받고, 늘 알리므로 {@code notify} 를
 * 받지 않는다. 종료일은 {@code cron} 에만 붙는다. 인용은 지켜보기에만 받는다.
 */
public record TaskCreateArguments(
    @ToolField(minLength = 1, maxLength = TaskToolInput.TITLE_MAX) String title,
    @ToolField(minLength = 1, maxLength = TaskToolInput.INSTRUCTION_MAX) String instruction,
    @ToolField(nulls = ToolField.Nulls.REJECTED) @Nullable String cron,
    @ToolField(name = "fire_at", nulls = ToolField.Nulls.REJECTED) @Nullable String fireAt,
    @ToolField(name = "end_date", value = "되풀이를 끝내는 날(2027-01-10 꼴). 그날까지 실행한다. \"1월 10일까지 매일\" 처럼 기간을 말하면 cron 과 함께 준다. 끝을 말하지 않으면 주지 않는다.",
        pattern = TaskToolInput.DATE, nulls = ToolField.Nulls.REJECTED) @Nullable String endDate,
    @ToolField(name = "notify", nulls = ToolField.Nulls.REJECTED) @Nullable TaskNotify notifyPolicy,
    @ToolField(name = "start_text", minLength = 1, maxLength = TaskToolInput.START_TEXT_MAX, nulls = ToolField.Nulls.REJECTED) @Nullable String startText,
    @ToolField(value = "조건이 맞는지 되풀이해 확인하는 지켜보기면 true. cron 이 있어야 하고 notify 와 start_text 는 주지 않는다.", nulls = ToolField.Nulls.REJECTED) @Nullable Boolean watch,
    @ToolField(name = "request_quotes", value = QUOTES, minItems = 1, maxItems = TaskToolInput.QUOTES_MAX, minLength = 1,
        maxLength = TaskToolInput.INSTRUCTION_MAX, nulls = ToolField.Nulls.REJECTED) @Nullable List<String> requestQuotes,
    @ToolField(name = "write_target", value = WRITE_TARGET, nulls = ToolField.Nulls.REJECTED) @Nullable TaskWriteTarget writeTarget) {


    static final String WRITE_TARGET = "이 작업이 묻지 않고 줄을 더해도 되는 시트 하나. 사용자가 이 예약에 쓰라고 고른 시트만 준다. 지켜보기에는 주지 않는다.";

    static final String QUOTES = "이 대화에서 사용자가 직접 쓴 글을 그대로 옮긴 인용. 지켜보기의 부탁이 앞선 글에 있을 때만 준다. 주지 않으면 서버가 사용자의 이번 글을 붙인다. 보통 예약 작업에는 주지 않는다.";

    public TaskCreateArguments {
        boolean watching = Boolean.TRUE.equals(watch);
        if ((cron == null) == (fireAt == null) || cron == null && endDate != null || watching && (cron == null || notifyPolicy != null || writeTarget != null) || !watching && requestQuotes != null) {
            throw new McpArgumentsRejected();
        }
    }


    public TaskToolInput input() {
        return new TaskToolInput(title, instruction, cron, fireAt, notifyPolicy == null ? null : notifyPolicy.wire(), startText, Boolean.TRUE.equals(watch),
            requestQuotes == null ? List.of() : requestQuotes, List.of(), null, endDate, writeTarget);
    }


    /** 이름과 지시문, 사용자의 말을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskCreateArguments[cron=" + cron + ", fireAt=" + fireAt + ", endDate=" + endDate + ", notify=" + notifyPolicy + ", watch=" + watch + "]";
    }
}
