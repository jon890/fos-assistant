package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.domain.MemoryChangeNote;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code memory_remember} 의 인자다. 사용자와 범위를 높이는 칸은 없다. 글의 길이는 도구가 보고 까닭을 알린다.
 *
 * <p>{@code evidence}, {@code sensitive}, {@code archivable}, {@code propose_only} 는 받고 버리는 옛 인자다. 옛 스킬과 옛 도구 정의를 기억하는 모델이 인자
 * 오류를 받지 않게 한다(ADR-20261204 / memory-auto-save).
 *
 * @param summary 매 실행의 요약 구역에 들 한 줄 요약. 주지 않았으면 null 이고, 빈 글이면 요약을 지운다
 * @param memoryId 고칠 기존 항목 번호. 없으면 null
 * @param collection 둘 collection. 없으면 null
 * @param kinds 붙일 커리어 종류. 주지 않았으면 null 이고 지금 종류를 둔다
 * @param changeNote 고칠 때 대화에 보일 바뀐 점 한 줄. 주지 않아도 고친다
 * @param replaces 새 항목이 대신할 옛 항목 번호. 합치기가 아니면 null 이다(docs/features/memory/memory/spec.md 의 REQ6)
 */
public record MemoryRememberArguments(
    @ToolField(minLength = 1, maxLength = McpMemoryRemember.MEMORY_TITLE_MAX, asGiven = true) String title,
    @ToolField(minLength = 1, maxLength = McpMemoryRemember.MEMORY_CONTENT_MAX, asGiven = true) String content,
    @ToolField(maxLength = Memory.SUMMARY_MAX, asGiven = true) @Nullable String summary,
    @ToolField(name = "memory_id") @Nullable Long memoryId,
    @ToolField(asGiven = true) @Nullable String collection,
    @ToolField(value = MemoryKindArguments.DESCRIPTION, minItems = 1, maxItems = MemoryKindArguments.MAX, uniqueItems = true) @Nullable List<MemoryKind> kinds,
    @ToolField(minItems = 1, maxItems = REPLACES_MAX, uniqueItems = true) @Nullable List<Long> replaces,
    @ToolField(name = "change_note", maxLength = MemoryChangeNote.MAX, asGiven = true) @Nullable String changeNote,
    @ToolField(asGiven = true, hidden = true) @Nullable String evidence,
    @ToolField(hidden = true) @Nullable Boolean sensitive,
    @ToolField(hidden = true) @Nullable Boolean archivable,
    @ToolField(name = "propose_only", hidden = true) @Nullable Boolean proposeOnly) {


    /** {@code replaces} 에 줄 수 있는 번호 수의 상한이다. {@code knowledge_write} 와 같다. */
    private static final int REPLACES_MAX = 10;

    public List<Long> replacedIds() {
        return replaces == null ? List.of() : replaces;
    }


    public @Nullable MemoryKinds memoryKinds() {
        return kinds == null ? null : new MemoryKinds(kinds);
    }


    /** 제목, 본문, 요약, 바뀐 점을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryRememberArguments[memoryId=" + memoryId + ", collection=" + collection + ", replaces=" + replaces + "]";
    }
}
