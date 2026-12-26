package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 플러그인이 {@code scheduled_write} 로 선언한 대상 이름과 대상 번호 인자다. 배열이거나, 이름은 한 줄에 하나, 번호는 쉼표로 나눈 글이다
 * (docs/features/proactive/scheduled-write-permission/design.md 의 「도구 선언」).
 *
 * @param names 대상 이름이 든 인자. 그 도구가 열린 도구가 아니면 비어 있다
 * @param ids 대상 번호가 든 인자. 그 도구가 쓰는 번호와, 그 도구가 되돌리는 도구들의 번호다
 */
public record ListedArguments(Set<String> names, Set<String> ids) {
    /** 목록 인자를 선언하지 않은 도구다. */
    public static final ListedArguments NONE = new ListedArguments(Set.of(), Set.of());

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LINES = Pattern.compile("\\R");
    private static final Pattern COMMAS = Pattern.compile("[,\\s]+");


    public ListedArguments {
        names = Set.copyOf(names);
        ids = Set.copyOf(ids);
    }


    /** 그 등록 이름의 도구가 받는 목록 인자다. 되돌리는 도구는 자기 선언이 없어도 되돌릴 대상의 번호를 받는다. */
    public static ListedArguments of(ConnectorManifest manifest, String hermesTool) {
        Set<String> names = new HashSet<>();
        Set<String> ids = new HashSet<>();
        manifest.tools().forEach(tool -> ConnectorToolPolicies.policy(tool).filter(ToolPolicy::opensForDirectedRun).map(ToolPolicy::scheduledWrite)
            .ifPresent(write -> {
                boolean own = HermesToolName.of(manifest.mcpServer(), tool.name()).equals(hermesTool);
                if (own) {
                    names.add(write.items());
                }
                if (write.ids() != null && (own || HermesToolName.of(manifest.mcpServer(), write.undoneBy()).equals(hermesTool))) {
                    ids.add(write.ids());
                }
            }));
        return new ListedArguments(names, ids);
    }


    /** 목록 인자를 배열로 바꾼 인자 글이다. 가림이 대상 하나 때문에 나머지까지 가리지 않게 한다. 없거나 객체로 읽히지 않으면 그대로 돌려준다. */
    public String split(String argsJson) {
        if (argsJson == null || names.isEmpty() && ids.isEmpty()) {
            return argsJson;
        }
        try {
            if (!(JSON.readTree(argsJson) instanceof ObjectNode args)) {
                return argsJson;
            }
            names.forEach(name -> splitOne(args, name, LINES));
            ids.forEach(name -> splitOne(args, name, COMMAS));
            return JSON.writeValueAsString(args);
        } catch (JacksonException ex) {
            return argsJson;
        }
    }


    /** 그 인자의 대상 이름이다. 칸이 없거나 읽을 수 없으면 비어 있다. */
    public static List<String> names(String argsJson, String argument) {
        return read(argsJson, argument, LINES).orElse(List.of());
    }


    /** 그 인자의 대상 번호다. 칸이 없거나, 읽을 수 없거나, 번호가 하나도 없으면 빈 값이다. */
    public static Optional<List<String>> ids(String argsJson, String argument) {
        return read(argsJson, argument, COMMAS).filter(found -> !found.isEmpty());
    }


    private static void splitOne(ObjectNode args, String name, Pattern separator) {
        JsonNode value = args.get(name);
        if (value != null && value.isString()) {
            ArrayNode parts = args.putArray(name);
            pieces(value.stringValue(), separator).forEach(parts::add);
        }
    }


    private static Optional<List<String>> read(String argsJson, String argument, Pattern separator) {
        if (argsJson == null) {
            return Optional.empty();
        }
        try {
            JsonNode value = JSON.readTree(argsJson).path(argument);
            if (value.isString()) {
                return Optional.of(pieces(value.stringValue(), separator));
            }
            if (!value.isArray()) {
                return Optional.empty();
            }
            List<String> found = new ArrayList<>();
            for (JsonNode each : value) {
                if (!each.isString() && !each.isIntegralNumber()) {
                    return Optional.empty();
                }
                String text = each.asString().strip();
                if (!text.isEmpty()) {
                    found.add(text);
                }
            }
            return Optional.of(List.copyOf(found));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    private static List<String> pieces(String text, Pattern separator) {
        return separator.splitAsStream(text).map(String::strip).filter(each -> !each.isEmpty()).toList();
    }
}
