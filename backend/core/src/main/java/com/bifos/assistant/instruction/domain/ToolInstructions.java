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

    private static final Map<McpToolName, InstructionDeclaration> DECLARATIONS = new EnumMap<>(Map.of(
        McpToolName.CONVERSATION_SEARCH, tool("tool-conversation-search", "도구: 지난 대화 찾기",
            "memory_search", "query", "from", "to", "items", "message", "day", "speaker", "user", "assistant", "excerpt", "attachments", "available", "link",
            "nextCursor", "cursor", "searchedFrom", "unreadable", "isError"),
        McpToolName.CONVERSATION_READ, tool("tool-conversation-read", "도구: 지난 대화 읽기",
            "conversation_search", "message", "cut", "isError"),
        McpToolName.FILE_SPACE_PUT, tool("tool-file-space-put", "도구: 내 파일에 넣기",
            "path", "/workspace/", "title", "description", "image_generate"),
        McpToolName.FILE_SPACE_SEARCH, tool("tool-file-space-search", "도구: 내 파일 찾기",
            "file_space_read", "query", "kind", "image", "document", "table", "from", "to", "title", "description", "savedOn", "conversation", "link", "more",
            "isError"),
        McpToolName.FILE_SPACE_READ, tool("tool-file-space-read", "도구: 내 파일 읽기",
            "file_space_search", "link", "title", "format", "offset", "returned", "total", "next_offset", "/workspace/", "isError"),
        McpToolName.CONNECTION_RESUME, tool("tool-connection-resume", "도구: 연결 준비 뒤 이어 가기",
            "resume", "connector_id", "status", "will_resume", "isError")));


    /** 그 도구의 설명을 DB 로 옮겼으면 선언이고, 아직 파일에 있으면 빈 값이다. */
    public static Optional<InstructionDeclaration> of(McpToolName tool) {
        return Optional.ofNullable(DECLARATIONS.get(tool));
    }


    static Collection<InstructionDeclaration> all() {
        return DECLARATIONS.values();
    }


    private static InstructionDeclaration tool(String key, String title, String... names) {
        return new InstructionDeclaration(new InstructionId(key, 1), title, Set.of(), Set.of(), Set.of(names));
    }
}
