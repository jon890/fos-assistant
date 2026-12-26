package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 끝난 도구 사건의 이름을 기대에 적는 이름으로 바꾼다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ToolNames {

    private static final String CONTROL_PLANE = McpToolName.RUN_PREFIX;


    /** Control Plane 도구는 서버 접두사를 뗀다. */
    static String of(String raw) {
        return raw != null && raw.startsWith(CONTROL_PLANE) ? raw.substring(CONTROL_PLANE.length()) : raw;
    }


    /**
     * 끝난 도구의 이름이다. Hermes 내장 도구는 원래 이름, Control Plane 도구는 서버 접두사를 뗀 이름이다. 플러그인 도구는 {@code mcp__<서버>__<도구>} 이름
     * 그대로 둔다. 접두사를 떼면 이름이 같은 내장 도구나 Control Plane 도구와 섞인다.
     */
    static Set<String> completed(List<ToolObservation> tools) {
        Set<String> names = new LinkedHashSet<>();
        for (ToolObservation tool : tools) {
            String name = of(tool.toolName());
            if (name != null && !name.isBlank()) {
                names.add(name);
            }
        }
        return names;
    }


    /** 실패하지 않고 끝난 호출이 있는 도구의 이름이다. 서버가 상태를 남긴 도구는 {@code 도구:상태} 도 든다. */
    static Set<String> succeeded(List<ToolObservation> tools) {
        List<ToolObservation> ok = tools.stream().filter(tool -> !tool.failed()).toList();
        Set<String> names = completed(ok);
        ok.stream().filter(tool -> tool.status() != null)
            .forEach(tool -> names.addAll(completed(List.of(new ToolObservation(tool.toolName() + ":" + tool.status(), false)))));
        return names;
    }
}
