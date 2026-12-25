package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.application.McpAskTool;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.plan.application.McpAskReplyTool;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@code ask_user} 의 인자 모양을 확인하고 {@link McpAskTool} 로 넘긴다. 모르는 키나 틀린 타입은 JSON-RPC 인자 오류다. 빠진 {@code why},
 * {@code recommended}, {@code reason} 과 상한은 도구가 고칠 칸을 적어 거절한다(docs/features/agent/delegated-ask/design.md 의 「질문 올리기」).
 */
@Component
@RequiredArgsConstructor
public class McpAskCalls {

    /** 받는 질문과 선택지 수의 겉 상한이다. 카드 상한을 넘는 목록은 도구가 고칠 칸으로 답하도록 여기서는 넉넉히 받는다. */
    private static final int LIST_PARSE_MAX = 20;
    private static final Set<String> ASK_FIELDS = Set.of("questions");
    private static final Set<String> QUESTION_FIELDS = Set.of("header", "text", "why", "multiple", "options", "reason");
    private static final Set<String> OPTION_FIELDS = Set.of("label", "description", "emoji", "recommended", "save");
    private static final Set<String> SAVE_FIELDS = Set.of("title", "content", "collection");
    private static final Set<String> REPLY_FIELDS = Set.of("work_id", "ask_id", "answers");
    private final McpAskTool tool;
    private final McpAskReplyTool replies;


    Map<String, Object> ask(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode questions = arguments.get("questions");
        if (!ASK_FIELDS.containsAll(arguments.propertyNames()) || questions == null || !questions.isArray()
            || questions.size() > LIST_PARSE_MAX) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        List<AskContent.Question> parsed = new ArrayList<>();
        List<AskSave> saves = new ArrayList<>();
        for (JsonNode question : questions) {
            Optional<AskContent.Question> value = questionOf(question);
            if (value.isEmpty()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            collectSaves(question, parsed.size(), saves);
            parsed.add(value.get());
        }
        return response(id, tool.ask(caller, AskContent.of(parsed, saves)));
    }


    /** {@code agent_ask_answer} 다. 질문 수와 값 수가 맞는지는 질문을 읽은 도구가 본다. */
    Map<String, Object> answer(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode workId = arguments.get("work_id");
        JsonNode askId = arguments.get("ask_id");
        JsonNode answers = arguments.get("answers");
        if (!REPLY_FIELDS.containsAll(arguments.propertyNames()) || !isLong(workId) || !isLong(askId)
            || answers == null || !answers.isArray() || answers.isEmpty() || answers.size() > LIST_PARSE_MAX) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        List<List<String>> parsed = new ArrayList<>();
        for (JsonNode values : answers) {
            if (!values.isArray() || values.size() > LIST_PARSE_MAX) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            List<String> texts = new ArrayList<>();
            for (JsonNode value : values) {
                if (!value.isString()) {
                    return invalidParams(id, INVALID_ARGUMENTS);
                }
                texts.add(value.asString());
            }
            parsed.add(texts);
        }
        return response(id, replies.answer(caller, workId.longValue(), askId.longValue(), parsed));
    }


    private static boolean isLong(JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToLong();
    }


    /** 질문 하나다. 틀린 모양이면 비어 있다. 빈 글과 빠진 칸은 그대로 넘겨 도구가 고칠 칸으로 답한다. */
    private static Optional<AskContent.Question> questionOf(JsonNode node) {
        if (!node.isObject() || !QUESTION_FIELDS.containsAll(node.propertyNames()) || !optionalText(node, "header")
            || !optionalText(node, "text") || !optionalText(node, "why") || !optionalText(node, "reason")
            || !optionalBoolean(node.get("multiple"))) {
            return Optional.empty();
        }
        JsonNode options = node.get("options");
        List<AskContent.Option> parsed = new ArrayList<>();
        if (options != null && !options.isNull()) {
            if (!options.isArray() || options.size() > LIST_PARSE_MAX) {
                return Optional.empty();
            }
            for (JsonNode option : options) {
                if (!option.isObject() || !OPTION_FIELDS.containsAll(option.propertyNames()) || !optionalText(option, "label")
                    || !optionalText(option, "description") || !optionalText(option, "emoji")
                    || !optionalBoolean(option.get("recommended")) || !optionalSave(option.get("save"))) {
                    return Optional.empty();
                }
                parsed.add(new AskContent.Option(textOrNull(option, "label"), blankToNull(textOrNull(option, "emoji")),
                    blankToNull(textOrNull(option, "description")), option.path("recommended").asBoolean(false)));
            }
        }
        return Optional.of(new AskContent.Question(blankToNull(textOrNull(node, "header")), textOrNull(node, "text"),
            textOrNull(node, "why"), node.path("multiple").asBoolean(false), parsed, blankToNull(textOrNull(node, "reason"))));
    }


    /** 모양을 확인한 질문에서 저장 선택지를 모은다. 빈 글과 상한은 도구가 고칠 칸으로 답한다. */
    private static void collectSaves(JsonNode question, int at, List<AskSave> saves) {
        JsonNode options = question.path("options");
        for (int index = 0; index < options.size(); index++) {
            JsonNode save = options.get(index).path("save");
            if (save.isObject()) {
                saves.add(AskSave.asked(at, index, textOrNull(save, "title"), textOrNull(save, "content"), blankToNull(textOrNull(save, "collection"))));
            }
        }
    }


    private static boolean optionalSave(JsonNode save) {
        return save == null || save.isNull() || save.isObject() && SAVE_FIELDS.containsAll(save.propertyNames())
            && optionalText(save, "title") && optionalText(save, "content") && optionalText(save, "collection");
    }


    private static boolean optionalText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || value.isString();
    }


    private static boolean optionalBoolean(JsonNode value) {
        return value == null || value.isNull() || value.isBoolean();
    }


    private static String textOrNull(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }


    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
