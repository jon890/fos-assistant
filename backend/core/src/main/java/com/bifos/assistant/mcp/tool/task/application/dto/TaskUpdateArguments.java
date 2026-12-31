package com.bifos.assistant.mcp.tool.task.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 예약 작업에서 바꿀 칸이다. 준 칸만 바꾼다. 바꿀 칸이 하나는 있어야 하고, 인용은 지시문을 바꿀 때만 받는다.
 *
 * @param endDate 빈 글이면 저장한 종료일을 지운다
 * @param startText 빈 글이면 저장한 시작 글을 지운다
 * @param baseHash 읽은 지시문의 지문. 바꿀 칸으로 세지 않는다
 */
public record TaskUpdateArguments(
    @ToolField(TaskRefArguments.TASK) String task,
    @ToolField(minLength = 1, maxLength = TaskToolInput.TITLE_MAX, nulls = ToolField.Nulls.REJECTED) @Nullable String title,
    @ToolField(minLength = 1, maxLength = TaskToolInput.INSTRUCTION_MAX, nulls = ToolField.Nulls.REJECTED) @Nullable String instruction,
    @ToolField(nulls = ToolField.Nulls.REJECTED) @Nullable String cron,
    @ToolField(name = "fire_at", nulls = ToolField.Nulls.REJECTED) @Nullable String fireAt,
    @ToolField(name = "end_date", value = "되풀이를 끝내는 날(2027-01-10 꼴). 그날까지 실행한다. 끝난 작업도 뒤로 미루면 다시 돈다. 빈 글이면 종료일을 지워 끝없이 되풀이한다. 종료일을 바꾸라는 말이 없으면 주지 않는다.",
        asGiven = true, nulls = ToolField.Nulls.REJECTED) @Nullable String endDate,
    @ToolField(name = "notify", nulls = ToolField.Nulls.REJECTED) @Nullable TaskNotify notifyPolicy,
    @ToolField(name = "start_text", maxLength = TaskToolInput.START_TEXT_MAX, asGiven = true, nulls = ToolField.Nulls.REJECTED) @Nullable String startText,
    @ToolField(name = "request_quotes", value = TaskCreateArguments.QUOTES, minItems = 1, maxItems = TaskToolInput.QUOTES_MAX, minLength = 1,
        maxLength = TaskToolInput.INSTRUCTION_MAX, nulls = ToolField.Nulls.REJECTED) @Nullable List<String> requestQuotes,
    @ToolField(name = "drop_request_ids", value = "저장한 부탁에서 뺄 글의 id. 지켜보기에만 준다.", minItems = 1, maxItems = TaskToolInput.REQUESTS_MAX,
        nulls = ToolField.Nulls.REJECTED) @Nullable List<Long> dropRequestIds,
    @ToolField(name = "base_hash", value = "task_read 결과의 base_hash. instruction 이나 write_target 을 바꿀 때 꼭 준다.", nulls = ToolField.Nulls.REJECTED) @Nullable String baseHash,
    @ToolField(name = "write_target", value = TaskCreateArguments.WRITE_TARGET, nulls = ToolField.Nulls.REJECTED) @Nullable TaskWriteTarget writeTarget) {

    public TaskUpdateArguments {
        startText = startText == null ? null : startText.strip();
        endDate = endDate == null ? null : endDate.strip();
        if (startText != null && startText.codePointCount(0, startText.length()) > TaskToolInput.START_TEXT_MAX
            || cron != null && fireAt != null || fireAt != null && endDate != null || instruction == null && requestQuotes != null
            || title == null && instruction == null && cron == null && fireAt == null && endDate == null && notifyPolicy == null && startText == null && dropRequestIds == null && writeTarget == null) {
            throw new McpArgumentsRejected();
        }
    }


    public TaskToolInput changes() {
        return new TaskToolInput(title, instruction, cron, fireAt, notifyPolicy == null ? null : notifyPolicy.wire(), startText, false,
            requestQuotes == null ? List.of() : requestQuotes, dropRequestIds == null ? List.of() : dropRequestIds, baseHash, endDate, writeTarget);
    }


    /** 이름과 지시문, 사용자의 말을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskUpdateArguments[cron=" + cron + ", fireAt=" + fireAt + ", endDate=" + endDate + ", notify=" + notifyPolicy + ", dropRequestIds=" + dropRequestIds + "]";
    }
}
