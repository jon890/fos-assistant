package com.bifos.assistant.mcp.tool.knowledge.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.registry.domain.ToolField.Nulls;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.domain.MemoryChangeNote;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code knowledge_write} 의 인자다. 새 문서는 {@code document_key} 가, 고치기는 {@code memory_id} 가 있다. 범위와 사용자를 받는 칸이 없어 모델이 남의 문서를 고르는 길이 없다.
 *
 * @param summary 매 대화에 보일 한 줄 요약. 빈 글이면 요약을 지우고, null 이면 지금 요약을 둔다. 길이는 도구가 보고 까닭을 알린다
 * @param collection 새 문서를 둘 영역. null 이면 개인 지식이다. 그 실행이 받는 영역인지는 도구가 본다
 * @param kinds 붙일 커리어 종류. null 이면 지금 종류를 둔다
 * @param changeNote 고칠 때 대화에 보일 바뀐 점 한 줄. 주지 않아도 고친다
 * @param replaces 새 문서가 합쳐 대신할 옛 문서 번호. 합치기가 아니면 null 이다
 * @param proposeOnly 받고 버리는 옛 인자다. 옛 스킬과 옛 도구 정의를 기억하는 모델이 인자 오류를 받지 않게 한다(ADR-20261204 / memory-auto-save)
 */
public record KnowledgeWriteArguments(
    @ToolField(name = "document_key", pattern = DOCUMENT_KEY, nulls = Nulls.REJECTED) @Nullable String documentKey,
    @ToolField(minLength = 1, maxLength = TITLE_MAX) String title,
    @ToolField(minLength = 1, maxLength = MemoryHeldRevisions.KNOWLEDGE_CONTENT_MAX) String content,
    @ToolField(maxLength = Memory.SUMMARY_MAX, asGiven = true, nulls = Nulls.REJECTED) @Nullable String summary,
    @ToolField(name = "memory_id", nulls = Nulls.REJECTED) @Nullable Long memoryId,
    @ToolField(asGiven = true, nulls = Nulls.REJECTED) @Nullable String collection,
    @ToolField(value = MemoryKindArguments.DESCRIPTION, minItems = 1, maxItems = MemoryKindArguments.MAX, uniqueItems = true) @Nullable List<MemoryKind> kinds,
    @ToolField(minItems = 1, maxItems = REPLACES_MAX, uniqueItems = true) @Nullable List<Long> replaces,
    @ToolField(name = "change_note", maxLength = MemoryChangeNote.MAX, asGiven = true, nulls = Nulls.REJECTED) @Nullable String changeNote,
    @ToolField(name = "propose_only", hidden = true, nulls = Nulls.REJECTED) @Nullable Boolean proposeOnly) {


    /** 문서 key 의 모양이다. 문서 API와 같다. */
    private static final String DOCUMENT_KEY = "[a-z0-9][a-z0-9-]{0,127}";
    private static final int TITLE_MAX = 200;
    /** {@code memory_remember} 와 같다. */
    private static final int REPLACES_MAX = 10;

    /** @throws McpArgumentsRejected 새 문서인지 고치기인지 정할 수 없을 때 */
    public KnowledgeWriteArguments {
        if ((documentKey == null) == (memoryId == null)) {
            throw new McpArgumentsRejected();
        }
    }


    public List<Long> replacedIds() {
        return replaces == null ? List.of() : replaces;
    }


    public @Nullable MemoryKinds memoryKinds() {
        return kinds == null ? null : new MemoryKinds(kinds);
    }


    /** 제목, 본문, 요약, 바뀐 점을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "KnowledgeWriteArguments[memoryId=" + memoryId + ", collection=" + collection + ", replaces=" + replaces + "]";
    }
}
