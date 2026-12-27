package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpTaskTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 예약 작업 도구의 인자 모양을 확인하고 {@link McpTaskTools} 로 넘긴다. 스키마를 벗어난 인자는 다른 도구처럼 JSON-RPC 인자 오류다.
 * 값의 뜻(cron 이 맞는지, 작업이 있는지)은 도구 결과의 실패로 답한다.
 */
@Component
@RequiredArgsConstructor
public class McpTaskCalls {
    private static final Set<String> CREATE_FIELDS = Set.of("title", "instruction", "cron", "fire_at", "notify", "start_text", "watch", "request_quotes");
    private static final Set<String> UPDATE_FIELDS = Set.of("task", "title", "instruction", "cron", "fire_at", "notify", "start_text", "request_quotes",
        "drop_request_ids", "base_hash");
    private static final Set<String> STATE_FIELDS = Set.of("task", "state");
    private static final Set<String> READ_FIELDS = Set.of("task");
    private static final Set<String> DELETE_FIELDS = Set.of("task");
    private final McpTaskTools tools;
    private final McpCallerResolver callers;


    Map<String, Object> list(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!arguments.propertyNames().isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.list(caller));
    }


    Map<String, Object> read(McpCaller caller, JsonNode id, JsonNode arguments) {
        Optional<String> task = text(arguments, "task", Integer.MAX_VALUE);
        if (!fieldsWithin(arguments, READ_FIELDS) || task.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.read(caller, task.get()));
    }


    Map<String, Object> create(McpCaller caller, JsonNode id, JsonNode arguments) {
        Optional<TaskToolInput> input = input(arguments, CREATE_FIELDS);
        if (input.isEmpty() || input.get().title() == null || input.get().instruction() == null
            || "".equals(input.get().startText())
            || (input.get().cron() == null) == (input.get().fireAt() == null)
            || (input.get().watch() && (input.get().cron() == null || input.get().notifyPolicy() != null))
            || (!input.get().watch() && !input.get().requestQuotes().isEmpty())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.create(caller, input.get()));
    }


    Map<String, Object> update(McpCaller caller, JsonNode id, JsonNode arguments) {
        Optional<TaskToolInput> input = input(arguments, UPDATE_FIELDS);
        Optional<String> task = text(arguments, "task", Integer.MAX_VALUE);
        if (input.isEmpty() || task.isEmpty() || input.get().empty()
            || (input.get().cron() != null && input.get().fireAt() != null)
            || (input.get().instruction() == null && !input.get().requestQuotes().isEmpty())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.update(caller, task.get(), input.get(), callers.unattended(caller)));
    }


    Map<String, Object> setState(McpCaller caller, JsonNode id, JsonNode arguments) {
        Optional<String> task = text(arguments, "task", Integer.MAX_VALUE);
        Optional<String> state = text(arguments, "state", Integer.MAX_VALUE);
        if (!fieldsWithin(arguments, STATE_FIELDS) || task.isEmpty() || state.isEmpty()
            || !McpTaskTools.STATES.contains(state.get())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.setState(caller, task.get(), state.get(), callers.unattended(caller)));
    }


    Map<String, Object> delete(McpCaller caller, JsonNode id, JsonNode arguments) {
        Optional<String> task = text(arguments, "task", Integer.MAX_VALUE);
        if (!fieldsWithin(arguments, DELETE_FIELDS) || task.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.delete(caller, task.get()));
    }


    /** 받은 칸을 읽는다. 모르는 칸이 있거나 글이 아니거나 비었거나 너무 길면 빈 값이다. 없는 칸은 null 이다. */
    private static Optional<TaskToolInput> input(JsonNode arguments, Set<String> allowed) {
        if (!fieldsWithin(arguments, allowed)) {
            return Optional.empty();
        }
        String[] values = new String[7];
        String[] names = {"title", "instruction", "cron", "fire_at", "notify", "start_text", "base_hash"};
        int[] limits = {McpTaskTools.TITLE_MAX, McpTaskTools.INSTRUCTION_MAX, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
            McpTaskTools.START_TEXT_MAX, Integer.MAX_VALUE};
        for (int i = 0; i < names.length; i++) {
            JsonNode node = arguments.get(names[i]);
            if (node == null) {
                continue;
            }
            if ("start_text".equals(names[i]) && node.isString() && node.stringValue().isBlank()) {
                // 고치기의 빈 시작 글은 지우라는 뜻이다. 만들기는 부르는 쪽이 거절한다
                values[i] = "";
                continue;
            }
            Optional<String> value = text(arguments, names[i], limits[i]);
            if (value.isEmpty()) {
                return Optional.empty();
            }
            values[i] = value.get();
        }
        if (values[4] != null && !McpTaskTools.NOTIFY.contains(values[4])) {
            return Optional.empty();
        }
        JsonNode watch = arguments.get("watch");
        if (watch != null && !watch.isBoolean()) {
            return Optional.empty();
        }
        return quotes(arguments.get("request_quotes")).flatMap(quotes -> ids(arguments.get("drop_request_ids"))
            .map(ids -> new TaskToolInput(values[0], values[1], values[2], values[3], values[4], values[5], watch != null && watch.booleanValue(), quotes, ids,
                values[6])));
    }


    /** 메시지 번호 목록이다. 규칙은 {@link #quotes} 와 같다. */
    private static Optional<List<Long>> ids(JsonNode node) {
        if (node == null) {
            return Optional.of(List.of());
        }
        if (!node.isArray() || node.isEmpty() || node.size() > McpTaskTools.REQUESTS_MAX) {
            return Optional.empty();
        }
        List<Long> ids = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isIntegralNumber() || !item.canConvertToLong()) {
                return Optional.empty();
            }
            ids.add(item.longValue());
        }
        return Optional.of(ids);
    }


    /** 인용한 글 목록이다. 없으면 빈 목록이고, 배열이 아니거나 개수나 글이 스키마를 벗어나면 빈 값이다. */
    private static Optional<List<String>> quotes(JsonNode node) {
        if (node == null) {
            return Optional.of(List.of());
        }
        if (!node.isArray() || node.isEmpty() || node.size() > McpTaskTools.QUOTES_MAX) {
            return Optional.empty();
        }
        List<String> quotes = new ArrayList<>();
        for (JsonNode item : node) {
            Optional<String> quote = text(item, McpTaskTools.INSTRUCTION_MAX);
            if (quote.isEmpty()) {
                return Optional.empty();
            }
            quotes.add(quote.get());
        }
        return Optional.of(quotes);
    }


    private static boolean fieldsWithin(JsonNode arguments, Set<String> allowed) {
        return allowed.containsAll(arguments.propertyNames());
    }


    /** 비지 않은 글이고 앞뒤 공백을 뗀 길이가 상한 안이면 그 글이다. */
    private static Optional<String> text(JsonNode arguments, String name, int max) {
        return text(arguments.get(name), max);
    }


    private static Optional<String> text(JsonNode node, int max) {
        if (node == null || !node.isString()) {
            return Optional.empty();
        }
        String value = node.stringValue().strip();
        if (value.isEmpty() || value.codePointCount(0, value.length()) > max) {
            return Optional.empty();
        }
        return Optional.of(value);
    }
}
