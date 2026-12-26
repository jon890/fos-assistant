package com.bifos.assistant.mcp.tool.artifact.application.dto;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 결과물 쓰기의 인자다. 틀린 칸마다 다른 까닭을 알려야 해서 인자 전체를 받는다.
 *
 * <p>모르는 인자는 무시한다. 쓰기에 쓰이지 않아 거절하면 모델이 고칠 곳을 모른다.
 */
@ToolBody("artifact_write")
public record ArtifactWriteArguments(JsonNode body) {
    private static final Pattern UUID_TEXT = Pattern.compile(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp");


    /** @throws McpArgumentsRejected 경로, 제목, 본문 방식, 대화 번호가 틀렸을 때. 주소는 대화를 정한 뒤 {@link #requestTo} 가 본다 */
    public ArtifactWriteArguments {
        McpArgumentsRejected problem = argumentProblem(body);
        if (problem != null) {
            throw problem;
        }
        if (!blankConversationId(body) && !uuid(body.get("conversation_id"))) {
            throw problem(
                "bad_conversation",
                "conversation_id 가 대화 UUID 가 아니다.",
                "비우면 지금 대화에 쓴다. 다른 대화면 그 대화 UUID 로 고쳐 다시 부른다");
        }
    }


    /** 모델이 고른 대화다. 주지 않았거나 빈 글이면 null 이고 origin 실행의 대화에 쓴다. */
    public @Nullable UUID conversationId() {
        return blankConversationId(body) ? null : UUID.fromString(body.get("conversation_id").stringValue().strip());
    }


    /** @throws McpArgumentsRejected 가져올 수 없는 주소이거나 이미지가 아닌 파일일 때 */
    public ArtifactWriteRequest requestTo(UUID conversationId) {
        McpArgumentsRejected problem = sourceProblem(body);
        if (problem != null) {
            throw problem;
        }
        return new ArtifactWriteRequest(conversationId, body.get("path").stringValue(), optional("content"), optional("source_url"), optional("title"),
            optional("description"));
    }


    /**
     * 먼저 살펴보기가 이 결과물 쓰기를 받는가. 대화 번호가 없거나 빈 글이면 origin 실행의 대화가 점검 대화인지로 본다.
     */
    public static boolean allowedOnCheckConversation(
        Long checkConversationId, Long originConversationId, JsonNode arguments, Predicate<UUID> isCheckConversation) {
        if (blankConversationId(arguments)) {
            return checkConversationId != null && checkConversationId.equals(originConversationId);
        }
        JsonNode raw = arguments.get("conversation_id");
        if (!uuid(raw)) {
            return false;
        }
        return isCheckConversation.test(UUID.fromString(raw.stringValue().strip()));
    }


    /** @param kind 로그와 결과에 남는 영문 사유 코드. 인자 값을 넣지 않는다 */
    public static McpArgumentsRejected problem(String kind, String failure, String next) {
        return new McpArgumentsRejected(ToolFailureText.alternative(failure, next), kind);
    }


    /** 경로, 제목, 본문 방식처럼 대화 번호와 무관하게 거절하는 인자다. 없으면 null. */
    private static @Nullable McpArgumentsRejected argumentProblem(JsonNode arguments) {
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
    private static @Nullable McpArgumentsRejected bodyProblem(JsonNode arguments) {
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
    private static @Nullable McpArgumentsRejected sourceProblem(JsonNode arguments) {
        if (!hasValue(arguments, "source_url")) {
            return null;
        }
        String source = arguments.get("source_url").stringValue();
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
        if (!imagePath(arguments.get("path").stringValue())) {
            return problem(
                "not_image",
                "source_url 은 png, jpg, jpeg, gif, webp 이미지만 받는다.",
                "HTML 이나 CSS 는 content 에 본문을 넣어 다시 부른다");
        }
        return null;
    }


    /** 대화 번호가 없거나 빈 글이다. 이 경우 origin 실행의 대화에 쓴다. */
    private static boolean blankConversationId(JsonNode arguments) {
        JsonNode raw = arguments.get("conversation_id");
        return raw == null || raw.isNull() || (raw.isString() && raw.stringValue().isBlank());
    }


    private static boolean uuid(JsonNode value) {
        return value.isString() && UUID_TEXT.matcher(value.stringValue().strip()).matches();
    }


    private @Nullable String optional(String name) {
        return hasValue(body, name) ? body.get(name).stringValue() : null;
    }


    private static boolean text(JsonNode arguments, String name) {
        return hasValue(arguments, name) && arguments.get(name).isString();
    }


    /** 선택 인자다. 없거나 {@code null} 이거나 글이다. */
    private static boolean optionalText(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() || value.isString();
    }


    /** 키가 있고 null 이 아니다. 빈 글도 넣은 것으로 본다. */
    private static boolean hasValue(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value != null && !value.isNull();
    }


    private static boolean usableText(JsonNode arguments, String name) {
        return text(arguments, name) && !arguments.get(name).stringValue().isBlank();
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


    /** 본문과 주소를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ArtifactWriteArguments[]";
    }


    /** source_url 의 scheme. 문법 오류는 https 가 아닌 주소와 다른 문구로 간다. */
    private enum Scheme {
        HTTPS,
        UNREADABLE,
        MALFORMED
    }
}
