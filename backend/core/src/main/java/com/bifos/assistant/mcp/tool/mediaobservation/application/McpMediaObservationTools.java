package com.bifos.assistant.mcp.tool.mediaobservation.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationFailure;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationItem;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationListArguments;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationRecordArguments;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationsFound;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpCurrentCallerGuard;
import com.bifos.assistant.mcp.registry.application.ServiceTimeJson;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.attachment.application.MediaObservationInputReader;
import com.bifos.assistant.chat.attachment.application.MediaObservationPages;
import com.bifos.assistant.chat.attachment.application.MediaObservationService;
import com.bifos.assistant.chat.attachment.application.dto.ObservationProvenance;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 서명된 현재 대화의 모델 선언을 저장한다. 실행 출처와 실제 모델의 검증 여부는 구분한다. */
@Slf4j
@McpToolBean
@RequiredArgsConstructor
public class McpMediaObservationTools {
    private final RunRetryBudget retries = new RunRetryBudget();
    private final MediaObservationPages pages;
    private final MediaObservationService observations;
    private final MediaObservationInputReader reader;
    private final McpCurrentCallerGuard guard;
    private final ServiceTimeJson json;


    @McpToolMethod(name = McpToolName.LIST_MEDIA_OBSERVATIONS, order = 120, lead = "List the photo observations recorded in this conversation.", rules = McpToolRule.RETRYABLE)
    public McpToolResult list(McpCaller caller, MediaObservationListArguments arguments) {
        return guarded(caller, McpToolName.LIST_MEDIA_OBSERVATIONS, () -> {
            if (arguments.afterAssetId() != null) {
                MediaObservationInputReader.assetId(arguments.afterAssetId());
            }
            return MediaObservationsFound.of(pages.list(
                caller.user(), caller.originExecution().conversationId(), arguments.afterAssetId(), arguments.limitOrDefault()));
        });
    }


    @McpToolMethod(name = McpToolName.RECORD_MEDIA_OBSERVATION, order = 130, lead = "Record what you observed in an attached photo.", rules = McpToolRule.RETRYABLE)
    public McpToolResult record(McpCaller caller, MediaObservationRecordArguments arguments) {
        return guarded(caller, McpToolName.RECORD_MEDIA_OBSERVATION, () -> {
            var source = new ObservationProvenance(
                ObservationProvenanceKind.MODEL_RESULT,
                caller.executionId(),
                "UNKNOWN",
                null,
                "UNKNOWN",
                null,
                ObservationProvenance.SCHEMA_VERSION,
                ObservationProvenance.PROMPT_VERSION,
                null);
            var input = reader.read(arguments.observation(), source);
            return MediaObservationItem.of(observations.record(
                caller.user(),
                caller.originExecution().conversationId(),
                MediaObservationInputReader.assetId(arguments.assetId()),
                arguments.expectedRevision(),
                arguments.requestId(),
                input,
                source));
        });
    }


    /**
     * 권한 조회는 짧은 별도 트랜잭션이다. 저장은 기존 서비스의 독립 commit 경계를 유지한다.
     *
     * @throws McpArgumentsRejected 관찰 본문이나 첨부 번호를 받지 않을 때
     */
    private McpToolResult guarded(McpCaller caller, McpToolName tool, Supplier<Record> action) {
        try {
            guard.requireCurrent(caller);
            Record result = action.get();
            guard.requireCurrent(caller);
            return json.external(result);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                throw new McpArgumentsRejected();
            }
            if (ex.code() == ErrorCode.MCP_CALL_CONTEXT_INVALID) {
                return McpToolResult.failed(McpToolService.INVALID_CONTEXT);
            }
            if (ex.code() == ErrorCode.INTERNAL_ERROR) {
                return RetryFailure.server(retries, caller, tool);
            }
            if (ex.code() == ErrorCode.MEDIA_OBSERVATION_CONFLICT
                && ex.getMessage() != null
                && ex.getMessage().matches("revision=[0-9]+")) {
                try {
                    return failure(ex.code(), Long.parseLong(ex.getMessage().substring("revision=".length())));
                } catch (NumberFormatException ignored) {
                    return failure(ex.code(), null);
                }
            }
            return failure(ex.code(), null);
        } catch (RuntimeException ex) {
            // 예외 메시지에는 사진 속 글이 섞일 수 있어 종류만 남긴다.
            log.warn("media observation tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return RetryFailure.server(retries, caller, tool);
        }
    }


    private static McpToolResult failure(ErrorCode code, @Nullable Long revision) {
        return McpToolResult.failed(new MediaObservationFailure(code, revision), nextFor(code));
    }


    /** 사진 관찰 도구의 JSON 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    static ToolFailureText nextFor(ErrorCode code) {
        return switch (code) {
            case MEDIA_OBSERVATION_CONFLICT -> ToolFailureText.alternative(code.name(), "currentRevision 으로 다시 읽고 고쳐 부른다");
            case INTERNAL_ERROR -> ToolFailureText.alternative(code.name(), McpToolService.SERVER_FAILURE_NEXT);
            default -> ToolFailureText.askUser(code.name());
        };
    }
}
