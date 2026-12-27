package com.bifos.assistant.mcp.tool.artifact.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.tool.artifact.application.dto.ArtifactWriteArguments;
import com.bifos.assistant.chat.artifact.application.ArtifactWriteService;
import com.bifos.assistant.chat.artifact.domain.ArtifactSourceRejectedException;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 대화 폴더에 HTML, CSS, 이미지 파일을 쓰는 도구다. 소유권은 쓰기 서비스가 본다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpArtifactTool implements McpTool<ArtifactWriteArguments> {
    /** 로그에 그대로 남겨도 되는 문구다. 경로와 주소가 들어 있지 않다. */
    private static final Set<String> SAFE_ARTIFACT_FAILURE_MESSAGES = Set.of(
        "this conversation does not exist",
        "could not store artifact",
        "artifact source download is busy",
        "artifact source download interrupted",
        "artifact source download timed out",
        "could not download artifact source",
        "artifact source host has no addresses",
        "artifact source host resolves to a non-public address",
        "could not connect to artifact source",
        "artifact source did not return success",
        "artifact source content type is invalid",
        "artifact source length is invalid",
        "artifact source length is truncated",
        "artifact source is too large",
        "artifact source URL is invalid",
        "artifact source host is not allowed");
    private static final ToolFailureText ARTIFACT_FAILED = ToolFailureText.alternative("결과물을 저장할 수 없습니다.", McpToolService.SERVER_FAILURE_NEXT);

    private final ArtifactWriteService artifacts;
    private final ConversationAccess conversations;


    @Override
    public McpToolName name() {
        return McpToolName.ARTIFACT_WRITE;
    }


    @Override
    public int order() {
        return 20;
    }


    @Override
    public String lead() {
        return "Write an HTML, CSS, or image file as a conversation artifact.";
    }


    @Override
    public Class<ArtifactWriteArguments> arguments() {
        return ArtifactWriteArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ArtifactWriteArguments arguments) {
        UUID chosen = arguments.conversationId();
        UUID conversation = chosen == null ? currentConversation(caller) : chosen;
        if (conversation == null) {
            throw ArtifactWriteArguments.problem(
                "missing_conversation",
                "지금 대화를 찾지 못했다.",
                "conversation_id 에 대화 UUID 를 넣고 다시 부른다");
        }
        return write(caller, arguments.requestTo(conversation));
    }


    private McpToolResult write(McpCaller caller, ArtifactWriteRequest request) {
        CurrentUser user = caller.user();
        try {
            return McpToolResult.json(artifacts.write(user, caller.originExecution().agentId(), request));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                if (ex instanceof ArtifactSourceRejectedException rejected) {
                    log.warn(
                        "artifact source rejected userId={} executionId={} errorCode={} reason={}",
                        user.id(), caller.executionId(), ex.code(), rejected.reason());
                    // 막힌 호스트를 다른 길로 열지 않고 허용된 다른 호스트를 쓰게 한다(docs/features/agent/tool-fallback/spec.md 의 DECISION9).
                    return McpToolResult.failed("allowed_host".equals(rejected.reason())
                        ? ToolFailureText.alternative(
                            "source_url의 호스트가 허용되지 않았습니다. 제공받은 주소는 글자 그대로 전달하세요.",
                            "허용된 이미지 호스트의 주소로 다시 부른다")
                        : ToolFailureText.alternative(
                            "source_url 주소 형식이 올바르지 않습니다. 제공받은 주소는 글자 그대로 전달하세요.",
                            "HTTPS 이미지 주소인지 확인하고 주소를 고쳐 다시 부른다"));
                }
                throw validationProblem(ex);
            }
            log.warn(
                "artifact write failed userId={} executionId={} exceptionClass={} errorCode={} reason={}",
                user.id(),
                caller.executionId(),
                ex.getClass().getSimpleName(),
                ex.code(),
                safeArtifactFailureMessage(ex));
            return McpToolResult.failed(ARTIFACT_FAILED);
        } catch (RuntimeException ex) {
            log.warn(
                "artifact write failed userId={} executionId={} exceptionClass={} errorCode={} reason={}",
                user.id(),
                caller.executionId(),
                ex.getClass().getSimpleName(),
                ErrorCode.INTERNAL_ERROR,
                "unexpected artifact write failure");
            return McpToolResult.failed(ARTIFACT_FAILED);
        }
    }


    /** 서명된 root session 으로 이미 찾은 origin 실행의 대화다. 없거나 이 사용자의 대화가 아니면 null. */
    private @Nullable UUID currentConversation(McpCaller caller) {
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
    private static McpArgumentsRejected validationProblem(ApiException exception) {
        String message = exception.getMessage();
        if (message == null) {
            return new McpArgumentsRejected(McpArgumentsRejected.MALFORMED, "unknown_validation");
        }
        return switch (message) {
            case "inline artifact content must be HTML or CSS" -> ArtifactWriteArguments.problem(
                "bad_extension",
                "허용하지 않은 확장자입니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "URL artifact path must be an image" -> ArtifactWriteArguments.problem(
                "not_image",
                "source_url 은 png, jpg, jpeg, gif, webp 이미지만 받는다.",
                "HTML 이나 CSS 는 content 에 본문을 넣어 다시 부른다");
            case "artifact path is invalid", "artifact path is required" -> ArtifactWriteArguments.problem(
                "bad_path",
                "경로 형식이 올바르지 않습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "artifact content must not exceed 5 MiB" -> ArtifactWriteArguments.problem(
                "too_large",
                "파일 크기가 5MB를 초과했습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            case "artifact source URL is invalid" -> ArtifactWriteArguments.problem(
                "bad_url",
                "주소 형식이 올바르지 않습니다.",
                "경로, 확장자, 크기를 고쳐 다시 부른다");
            default -> new McpArgumentsRejected(McpArgumentsRejected.MALFORMED, "unknown_validation");
        };
    }


    private static String safeArtifactFailureMessage(ApiException exception) {
        String message = exception.getMessage();
        return message != null && SAFE_ARTIFACT_FAILURE_MESSAGES.contains(message) ? message : "artifact write failed";
    }
}
