package com.bifos.assistant.mcp.tool.worktree.application;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListQuery;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeToolResult;
import com.bifos.assistant.mcp.tool.worktree.application.port.WorkTreeReads;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서가 요청자의 작업 보드를 읽는 MCP 도구 둘이다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」, 스펙 REQ4).
 *
 * <p>실행 트리의 루트(대화 turn, 예약 작업 turn, 먼저 살펴보기)에서 부른 호출만 받는다. 링크 읽기가 기본 대화의 답 본문과 결과물을 여는 읽기 경로라, 바깥 글을 읽는
 * 맡은 에이전트가 사용자의 다른 기록을 읽는 길을 만들지 않으려는 것이다(ADR-20261207 / work-tree). 결과는 제목, 결과 한 줄, 링크 글에 외부 서비스의 글이 섞일 수
 * 있어 바깥 글로 감싼다. 두 도구는 출처 판정의 내부 도구가 아니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpWorkTreeTools {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String LIST = "work_tree_list";
    public static final String READ = "work_tree_read";
    public static final Set<String> NAMES = Set.of(LIST, READ);
    static final List<String> COLUMNS = List.of("waiting", "running", "finished");
    static final String UNAVAILABLE = "작업 보드를 지금 읽지 못했다. 읽었다고 말하지 않고, 아는 만큼만 답하거나 잠시 뒤 다시 묻게 한다.";
    static final String NOT_ROOT = "이 도구는 사용자와 대화하는 비서의 실행에서만 쓴다. 맡은 일을 하는 실행에서는 읽지 못한다.";
    private static final Set<String> LIST_FIELDS = Set.of("column", "query", "from", "to");
    private static final Set<String> READ_FIELDS = Set.of("key", "day", "link");
    private static final int TEXT_MAX = 200;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FAILURE_RULE = "isError 면 읽지 못한 것이다. 읽었다고 말하지 않는다.";

    private final WorkTreeReads reads;


    /** {@code work_tree_list} 의 인자 모양이 맞는가. 모르는 칸, 글이 아닌 값, 날짜 형식이 아닌 {@code from}, {@code to} 는 인자 오류다. */
    public static boolean acceptsList(JsonNode arguments) {
        return LIST_FIELDS.containsAll(arguments.propertyNames())
            && optionalText(arguments, "column").map(COLUMNS::contains).orElse(!present(arguments, "column"))
            && (optionalText(arguments, "query").isPresent() || !present(arguments, "query"))
            && (day(arguments, "from").isPresent() || !present(arguments, "from"))
            && (day(arguments, "to").isPresent() || !present(arguments, "to"));
    }


    /** {@code work_tree_read} 의 인자 모양이 맞는가. {@code key} 는 꼭 있어야 한다. */
    public static boolean acceptsRead(JsonNode arguments) {
        return READ_FIELDS.containsAll(arguments.propertyNames())
            && optionalText(arguments, "key").isPresent()
            && (day(arguments, "day").isPresent() || !present(arguments, "day"))
            && (optionalText(arguments, "link").isPresent() || !present(arguments, "link"));
    }


    public Map<String, Object> list(McpCaller caller, JsonNode arguments) {
        WorkTreeListQuery query = new WorkTreeListQuery(optionalText(arguments, "column").orElse(null),
            optionalText(arguments, "query").orElse(null), day(arguments, "from").orElse(null), day(arguments, "to").orElse(null));
        return guarded(caller, LIST, () -> reads.list(caller.user(), query));
    }


    public Map<String, Object> read(McpCaller caller, JsonNode arguments) {
        return guarded(caller, READ, () -> reads.read(caller.user(), optionalText(arguments, "key").orElseThrow(),
            day(arguments, "day").orElse(null), optionalText(arguments, "link").orElse(null)));
    }


    public List<McpToolDeclaration> declarations() {
        return List.of(
            declaration(LIST, "List or search work items on the user work tree board.", Set.of(McpToolRule.RETRYABLE),
                "요청자의 작업 보드(맡긴 일, 할 일, 승인할 일, 로그인할 일, 답할 질문)를 찾는다. 진행을 물으면 먼저 지시의 「지금 맡았거나 챙기는 일」 을 보고, "
                    + "거기 없는 끝난 일이나 넘친 작업이 필요할 때 부른다. column 은 waiting(사람 차례), running(진행 중), finished(끝남) 가운데 하나이고 "
                    + "없으면 모두다. query 는 제목에 든 글이다. from, to(YYYY-MM-DD)는 끝난 작업의 범위이고 기본은 오늘까지 14일, 한 번에 31일까지다. "
                    + "작업마다 key, column, kind, title, 지금 단계 한 줄(line)이나 끝난 상태(state)와 날(day)을 최근 것부터 30개 주고 넘친 수를 more 에 준다. "
                    + "단계와 결과는 key 로 work_tree_read 를 부른다. 할 일만 볼 때는 follow_up_list 를 쓴다. " + FAILURE_RULE,
                Map.of(
                    "column", Map.of("type", "string", "enum", COLUMNS),
                    "query", Map.of("type", "string", "minLength", 1, "maxLength", TEXT_MAX),
                    "from", Map.of("type", "string"),
                    "to", Map.of("type", "string")),
                List.of()),
            declaration(READ, "Read one work tree item with its steps, results, and linked notes.", Set.of(McpToolRule.RETRYABLE),
                "work_tree_list 나 지시의 key 로 작업 하나의 단계와 상태, 결과 한 줄, 링크 목록(answer:<번호> 결과 답, file:<번호> 결과물 파일)을 읽는다. "
                    + "끝난 작업은 목록이 준 day 를 함께 주면 바로 찾는다. 결과 답 본문이나 파일 내용이 필요하면 그 링크 하나를 link 로 주어 앞에서부터 4,000자까지 읽는다. "
                    + "그림 파일은 제목만 준다. 이 대화에서 맡긴 일을 고치거나 멈추거나 기다릴 번호(work_id, subtask_id, execution_id)는 주지 않으므로 그때는 "
                    + "agent_status 를 쓴다. " + FAILURE_RULE,
                Map.of(
                    "key", Map.of("type", "string", "minLength", 1, "maxLength", TEXT_MAX),
                    "day", Map.of("type", "string"),
                    "link", Map.of("type", "string", "minLength", 1, "maxLength", TEXT_MAX)),
                List.of("key")));
    }


    /** 루트 실행인지 본 뒤 읽고, 결과를 바깥 글로 감싼다. 예외가 나도 turn 을 막지 않는다. */
    private Map<String, Object> guarded(McpCaller caller, String tool, Supplier<WorkTreeToolResult> action) {
        if (!root(caller)) {
            return McpToolService.jsonFailure(Map.of("status", "NOT_ALLOWED", "message", NOT_ROOT),
                ToolFailureText.alternative(NOT_ROOT, "필요한 내용을 결과 글에 적어 부모 에이전트가 읽게 한다"));
        }
        try {
            WorkTreeToolResult result = action.get();
            if (!result.error()) {
                return McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(result.body())));
            }
            return McpToolService.jsonFailure(result.body(), nextFor(String.valueOf(result.body().get("status"))));
        } catch (RuntimeException ex) {
            log.warn("work tree tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            if (McpToolService.temporaryFailure(ex)) {
                return McpToolService.retryServerFailure(retries, caller, tool);
            }
            return McpToolService.jsonFailure(Map.of("status", "unavailable", "message", UNAVAILABLE), nextFor("unavailable"));
        }
    }


    /**
     * 실행 트리의 루트에서 부른 호출인가. 맡긴 실행(부모가 있는 실행, 부모 없이 맡긴 번호만 가진 실행)과 Hermes 하위 에이전트(루트 session 과 다른 session)는
     * 루트가 아니다. 부모 없이 맡긴 번호만 가진 실행은 {@code /에이전트 · 스킬} 로 맡긴 일이다(ReconcileWait 와 같은 기준).
     */
    static boolean root(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return origin.parentExecutionId() == null && origin.delegationKey() == null
            && Objects.equals(caller.context().sessionId(), caller.context().rootSessionId());
    }


    /** 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    static ToolFailureText nextFor(String status) {
        return switch (status) {
            case "invalid" -> ToolFailureText.alternative(status, "from, to 를 오늘까지 31일 안으로 고쳐 다시 부른다");
            case "not_found" -> ToolFailureText.alternative(status, "work_tree_list 로 key 와 day 를 확인해 다시 부른다");
            case "unavailable" -> ToolFailureText.alternative(status, "다른 방법이 없으니 할 일 화면에서 보라고 안내하고 잠시 뒤 다시 해 달라고 알린다");
            default -> ToolFailureText.askUser(status);
        };
    }


    private static boolean present(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value != null && !value.isNull();
    }


    /** 비지 않은 글이고 앞뒤 공백을 뗀 길이가 상한 안이면 그 글이다. 없거나 null 이면 빈 값이다. */
    private static Optional<String> optionalText(JsonNode arguments, String name) {
        JsonNode node = arguments.get(name);
        if (node == null || !node.isString()) {
            return Optional.empty();
        }
        String value = node.stringValue().strip();
        if (value.isEmpty() || value.codePointCount(0, value.length()) > TEXT_MAX) {
            return Optional.empty();
        }
        return Optional.of(value);
    }


    private static Optional<LocalDate> day(JsonNode arguments, String name) {
        return optionalText(arguments, name).flatMap(text -> {
            try {
                return Optional.of(LocalDate.parse(text));
            } catch (DateTimeParseException ex) {
                return Optional.empty();
            }
        });
    }


    private static McpToolDeclaration declaration(String name, String lead, Set<McpToolRule> rules, String description, Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", properties);
        schema.put("required", required);
        return new McpToolDeclaration(name, lead, description, schema, rules);
    }
}
