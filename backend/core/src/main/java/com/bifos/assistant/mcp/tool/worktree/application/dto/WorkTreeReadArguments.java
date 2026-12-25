package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * {@code work_tree_read} 의 인자다.
 *
 * @param key 작업 열쇠
 * @param day 완료 작업의 끝난 날. 목록이 준 값이다. null 이면 최근 범위에서 찾는다
 * @param link 그 작업의 링크 하나. null 이면 단계와 링크 목록을 준다
 */
public record WorkTreeReadArguments(
    @ToolField(minLength = 1, maxLength = 200) String key,
    @Nullable LocalDate day,
    @ToolField(minLength = 1, maxLength = 200) @Nullable String link) {
}
