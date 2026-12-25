package com.bifos.assistant.mcp.tool.file.application.dto;

import com.bifos.assistant.chat.artifact.application.dto.VaultListKind;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_search} 의 찾을 조건이다. 없는 칸은 null 이고 거르지 않는다.
 *
 * @param from 넣은 날의 시작(포함)
 * @param to 넣은 날의 끝(포함)
 */
public record FileSpaceSearchArguments(
    @ToolField(minLength = 1, maxLength = 100, blankAsAbsent = true) @Nullable String query,
    @ToolField(ignoreCase = true) @Nullable Kind kind,
    @Nullable LocalDate from,
    @Nullable LocalDate to) {

    public FileSpaceSearchArguments {
        if (from != null && to != null && from.isAfter(to)) {
            throw new McpArgumentsRejected();
        }
    }


    /** 찾을 수 있는 종류다. 파일 탭의 {@code FILE} 은 받지 않는다. */
    @RequiredArgsConstructor
    public enum Kind {
        IMAGE("image", VaultListKind.IMAGE),
        DOCUMENT("document", VaultListKind.DOCUMENT),
        TABLE("table", VaultListKind.TABLE);


        private final String wire;
        private final VaultListKind listKind;


        @JsonValue
        public String wire() {
            return wire;
        }


        public VaultListKind listKind() {
            return listKind;
        }
    }
}
