package com.bifos.assistant.mcp.tool.contentdraft.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftFailure;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftImageArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftReadArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftWriteArguments;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpCurrentCallerGuard;
import com.bifos.assistant.mcp.registry.application.ServiceTimeJson;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftInputReader;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftImages;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftService;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftCreationContext;
import com.bifos.assistant.chat.contentdraft.domain.ContentDraftBindingChoiceException;
import com.bifos.assistant.chat.contentdraft.domain.ContentDraftException;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 현재 origin 권한으로 원고를 저장하고 읽는다. */
@Slf4j
@McpToolBean
@RequiredArgsConstructor
public class McpContentDraftTools {
    private final RunRetryBudget retries = new RunRetryBudget();
    static final String IMAGE_UNKNOWN_MESSAGE = "이 대화에서 만든 그림 가운데 그 제목이 없습니다. 실행 입력의 「이 대화에서 만든 그림」 제목을 글자 그대로 쓰고, 없으면 사용자에게 어느 그림인지 묻습니다.";
    static final String IMAGE_GONE_MESSAGE = "그 그림은 보관 기간이 지나 대화에서 지워져 원고에 넣을 수 없습니다. 원고를 바꾸지 말고 사용자에게 그 까닭을 알립니다.";
    private final ContentDraftService drafts;
    private final ContentDraftImages images;
    private final ContentDraftInputReader reader;
    private final McpCurrentCallerGuard guard;
    private final ServiceTimeJson json;


    @McpToolMethod(name = McpToolName.CONTENT_DRAFT_WRITE, order = 140, lead = "Write or revise the content draft of this conversation.")
    public McpToolResult write(McpCaller caller, ContentDraftWriteArguments arguments) {
        UUID draftId = arguments.draftId();
        return guarded(caller, draftId == null ? McpToolName.CONTENT_DRAFT_WRITE : null, () -> {
            var input = reader.read(arguments.draft());
            var origin = caller.originExecution();
            if (draftId != null) {
                return drafts.revise(caller.user(), origin.conversationId(), draftId, arguments.expectedRevision(), input);
            }
            var ctx = caller.context();
            var scope = new ContentDraftCreationContext(caller.user().id(), origin.conversationId(), origin.profileName(),
                origin.id(), origin.rootExecutionId() == null ? origin.id() : origin.rootExecutionId(),
                ctx.rootSessionId(), ctx.sessionId(), ctx.toolCallId());
            return drafts.createIdempotent(caller.user(), scope, arguments.requestId(), input);
        });
    }


    /** 그 대화에서 만든 그림을 원고에 넣을 수 있게 사진 첨부 사본으로 꺼낸다(ADR-20261120 / generated-image-draft). */
    @McpToolMethod(name = McpToolName.CONTENT_DRAFT_IMAGE, order = 160, lead = "Turn an image made in this conversation into a draft photo.")
    public McpToolResult image(McpCaller caller, ContentDraftImageArguments arguments) {
        return guarded(caller, () -> images.attach(caller.user(), caller.originExecution().conversationId(), arguments.title()));
    }


    @McpToolMethod(name = McpToolName.CONTENT_DRAFT_READ, order = 150, lead = "Read the content draft of this conversation, optionally at a revision.", rules = McpToolRule.RETRYABLE)
    public McpToolResult read(McpCaller caller, ContentDraftReadArguments arguments) {
        return guarded(caller, McpToolName.CONTENT_DRAFT_READ, () -> drafts.read(
            caller.user(), caller.originExecution().conversationId(), arguments.draftId(), arguments.revision()));
    }


    /** 원고 snapshot 도구도 같은 사전·사후 검사와 오류 변환을 쓴다. */
    McpToolResult guarded(McpCaller caller, Supplier<? extends Record> work) {
        return guarded(caller, null, work);
    }


    /**
     * @param retryTool 같은 인자로 다시 불러도 되는 도구의 이름. 아니면 null
     * @throws McpArgumentsRejected 원고 본문을 받지 않을 때
     */
    McpToolResult guarded(McpCaller caller, @Nullable McpToolName retryTool, Supplier<? extends Record> work) {
        try {
            guard.requireCurrent(caller);
            Record result = null;
            ApiException error = null;
            try {
                result = work.get();
            } catch (ApiException ex) {
                error = ex;
            }
            // 오류의 현재 revision도 현재 권한을 확인한 뒤에만 돌려준다.
            guard.requireCurrent(caller);
            if (error == null) {
                return json.external(result);
            }
            if (error instanceof ContentDraftBindingChoiceException choice) {
                // 바인딩을 정하지 못한 까닭은 모델이 다음 호출을 고치도록 고정 문구로 싣는다.
                return McpToolResult.failed(new ContentDraftFailure(error.code(), null, choice.getMessage()), ContentDraftBindingChoiceException.MANY.equals(choice.getMessage())
                    ? ToolFailureText.alternative(choice.getMessage(), "bindingId 를 지정해 다시 부른다")
                    : ToolFailureText.askUser(choice.getMessage()));
            }
            if (error.code() == ErrorCode.VALIDATION_FAILED) {
                // 아래 catch 가 인자 오류로 바꾼다. 여기서 바로 바꾸면 모르는 예외로 잡힌다.
                throw error;
            }
            if (error.code() == ErrorCode.MCP_CALL_CONTEXT_INVALID) {
                return invalidContext();
            }
            if (retryTool != null && error.code() == ErrorCode.INTERNAL_ERROR) {
                return RetryFailure.server(retries, caller, retryTool);
            }
            Long currentRevision = error instanceof ContentDraftException typed ? typed.currentRevision() : null;
            return McpToolResult.failed(new ContentDraftFailure(error.code(), currentRevision, messageFor(error.code())), nextFor(error.code()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                throw new McpArgumentsRejected();
            }
            return invalidContext();
        } catch (RuntimeException ex) {
            // 예외 메시지에는 원고 본문이 섞일 수 있어 종류만 남긴다.
            log.warn("content draft tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            if (retryTool != null) {
                return RetryFailure.server(retries, caller, retryTool);
            }
            return McpToolResult.failed(new ContentDraftFailure(ErrorCode.INTERNAL_ERROR, null, null), nextFor(ErrorCode.INTERNAL_ERROR));
        }
    }


    private static McpToolResult invalidContext() {
        return McpToolResult.failed(McpToolService.INVALID_CONTEXT);
    }


    /** 모델이 고칠 방법을 알도록 고정 문구만 준다. */
    private static @Nullable String messageFor(ErrorCode code) {
        return switch (code) {
            case CONTENT_DRAFT_DUPLICATE_PHOTO -> ContentDraftInputReader.DUPLICATE_PHOTO_MESSAGE;
            case IMAGE_SOURCE_UNKNOWN -> IMAGE_UNKNOWN_MESSAGE;
            case IMAGE_SOURCE_GONE -> IMAGE_GONE_MESSAGE;
            default -> null;
        };
    }


    /** 원고 도구의 JSON 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    static ToolFailureText nextFor(ErrorCode code) {
        String failure = code.name();
        if (code.name().endsWith("_CONFLICT") || code == ErrorCode.CONTENT_DRAFT_STALE) {
            return ToolFailureText.alternative(failure, "currentRevision 으로 다시 읽고 고쳐 부른다");
        }
        return switch (code) {
            case CONTENT_DRAFT_DUPLICATE_PHOTO -> ToolFailureText.alternative(failure, "중복된 사진 블록을 지우고 다시 저장한다");
            case IMAGE_SOURCE_UNKNOWN -> ToolFailureText.alternative(failure, "실행 입력의 「이 대화에서 만든 그림」 제목을 글자 그대로 써서 다시 부른다");
            case CONNECTOR_BROWSER_HELD, CONNECTOR_BROWSER_UNAVAILABLE -> ToolFailureText.alternative(failure,
                "브라우저를 지금 쓸 수 없어 저장을 시작하지 못했다. 잠시 뒤 같은 snapshotId 로 다시 부른다. 계속 안 되면 사용자에게 브라우저 상태를 확인해 달라고 안내한다.");
            case INTERNAL_ERROR -> ToolFailureText.alternative(failure, McpToolService.SERVER_FAILURE_NEXT);
            default -> ToolFailureText.askUser(failure);
        };
    }
}
