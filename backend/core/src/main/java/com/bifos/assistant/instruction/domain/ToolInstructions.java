package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * DB 로 옮긴 도구 설명의 선언이다. 본문이 한국어 설명이고 머리의 {@code lead} 가 설명 첫 문장이 되는 영어 요지다.
 *
 * <p>여기 없는 도구의 설명은 아직 {@code resources/mcp/tools/} 의 파일과 도구 클래스가 갖는다. 다 옮기면 파일을 읽는 길을 지운다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolInstructions {

    private static final Map<McpToolName, InstructionDeclaration> DECLARATIONS = new EnumMap<>(Map.ofEntries(
        Map.entry(McpToolName.CONVERSATION_SEARCH, tool("tool-conversation-search", "도구: 지난 대화 찾기",
            "memory_search", "query", "from", "to", "items", "message", "day", "speaker", "user", "assistant", "excerpt", "attachments", "available", "link",
            "nextCursor", "cursor", "searchedFrom", "unreadable", "isError")),
        Map.entry(McpToolName.CONVERSATION_READ, tool("tool-conversation-read", "도구: 지난 대화 읽기",
            "conversation_search", "message", "cut", "isError")),
        Map.entry(McpToolName.FILE_SPACE_PUT, tool("tool-file-space-put", "도구: 내 파일에 넣기",
            "path", "/workspace/", "title", "description", "image_generate")),
        Map.entry(McpToolName.FILE_SPACE_SEARCH, tool("tool-file-space-search", "도구: 내 파일 찾기",
            "file_space_read", "query", "kind", "image", "document", "table", "from", "to", "title", "description", "savedOn", "conversation", "link", "more",
            "isError")),
        Map.entry(McpToolName.FILE_SPACE_READ, tool("tool-file-space-read", "도구: 내 파일 읽기",
            "file_space_search", "link", "title", "format", "offset", "returned", "total", "next_offset", "/workspace/", "isError")),
        Map.entry(McpToolName.MEMORY_READ, tool(2, "tool-memory-read", "도구: 기억 읽기",
            "memory_search")),
        Map.entry(McpToolName.MEMORY_SEARCH, tool("tool-memory-search", "도구: 기억 찾기",
            "memory_read", "query", "kinds", "id", "nextCursor", "cursor")),
        Map.entry(McpToolName.MEMORY_REMEMBER, tool(3, "tool-memory-remember", "도구: 기억 남기기",
            "account_save", "knowledge_write", "task_knowledge_write", "user_profile_update", "memory_read", "memory_search", "memory_set_kinds", "content",
            "summary", "collection", "memory_id", "kinds", "replaces", "saved", "status", "similar_found", "profile_field", "kinds_updated",
            "already_saved", "unknown")),
        Map.entry(McpToolName.MEMORY_FORGET, tool("tool-memory-forget", "도구: 기억 지우기",
            "memory_search", "memory_id", "remaining_title", "remaining_content", "remaining_summary", "isError", "message")),
        Map.entry(McpToolName.MEMORY_UNDO, tool("tool-memory-undo", "도구: 기억 되돌리기",
            "memory_remember", "knowledge_write", "replaces", "memory_forget", "memory_id", "memory_search", "undoUntil", "isError")),
        Map.entry(McpToolName.MEMORY_SET_KINDS, tool(2, "tool-memory-set-kinds", "도구: 기억의 종류 바꾸기",
            "memory_search", "memory_id", "kinds", "saved", "unknown")),
        Map.entry(McpToolName.KNOWLEDGE_WRITE, tool(2, "tool-knowledge-write", "도구: 개인 지식 쓰기",
            "memory_remember", "memory_read", "memory_search", "memory_set_kinds", "user_profile_update", "document_key", "title", "content",
            "summary", "collection", "memory_id", "kinds", "replaces", "saved", "status", "similar_found", "profile_field", "kinds_updated",
            "already_saved", "unknown")),
        Map.entry(McpToolName.KNOWLEDGE_ARCHIVE, tool("tool-knowledge-archive", "도구: 개인 지식 보관하기",
            "memory_id", "/memory")),
        Map.entry(McpToolName.USER_PROFILE_READ, tool("tool-user-profile-read", "도구: 프로필 읽기")),
        Map.entry(McpToolName.USER_PROFILE_UPDATE, tool("tool-user-profile-update", "도구: 프로필 바꾸기",
            "tone.formality", "POLITE", "CASUAL", "tone.length", "SHORT", "DETAILED", "place.timezone", "anniversaries_set", "anniversaries_remove",
            "asked", "isError")),
        Map.entry(McpToolName.CONNECTION_RESUME, tool("tool-connection-resume", "도구: 연결 준비 뒤 이어 가기",
            "resume", "connector_id", "status", "will_resume", "will_resume_after_check", "isError"))));


    /** 그 도구의 설명을 DB 로 옮겼으면 선언이고, 아직 파일에 있으면 빈 값이다. */
    public static Optional<InstructionDeclaration> of(McpToolName tool) {
        return Optional.ofNullable(DECLARATIONS.get(tool));
    }


    static Collection<InstructionDeclaration> all() {
        return DECLARATIONS.values();
    }


    private static InstructionDeclaration tool(String key, String title, String... names) {
        return tool(1, key, title, names);
    }


    private static InstructionDeclaration tool(int contract, String key, String title, String... names) {
        return new InstructionDeclaration(new InstructionId(key, contract), title, Set.of(), Set.of(), Set.of(names));
    }
}
