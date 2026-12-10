package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;
import static com.bifos.assistant.mcp.presentation.McpRpc.text;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.presentation.McpDtos.ArtifactWriteArguments;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@code artifact_write} 의 인자 검사와 호출이다. {@link McpController} 가 이름으로 이곳에 보낸다.
 *
 * <p>모르는 인자는 무시한다. 쓰기에 쓰이지 않아 거절하면 모델이 고칠 곳을 모른다. 스키마는 서명 인자를 거절하지 않게
 * {@code additionalProperties} 를 빼서 내므로, 서버도 같은 기준으로 둔다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class McpArtifactCalls {
    static final Pattern UUID_TEXT = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp");

    private final McpToolService tools;
    private final ConversationAccess conversations;


    Map<String, Object> writeArtifact(McpCaller caller, JsonNode id, JsonNode arguments) {
        ArgumentProblem problem = argumentProblem(arguments);
        if (problem != null) {
            return reject(caller, id, problem);
        }
        ConversationChoice conversation = conversationChoice(caller, arguments);
        if (conversation instanceof ConversationChoice.Rejected rejected) {
            return reject(caller, id, rejected.problem());
        }
        UUID parsed = ((ConversationChoice.Resolved)conversation).id();
        ArgumentProblem source = sourceProblem(arguments);
        if (source != null) {
            return reject(caller, id, source);
        }
        ArtifactWriteArguments value = ArtifactWriteArguments.from(arguments);
        try {
            return response(
                id,
                tools.writeArtifact(
                    caller,
                    new ArtifactWriteRequest(
                        parsed, value.path(), value.content(), value.sourceUrl(), value.title(), value.description())));
        } catch (ApiException ex) {
            return reject(caller, id, validationProblem(ex));
        }
    }


    /** 경로, 제목, 본문 방식처럼 대화 번호와 무관하게 거절하는 인자다. 없으면 null. */
    private static ArgumentProblem argumentProblem(JsonNode arguments) {
        if (!text(arguments, "path")) {
            return problem(
                "bad_path",
                "path 가 없거나 글이 아니다.",
                "대화 폴더 안 상대 경로를 넣어 다시 부른다");
        }
        if (!optionalText(arguments, "title") || !optionalText(arguments, "description")) {
            return problem(
                "bad_label",
                "title 이나 description 이 글이 아니다.",
                "그 인자를 빼거나 글로 넣어 다시 부른다");
        }
        return bodyProblem(arguments);
    }


    /**
     * 본문 방식이다. 둘 다 없거나 둘 다 있으면 그 이유를 돌려준다. 하나만 있어도 글이 아니면 그 칸을 고치라고 한다.
     */
    private static ArgumentProblem bodyProblem(JsonNode arguments) {
        boolean content = hasValue(arguments, "content");
        boolean source = hasValue(arguments, "source_url");
        if (content && source) {
            return problem(
                "both_body",
                "content 와 source_url 을 함께 넣었다.",
                "하나만 남기고 다시 부른다. HTML 이나 CSS 는 content, https 이미지는 source_url 이다");
        }
        if (!content && !source) {
            return problem(
                "missing_body",
                "content 와 source_url 이 없다.",
                "HTML 이나 CSS 는 content 에 본문을 넣고, https 이미지는 source_url 에 주소를 넣어 다시 부른다");
        }
        // 빈 글 content 는 빈 HTML 로 저장한다. 거절하면 모델이 본문을 다시 넣지 않고 다른 저장으로 돌아간다.
        if (content && !text(arguments, "content")) {
            return problem("bad_content", "content 는 글이어야 한다.", "본문을 넣어 다시 부른다");
        }
        if (source && !usableText(arguments, "source_url")) {
            return problem(
                "bad_source",
                "source_url 은 비어 있지 않은 글이어야 한다.",
                "https 이미지 주소를 넣거나, 실행 공간 파일은 content 에 본문을 넣어 다시 부른다");
        }
        return null;
    }


    /** https 가 아닌 주소와 이미지가 아닌 파일이다. 대화 번호를 채운 뒤에 본다. */
    private static ArgumentProblem sourceProblem(JsonNode arguments) {
        if (!hasValue(arguments, "source_url")) {
            return null;
        }
        String source = arguments.get("source_url").asString();
        // 문법 자체가 깨진 주소는 쓰기 서비스의 형식 오류로 넘긴다. https 가 아닌 주소와 문구를 나누기 위해서다.
        Scheme scheme = parsedScheme(source);
        if (scheme == Scheme.UNREADABLE) {
            return problem(
                "unreadable_source",
                "source_url 은 서비스가 읽는 https 주소만 받는다.",
                "실행 공간의 파일은 content 에 본문을 넣어 다시 부른다");
        }
        if (scheme == Scheme.MALFORMED) {
            return null;
        }
        if (!imagePath(arguments.get("path").asString())) {
            return problem(
                "not_image",
                "source_url 은 png, jpg, jpeg, gif, webp 이미지만 받는다.",
                "HTML 이나 CSS 는 content 에 본문을 넣어 다시 부른다");
        }
        return null;
    }


    /**
     * 먼저 살펴보기가 이 결과물 쓰기를 받는가. 대화 번호가 없거나 빈 글이면 origin 실행의 대화가 점검 대화인지로 본다.
     */
    static boolean allowedOnCheckConversation(
        Long checkConversationId, Long originConversationId, JsonNode arguments, Predicate<UUID> isCheckConversation) {
        if (blankConversationId(arguments)) {
            return checkConversationId != null && checkConversationId.equals(originConversationId);
        }
        JsonNode raw = arguments.get("conversation_id");
        if (!raw.isTextual() || !UUID_TEXT.matcher(raw.asString().strip()).matches()) {
            return false;
        }
        return isCheckConversation.test(UUID.fromString(raw.asString().strip()));
    }


    /**
     * 대화 번호가 없거나 빈 글이면 서명으로 찾은 origin 실행의 대화다. 값을 줬으면 그 UUID 를 그대로 넘긴다. 소유권은 쓰기 서비스가 본다.
     */
    private ConversationChoice conversationChoice(McpCaller caller, JsonNode arguments) {
        JsonNode raw = arguments.get("conversation_id");
        if (blankConversationId(arguments)) {
            UUID current = currentConversation(caller);
            if (current == null) {
                return new ConversationChoice.Rejected(problem(
                    "missing_conversation",
                    "지금 대화를 찾지 못했다.",
                    "conversation_id 에 대화 UUID 를 넣고 다시 부른다"));
            }
            return new ConversationChoice.Resolved(current);
        }
        if (!raw.isTextual() || !UUID_TEXT.matcher(raw.asString().strip()).matches()) {
            return new ConversationChoice.Rejected(problem(
                "bad_conversation",
                "conversation_id 가 대화 UUID 가 아니다.",
                "비우면 지금 대화에 쓴다. 다른 대화면 그 대화 UUID 로 고쳐 다시 부른다"));
        }
        try {
            return new ConversationChoice.Resolved(UUID.fromString(raw.asString().strip()));
        } catch (IllegalArgumentException ex) {
            return new ConversationChoice.Rejected(problem(
                "bad_conversation",
                "conversation_id 가 대화 UUID 가 아니다.",
                "비우면 지금 대화에 쓴다. 다른 대화면 그 대화 UUID 로 고쳐 다시 부른다"));
        }
    }


    /** 대화 번호가 없거나 빈 글이다. 이 경우 origin 실행의 대화에 쓴다. */
    private static boolean blankConversationId(JsonNode arguments) {
        JsonNode raw = arguments.get("conversation_id");
        return raw == null || raw.isNull() || (raw.isTextual() && raw.asString().isBlank());
    }


    /** 서명된 root session 으로 이미 찾은 origin 실행의 대화다. 없거나 이 사용자의 대화가 아니면 null. */
    private UUID currentConversation(McpCaller caller) {
        Long conversationId = caller.originExecution().conversationId();
        if (conversationId == null) {
            return null;
        }
        try {
            return conversations.requireOwn(caller.user(), conversationId).publicId();
        } catch (ApiException ex) {
            return null;
        }
    }


    /** 내부 예외 문구를 그대로 내보내지 않고, 정해 둔 오류 이유만 반환한다. */
    private static ArgumentProblem validationProblem(ApiException exception) {
        String message = exception.getMessage();
        if (message == null) {
            return new ArgumentProblem("unknown_validation", INVALID_ARGUMENTS);
        }
        return switch (message) {
            case "inline artifact content must be HTML or CSS" -> problem(
                "bad_extension",
                "허용하지 않은 확장자입니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "URL artifact path must be an image" -> problem(
                "not_image",
                "source_url 은 png, jpg, jpeg, gif, webp 이미지만 받는다.",
                "HTML 이나 CSS 는 content 에 본문을 넣어 다시 부른다");
            case "artifact path is invalid", "artifact path is required" -> problem(
                "bad_path",
                "경로 형식이 올바르지 않습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "artifact content must not exceed 5 MiB" -> problem(
                "too_large",
                "파일 크기가 5MB를 초과했습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "artifact source URL is invalid" -> problem(
                "bad_url",
                "주소 형식이 올바르지 않습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            default -> new ArgumentProblem("unknown_validation", INVALID_ARGUMENTS);
        };
    }


    /** 이유 종류만 남긴다. 인자 값과 본문은 로그에 넣지 않는다. */
    private Map<String, Object> reject(McpCaller caller, JsonNode id, ArgumentProblem problem) {
        log.info("artifact write arguments rejected executionId={} kind={}", caller.executionId(), problem.kind());
        return invalidParams(id, problem.text());
    }


    private static ArgumentProblem problem(String kind, String failure, String next) {
        return new ArgumentProblem(kind, ToolFailureText.alternative(failure, next));
    }


    /** 선택 인자다. 없거나 {@code null} 이거나 글이다. */
    private static boolean optionalText(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() || value.isTextual();
    }


    /** 키가 있고 null 이 아니다. 빈 글도 넣은 것으로 본다. */
    private static boolean hasValue(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value != null && !value.isNull();
    }


    private static boolean usableText(JsonNode arguments, String name) {
        return text(arguments, name) && !arguments.get(name).asString().isBlank();
    }


    /** 문법 오류, https, 그 밖을 나눈다. 문법 오류를 https 거절과 같은 문구로 돌리지 않으려고 구분한다. */
    private static Scheme parsedScheme(String source) {
        try {
            String scheme = URI.create(source.strip()).getScheme();
            if (scheme != null && scheme.equalsIgnoreCase("https")) {
                return Scheme.HTTPS;
            }
            return Scheme.UNREADABLE;
        } catch (IllegalArgumentException ex) {
            return Scheme.MALFORMED;
        }
    }


    private static boolean imagePath(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash) {
            return false;
        }
        return IMAGE_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }


    private record ArgumentProblem(String kind, ToolFailureText text) {
    }

    private sealed interface ConversationChoice {
        record Resolved(UUID id) implements ConversationChoice {
        }

        record Rejected(ArgumentProblem problem) implements ConversationChoice {
        }
    }

    /** source_url 의 scheme. 문법 오류는 https 가 아닌 주소와 다른 문구로 간다. */
    private enum Scheme {
        HTTPS,
        UNREADABLE,
        MALFORMED
    }
}
