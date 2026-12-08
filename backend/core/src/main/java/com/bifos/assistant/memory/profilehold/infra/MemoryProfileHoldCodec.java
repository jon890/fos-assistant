package com.bifos.assistant.memory.profilehold.infra;

import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code memory.profile_hold} 의 JSON 글을 바꾼다. 모양은 {@link MemoryProfileHold} 가 갖는다.
 *
 * <p>모르는 버전이거나 깨진 글은 오류로 올린다. 부르는 쪽은 풀지 못한 가림처럼 그 기억 전체를 실행에서 뺀다. 오류 메시지에 글을 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryProfileHoldCodec {

    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder().build();


    public static String encode(MemoryProfileHold hold) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        root.put("revision", hold.revision());
        if (hold.unsplit()) {
            root.put("unsplit", true);
            if (!hold.resolved().isEmpty()) {
                root.put("resolved", hold.resolved());
            }
            return JSON.writeValueAsString(root);
        }
        List<Map<String, Object>> segments = new ArrayList<>();
        for (Segment segment : hold.segments()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("field", segment.field());
            row.put("text", segment.text());
            segments.add(row);
        }
        root.put("segments", segments);
        root.put("title", hold.title());
        if (hold.summary() != null) {
            root.put("summary", hold.summary());
        }
        if (!hold.resolved().isEmpty()) {
            root.put("resolved", hold.resolved());
        }
        return JSON.writeValueAsString(root);
    }


    /** @throws IllegalStateException 모르는 버전이거나 깨진 글일 때 */
    public static MemoryProfileHold decode(String value) {
        JsonNode root;
        try {
            root = JSON.readTree(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("profile_hold is not valid JSON");
        }
        if (root.path("version").asInt(0) != VERSION || !root.path("revision").isNumber()) {
            throw new IllegalStateException("profile_hold has an unknown version");
        }
        int revision = root.path("revision").asInt();
        List<String> resolved = new ArrayList<>();
        root.path("resolved").forEach(key -> resolved.add(key.asString()));
        if (root.path("unsplit").asBoolean(false)) {
            return new MemoryProfileHold(revision, List.of(), null, null, resolved, true);
        }
        List<Segment> segments = new ArrayList<>();
        for (JsonNode segment : root.path("segments")) {
            JsonNode field = segment.path("field");
            segments.add(new Segment(field.isString() ? field.asString() : null, segment.path("text").asString("")));
        }
        JsonNode summary = root.path("summary");
        return new MemoryProfileHold(revision, segments, root.path("title").asString(""),
            summary.isString() ? summary.asString() : null, resolved, false);
    }
}
