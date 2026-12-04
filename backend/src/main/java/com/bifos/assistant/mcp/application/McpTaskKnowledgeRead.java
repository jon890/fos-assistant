package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.taskknowledge.application.RepoPlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.RepoPlaybooks.Playbook;
import com.bifos.assistant.memory.taskknowledge.application.RepoPlaybooks.Section;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 저장소 playbook 의 차례나 고른 한 절을 실행에 돌려준다. */
@Component
@RequiredArgsConstructor
public class McpTaskKnowledgeRead {
    public static final String NAME = WithheldToolContent.TASK_KNOWLEDGE_READ;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> FIELDS = Set.of("site", "topic", "section");
    private static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1, "maxLength", 512);

    private final RepoPlaybooks playbooks;
    private final TaskKnowledgeTrail trail;
    private final BrowserToolSites details;


    public Map<String, Object> definition() {
        return Map.of("name", NAME, "description", "사이트에서 일을 시작할 때 작업 지식을 읽는다. site 에 사이트 key, 호스트나 주소를 준다. "
            + "사이트가 없는 일은 topic 을 쓴다. 먼저 절 목록을 읽고 필요한 절의 key 를 section 에 준다.",
            "inputSchema", Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("site", TEXT, "topic", TEXT, "section", TEXT),
                "oneOf", List.of(Map.of("required", List.of("site")), Map.of("required", List.of("topic")))));
    }


    public static boolean accepts(JsonNode arguments) {
        return arguments.has("site") != arguments.has("topic") && arguments.properties().stream()
            .allMatch(entry -> FIELDS.contains(entry.getKey()) && entry.getValue().isString()
                && !entry.getValue().asString().isBlank() && entry.getValue().asString().length() <= 512);
    }


    public Map<String, Object> read(McpCaller caller, JsonNode arguments) {
        Optional<Playbook> matched = arguments.has("site")
            ? playbooks.siteKey(arguments.path("site").asString()).flatMap(playbooks::find) : Optional.empty();
        if (matched.isEmpty()) {
            return result(Map.of("items", List.of(), "sites", playbooks.all().stream()
                .map(playbook -> Map.of("site", playbook.site(), "title", playbook.title(), "domains", playbook.domains())).toList()));
        }
        Playbook playbook = matched.get();
        String key = arguments.path("section").asString("").strip();
        Optional<Section> section = playbook.sections().stream().filter(candidate -> candidate.key().equals(key)).findFirst();
        if (section.isPresent()) {
            Section found = section.get();
            String ref = record(caller, playbook, found.key(), found.title(), "INLINE");
            return result(Map.of("items", List.of(Map.of("source", "repo", "ref", ref, "site", playbook.site(),
                "section", found.key(), "file", found.file(), "title", found.title(), "version", playbook.version(), "body", found.body()))));
        }
        String ref = record(caller, playbook, "index", "절 목록", "TITLE_ONLY");
        return result(Map.of("items", List.of(Map.of("source", "repo", "ref", ref, "site", playbook.site(), "title", playbook.title(),
            "version", playbook.version(), "sections", playbook.sections().stream()
                .map(entry -> Map.of("section", entry.key(), "file", entry.file(), "title", entry.title())).toList()))));
    }


    private String record(McpCaller caller, Playbook playbook, String section, String title, String mode) {
        String ref = playbook.ref(section);
        String callId = caller.context().toolCallId();
        trail.read(caller.executionId(), ref, playbook.version(), mode, callId);
        details.record(caller.executionId(), callId, playbook.title() + " · " + title);
        return ref;
    }


    private static Map<String, Object> result(Map<String, Object> body) {
        return McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(body)));
    }
}
