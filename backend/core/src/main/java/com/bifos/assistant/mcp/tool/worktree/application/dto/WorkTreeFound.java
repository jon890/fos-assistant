package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code work_tree_list} 가 찾은 작업이다.
 *
 * @param more 상한을 넘어 주지 못한 수. 넘지 않았으면 null
 * @param finishedRange 완료 작업을 찾은 범위. 완료를 찾지 않았으면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkTreeFound(List<WorkTreeEntry> items, @Nullable Integer more, @JsonProperty("finished_range") @Nullable Range finishedRange)
    implements
        WorkTreeReply {

    public record Range(LocalDate from, LocalDate to) {
    }
}
