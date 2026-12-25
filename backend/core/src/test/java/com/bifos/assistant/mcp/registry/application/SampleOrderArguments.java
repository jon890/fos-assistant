package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 등록부 테스트의 견본 도구가 받는 인자다. 지원하는 칸의 모양을 하나씩 갖는다. */
record SampleOrderArguments(
    @ToolField(value = "주문 제목", minLength = 2, maxLength = 5) String title,
    Size size,
    @ToolField(maxItems = 2) List<Item> items,
    @ToolField(name = "due_day", blankAsAbsent = true) @Nullable LocalDate dueDay,
    @Nullable Boolean gift) {

    SampleOrderArguments {
        if (items.isEmpty()) {
            throw new McpArgumentsRejected();
        }
    }


    enum Size {
        SMALL("small"),
        LARGE("large");


        private final String wire;


        Size(String wire) {
            this.wire = wire;
        }


        @JsonValue
        String wire() {
            return wire;
        }
    }

    record Item(long id, @Nullable Integer count) {
    }
}
