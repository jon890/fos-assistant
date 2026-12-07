package com.bifos.assistant.mcp.taskknowledge.application;

import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 작업 지식 쓰기와 사용 결과 도구의 인자를 검사하고 호출자의 실행을 연결한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class McpTaskKnowledgeWrites {
    public static final String WRITE = "task_knowledge_write";
    public static final String RESULT = "task_knowledge_result";
    private static final int SELECTOR_MAX = 512;
    private static final int MAX_REFS = 50;
    private static final int REF_MAX = 80;
    private static final Pattern SECTION = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Set<String> WRITE_FIELDS = Set.of("site", "topic", "section", "title", "content", "proposal");

    private final ServicePlaybooks playbooks;
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeTrail trail;
    private final McpCaptureJudge judge;
    private final TaskProposalWriter proposals;


    public List<Map<String, Object>> definitions() {
        return List.of(
            definition(WRITE, "새로 알게 된 절차나 사용자가 말한 작업 사실을 개인 요령으로 바로 남긴다. 먼저 task_knowledge_read 로 찾는다. "
                + "사이트 요령은 site 와 section 을 쓰고, 사이트가 없는 일은 topic 만 쓴다. "
                + "이 실행에서 사이트 일을 끝내며 새 길을 확인했다면 proposal 에 화면 위치와 절차만 쓴다. "
                + "이름, 주소, 계정, 결제 수단, 주문번호, 상품명, 금액, 대화 글은 빼고 쓴다.",
                Map.of("site", text(SELECTOR_MAX), "topic", text(SELECTOR_MAX), "section", text(32),
                    "title", text(TaskKnowledge.TITLE_MAX), "content", text(TaskKnowledge.CONTENT_MAX),
                    "proposal", text(TaskKnowledge.CONTENT_MAX)),
                List.of("title", "content"),
                List.of(Map.of("required", List.of("site", "section"), "not", Map.of("required", List.of("topic"))),
                    Map.of("required", List.of("topic"), "not", Map.of("anyOf",
                        List.of(Map.of("required", List.of("site")), Map.of("required", List.of("section")),
                            Map.of("required", List.of("proposal"))))))),
            definition(RESULT, "같은 실행 트리에서 읽은 개인 요령이나 공용 절의 ref 를 준다. 그대로 끝냈으면 followed, 새 길을 찾지 못했으면 failed 를 쓴다. "
                + "이 실행에서 직접 다룬 사이트의 공용 절이 막혔으면 관리자에게 막힘 제안을 남긴다.",
                Map.of("refs", Map.of("type", "array", "minItems", 1, "maxItems", MAX_REFS, "items", text(REF_MAX)),
                    "outcome", Map.of("type", "string", "enum", List.of("followed", "failed"))),
                List.of("refs", "outcome"), List.of()));
    }


    public static boolean acceptsWrite(JsonNode args) {
        return args.isObject() && args.has("site") != args.has("topic")
            && args.has("site") == args.has("section")
            && validText(args.path("title"), TaskKnowledge.TITLE_MAX)
            && validText(args.path("content"), TaskKnowledge.CONTENT_MAX)
            && args.properties().stream().allMatch(entry -> WRITE_FIELDS.contains(entry.getKey()))
            && (!args.has("proposal") || args.has("site") && validText(args.path("proposal"), TaskKnowledge.CONTENT_MAX))
            && (!args.has("site") || validText(args.path("site"), SELECTOR_MAX) && validText(args.path("section"), 32)
                && SECTION.matcher(args.path("section").asString()).matches())
            && (!args.has("topic") || validText(args.path("topic"), SELECTOR_MAX));
    }


    public static boolean acceptsResult(JsonNode args) {
        JsonNode refs = args.path("refs");
        JsonNode outcome = args.path("outcome");
        return args.isObject() && args.size() == 2 && refs.isArray() && !refs.isEmpty() && refs.size() <= MAX_REFS
            && outcome.isString() && Set.of("followed", "failed").contains(outcome.asString())
            && StreamSupport.stream(refs.spliterator(), false).allMatch(ref -> validText(ref, REF_MAX));
    }


    public Map<String, Object> write(McpCaller caller, JsonNode args) {
        String title = args.path("title").asString().strip();
        String body = args.path("content").asString().strip();
        if (MemorySecrets.present(title, body, args.path("topic").asString(""), args.path("site").asString(""))) {
            return McpToolService.success(McpToolService.SECRET_REFUSED);
        }
        try {
            Optional<String> key = args.has("topic")
                ? Optional.of(knowledge.topicKey(caller.user(), args.path("topic").asString()))
                : knowledge.resolveSite(caller.user(), playbooks, args.path("site").asString()).map(site -> site + "--" + args.path("section").asString());
            if (key.isEmpty()) {
                return McpToolService.failure(ToolFailureText.alternative("사이트를 확인할 수 없다.", "사이트 주소나 호스트로 다시 부른다"));
            }
            var origin = caller.originExecution();
            var source = judge.originOf(caller, origin);
            var saved = knowledge.write(caller.user(), new KnowledgeWriteRequest(key.get(), title, body, null, origin.id(),
                origin.conversationId(), source.externalRead(), source.marks()));
            return switch (saved.outcome()) {
                case CREATED -> McpToolService.success("개인 요령을 남겼다. 번호는 " + saved.memoryId() + " 이다."
                    + submitProposal(caller, key.get(), args));
                case KEY_EXISTS -> McpToolService.success("같은 자리에 개인 요령이 있다. 번호는 " + saved.memoryId() + " 이다."
                    + submitProposal(caller, key.get(), args));
                case TOO_MANY -> McpToolService.failure(ToolFailureText.askUser("이번 실행에서 남길 수 있는 만큼 이미 남겼다."));
                case KEY_FORGOTTEN -> McpToolService.failure(ToolFailureText.askUser("같은 자리의 개인 요령을 사용자가 방금 지웠다. 되돌릴 수 있게 남겨 두었으니 새로 남기지 않는다."));
                case SECRET_REFUSED -> McpToolService.success(McpToolService.SECRET_REFUSED);
                default -> throw new IllegalStateException("unexpected task knowledge write outcome");
            };
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return McpToolService.failure(ToolFailureText.askUser("지금은 개인 요령을 저장할 수 없다."));
            }
            throw ex;
        }
    }


    private String submitProposal(McpCaller caller, String key, JsonNode args) {
        if (!args.has("proposal")) {
            return "";
        }
        String section = args.path("section").asString();
        String site = key.substring(0, key.length() - section.length() - 2);
        try {
            boolean stored = proposals.submitFromExecution(caller.user(), caller.originExecution().treeRootId(), site, section,
                args.path("proposal").asString());
            return stored ? " 공용 제안을 처리했다." : " 이 실행의 공용 제안은 저장하지 않았다.";
        } catch (ApiException ex) {
            return " " + ex.getMessage();
        } catch (DataAccessException ex) {
            log.warn("공용 작업 지식 제안 저장 실패 executionId={} type={}", caller.executionId(), ex.getClass().getSimpleName());
            return " 지금은 공용 제안을 저장할 수 없다.";
        }
    }


    public Map<String, Object> record(McpCaller caller, JsonNode args) {
        List<String> refs = StreamSupport.stream(args.path("refs").spliterator(), false).map(JsonNode::asString).toList();
        int count = 0;
        try {
            Long root = caller.originExecution().treeRootId();
            var usage = knowledge.record(caller.user(), trail.readsOf(root), refs, "followed".equals(args.path("outcome").asString()));
            count = usage.changed();
            proposals.recordBlocks(caller.user(), root, usage.blocked());
        } catch (DataAccessException | ApiException e) {
            log.warn("작업 지식 사용 결과 저장 실패 executionId={} type={}", caller.executionId(), e.getClass().getSimpleName());
        }
        return McpToolService.success("표시를 바꾼 작업 지식은 " + count + "개다.");
    }


    private static boolean validText(JsonNode value, int max) {
        return value.isString() && !value.asString().isBlank() && value.asString().length() <= max;
    }


    private static Map<String, Object> text(int max) {
        return Map.of("type", "string", "minLength", 1, "maxLength", max);
    }


    private static Map<String, Object> definition(String name, String description, Map<String, Object> properties,
        List<String> required, List<Map<String, Object>> oneOf) {
        var schema = new LinkedHashMap<String, Object>(Map.of("type", "object", "additionalProperties", false,
            "properties", properties, "required", required));
        if (!oneOf.isEmpty()) {
            schema.put("oneOf", oneOf);
        }
        return Map.of("name", name, "description", description, "inputSchema", schema);
    }
}
