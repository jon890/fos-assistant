package com.bifos.assistant.mcp.tool.file.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_search} 가 찾은 파일이다.
 *
 * @param more 주지 못한 파일이 더 있는가
 */
public record FileSpaceFound(List<Item> files, boolean more, String message) {

    /**
     * 파일 하나다. 없는 값도 null 로 준다.
     *
     * @param savedOn 넣은 날
     * @param conversation 나온 대화의 제목
     */
    public record Item(String title, @Nullable String description, Kind kind, LocalDate savedOn, @Nullable String conversation, String link) {
    }

    @RequiredArgsConstructor
    public enum Kind {
        IMAGE("image"),
        DOCUMENT("document"),
        TABLE("table"),
        /** 형식 표에 없는 옛 보관본이다. */
        OTHER("other");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }
}
