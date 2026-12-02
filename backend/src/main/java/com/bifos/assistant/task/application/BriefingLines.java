package com.bifos.assistant.task.application;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Line;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** 줄 도구가 돌려준 글의 모양과 한 플러그인당 크기를 검사한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingLines {

    private static final int MAX_CHARS = 2_000;
    private static final Pattern NEWLINES = Pattern.compile("\\R+");


    static List<Line> read(JsonNode result) {
        JsonNode rows = result == null ? null : result.get("lines");
        if (rows == null || !rows.isArray()) {
            throw new Invalid("invalid_lines");
        }
        List<Line> lines = new ArrayList<>();
        int chars = 0;
        for (JsonNode row : rows) {
            Line line = line(row);
            if (line.text().isEmpty()) {
                continue;
            }
            chars += line.text().codePointCount(0, line.text().length());
            if (chars > MAX_CHARS) {
                throw new Invalid("too_long");
            }
            lines.add(line);
        }
        return List.copyOf(lines);
    }


    private static Line line(JsonNode row) {
        if (row.isString()) {
            return new Line(normalize(row.asString()), false);
        }
        JsonNode text = row.get("text");
        JsonNode reference = row.get("reference");
        if (!row.isObject() || text == null || !text.isString()
            || (reference != null && !reference.isBoolean()) || row.size() > (reference == null ? 1 : 2)) {
            throw new Invalid("invalid_line");
        }
        return new Line(normalize(text.asString()), reference != null && reference.asBoolean());
    }


    private static String normalize(String text) {
        return NEWLINES.matcher(text.strip()).replaceAll(" ");
    }


    static final class Invalid extends RuntimeException {
        Invalid(String reason) {
            super(reason);
        }
    }
}
