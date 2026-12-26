package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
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
    /** 쉼표와 공백이다. 줄바꿈 없는 공백과 보이지 않는 문자도 공백으로 본다. */
    private static final Pattern COMMAS = Pattern.compile("[,\\s\\p{IsWhite_Space}\\p{Cf}]+");
    private static final Pattern EDGE_SPACES = Pattern.compile("^[\\s\\p{IsWhite_Space}\\p{Cf}]+|[\\s\\p{IsWhite_Space}\\p{Cf}]+$");
    /** 대상 번호로 읽는 모양이다. 다른 글자가 있으면 되살린 번호와 견줄 수 없다. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.@:/+=~-]{1,256}");
    /** 나누기 전에 비밀값을 볼 필요가 없는 번호 목록이다. 이름 붙은 값의 {@code :} 와 {@code =} 가 없다. */
    private static final Pattern PLAIN_ID = Pattern.compile("(?i)(?!bearer$)[a-z0-9_-]{1,256}");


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


    /**
     * 목록 인자를 배열로 바꾼 인자 글이다. 가림이 대상 하나 때문에 나머지까지 가리지 않게 한다. 없거나 객체로 읽히지 않으면 그대로 돌려준다.
     *
     * <p>이름과 값이 줄이나 쉼표를 사이에 두고 나뉜 비밀값은 나눈 뒤에는 비밀로 보이지 않는다. 그래서 나누기 전의 글에 먼저 가림을 건다.
     */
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


    /** 그 인자의 대상 번호다. 칸이 없거나, 번호로 읽을 수 없는 값이 하나라도 있거나, 번호가 하나도 없으면 빈 값이다. */
    public static Optional<List<String>> ids(String argsJson, String argument) {
        return read(argsJson, argument, COMMAS).filter(found -> !found.isEmpty() && found.stream().allMatch(each -> ID.matcher(each).matches()));
    }


    /** 인자 글은 읽었는데 그 칸이 없거나 비어 있는가. 그 호출은 아무 대상도 가리키지 않았다. 글을 읽지 못했으면 거짓이다. */
    public static boolean namesNoTarget(String argsJson, String argument) {
        if (argsJson == null) {
            return false;
        }
        try {
            JsonNode args = JSON.readTree(argsJson);
            return args.isObject() && (args.path(argument).isMissingNode() || args.path(argument).isNull()
                || read(argsJson, argument, COMMAS).filter(List::isEmpty).isPresent());
        } catch (JacksonException ex) {
            return false;
        }
    }


    private static void splitOne(ObjectNode args, String name, Pattern separator) {
        JsonNode value = args.get(name);
        if (value != null && value.isString()) {
            String text = value.stringValue();
            List<String> found = pieces(text, separator);
            if (separator == LINES) {
                found = pieces(ToolDetailRedactor.redactLines(text), separator);
            } else if (!found.stream().allMatch(each -> PLAIN_ID.matcher(each).matches())) {
                found = pieces(ToolDetailRedactor.redactPlain(text), separator);
            }
            ArrayNode parts = args.putArray(name);
            found.forEach(parts::add);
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
                String text = strip(each.asString());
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
        return separator.splitAsStream(text).map(ListedArguments::strip).filter(each -> !each.isEmpty()).toList();
    }


    private static String strip(String text) {
        return EDGE_SPACES.matcher(text).replaceAll("");
    }
}
