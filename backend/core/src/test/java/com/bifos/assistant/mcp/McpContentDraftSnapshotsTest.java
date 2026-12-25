package com.bifos.assistant.mcp;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.application.ServiceTimeJson;
import com.bifos.assistant.testsupport.McpInvalidParams;
import com.bifos.assistant.mcp.presentation.McpPaymentCalls;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftImages;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpConnectorListTool;
import com.bifos.assistant.mcp.presentation.McpTaskCalls;
import com.bifos.assistant.mcp.presentation.McpReportCalls;
import com.bifos.assistant.mcp.presentation.McpAskCalls;
import com.bifos.assistant.mcp.presentation.McpWorkCalls;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftInputReader;
import com.bifos.assistant.chat.contentdraft.domain.ContentDraftBindingChoiceException;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftSaveRequests;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftService;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshots;
import com.bifos.assistant.chat.contentdraft.application.dto.CanonicalDraft;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSaveRequestView;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSnapshotView;
import com.bifos.assistant.chat.contentdraft.domain.ContentDraftException;
import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftJobStatus;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpContentDraftSnapshots;
import com.bifos.assistant.mcp.application.McpContentDraftTools;
import com.bifos.assistant.mcp.application.McpCurrentCallerGuard;
import com.bifos.assistant.mcp.application.McpFollowUpTools;
import com.bifos.assistant.mcp.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.McpMediaObservationTools;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.mcp.presentation.McpArtifactCalls;
import com.bifos.assistant.mcp.presentation.McpBrowserTabCalls;
import com.bifos.assistant.mcp.presentation.McpController;
import com.bifos.assistant.mcp.presentation.McpKnowledgeCalls;
import com.bifos.assistant.mcp.presentation.McpFileSpaceCalls;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 원고 preview·저장 요청 MCP 도구의 인자 검사, 사전·사후 권한 검사, 결과 모양을 실제 controller 분기로 검사한다. */
class McpContentDraftSnapshotsTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final UUID DRAFT = UUID.fromString("0f0e0d0c-0b0a-4908-8706-050403020100");
    private static final UUID SNAPSHOT = UUID.fromString("1a2b3c4d-5e6f-4a1b-8c2d-3e4f5a6b7c8d");
    private static final String MARKER = "SYNTHETIC_SNAPSHOT_BODY_5521";
    private final JsonMapper json = JsonMapper.builder().build();
    private final ContentDraftSnapshots snapshots = mock(ContentDraftSnapshots.class);
    private final ContentDraftSaveRequests saves = mock(ContentDraftSaveRequests.class);
    private final ContentDraftBindingAccess bindings = mock(ContentDraftBindingAccess.class);
    private final McpCurrentCallerGuard guard = mock(McpCurrentCallerGuard.class);
    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final McpToolService tools = mock(McpToolService.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private McpController controller;
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        TestToolCatalogs.answerRules(tools);
        var drafts = new McpContentDraftTools(mock(ContentDraftService.class), mock(ContentDraftImages.class), mock(ContentDraftInputReader.class), guard, new ServiceTimeJson(json, new ServiceTimeProperties("Asia/Seoul")));
        var tool = new McpContentDraftSnapshots(snapshots, saves, bindings, drafts);
        controller = new McpController(tools, mock(DelegatedAsks.class), mock(McpTaskKnowledgeRead.class), mock(McpTaskKnowledgeWrites.class),
            mock(McpArtifactCalls.class), mock(McpFileSpaceCalls.class), callers, mock(McpMediaObservationTools.class), drafts, tool,
            mock(McpApprovalResumeTool.class), mock(McpConnectorListTool.class), mock(McpTaskCalls.class), mock(McpFollowUpTools.class),
            mock(McpMemoryForgetTool.class), mock(McpUserProfileTools.class), mock(McpMemoryRemember.class), mock(McpKnowledgeCalls.class),
            mock(McpBrowserTabCalls.class), mock(McpWorkCalls.class), mock(McpReportCalls.class), mock(McpAskCalls.class), mock(McpPaymentCalls.class), mock(McpWorkTreeTools.class), mock(McpConversationTools.class), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        var origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.conversationId()).thenReturn(41L);
        caller = new McpCaller(OWNER, origin, new McpCallContext("root", "session", "call_1"));
        when(callers.resolve(any(), any(), any())).thenReturn(caller);
        when(checks.checkOf(any())).thenReturn(Optional.empty());
        when(tools.invalidContext()).thenReturn(Map.of("isError", true));
    }


    @Test
    @DisplayName("preview 는 서명한 origin 의 대화와 실행으로만 만들고 안전한 결과를 외부 데이터로 감싼다")
    void previewUsesSignedOriginAndWrapsSafeView() {
        when(snapshots.preview(OWNER, 41L, DRAFT, 3L, 9L, 31L)).thenReturn(view());

        var result = result(call(McpContentDraftSnapshots.PREVIEW, previewArgs()));

        assertThat(result.path("isError").booleanValue()).isFalse();
        String text = text(result);
        assertThat(text).contains("<external-data>", "\"assetIds\":[\"11\"]", "\"omittedAssetIds\":[\"12\"]")
            .doesNotContain("fileName", "photoDir", "payload", "ticket");
        verify(guard, times(2)).requireCurrent(caller);
    }


    @Test
    @DisplayName("인자는 draftId·revision·bindingId 와 snapshotId 뿐이고 그 밖의 모양은 인자 오류 고정 문구다")
    void rejectsUnknownNullAndMistypedArguments() {
        List<ObjectNode> previews = List.of(
            previewArgs().put("ownerUserId", 7),
            previewArgs().put("photoDir", "/tmp"),
            previewArgs().putNull("bindingId"),
            previewArgs().put("revision", "3"),
            previewArgs().put("revision", 3.5),
            previewArgs().put("revision", 0),
            previewArgs().put("bindingId", 0),
            previewArgs().put("bindingId", "9"),
            previewArgs().put("draftId", DRAFT.toString().toUpperCase()),
            (ObjectNode)previewArgs().without("revision"));
        for (ObjectNode args : previews) {
            assertThat(error(call(McpContentDraftSnapshots.PREVIEW, args))).as(args.toString()).isEqualTo("인자 형식이 올바르지 않습니다.\n다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
        }
        List<ObjectNode> savesArgs = List.of(json.createObjectNode(), saveArgs().put("draftId", DRAFT.toString()),
            json.createObjectNode().putNull("snapshotId"), json.createObjectNode().put("snapshotId", "not-a-uuid"),
            json.createObjectNode().put("snapshotId", 5));
        for (ObjectNode args : savesArgs) {
            assertThat(error(call(McpContentDraftSnapshots.SAVE, args))).as(args.toString()).isEqualTo("인자 형식이 올바르지 않습니다.\n다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
        }
        verifyNoInteractions(snapshots, saves);
    }


    @Test
    @DisplayName("bindingId 를 생략하면 요청자 에이전트의 유일한 snapshot 바인딩을 쓰고 정하지 못하면 까닭을 싣는다")
    void choosesSoleBindingOrExplainsWhyNot() {
        var origin = caller.originExecution();
        when(origin.agentId()).thenReturn(5L);
        when(bindings.soleSnapshotBinding(OWNER, 5L)).thenReturn(9L);
        when(snapshots.preview(OWNER, 41L, DRAFT, 3L, 9L, 31L)).thenReturn(view());

        var chosen = result(call(McpContentDraftSnapshots.PREVIEW, (ObjectNode)previewArgs().without("bindingId")));

        assertThat(chosen.path("isError").booleanValue()).isFalse();
        when(bindings.soleSnapshotBinding(OWNER, 5L)).thenThrow(new ContentDraftBindingChoiceException(ContentDraftBindingChoiceException.MANY));
        var many = result(call(McpContentDraftSnapshots.PREVIEW, (ObjectNode)previewArgs().without("bindingId")));
        assertThat(many.path("isError").booleanValue()).isTrue();
        assertThat(json.readTree(text(many)).path("code").stringValue()).isEqualTo("VALIDATION_FAILED");
        assertThat(json.readTree(text(many)).path("message").stringValue()).isEqualTo(ContentDraftBindingChoiceException.MANY);
        verify(snapshots, times(1)).preview(any(), any(), any(), anyLong(), any(), any());
    }


    @Test
    @DisplayName("사전 검사가 실패하면 서비스와 외부 호출이 0회다")
    void blocksBeforeServiceWhenCallerIsNotCurrent() {
        doThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "x")).when(guard).requireCurrent(caller);

        var preview = result(call(McpContentDraftSnapshots.PREVIEW, previewArgs()));
        var save = result(call(McpContentDraftSnapshots.SAVE, saveArgs()));

        assertThat(preview.path("isError").booleanValue()).isTrue();
        assertThat(save.path("isError").booleanValue()).isTrue();
        assertThat(text(preview)).doesNotContain(MARKER, SNAPSHOT.toString());
        verify(snapshots, never()).preview(any(), any(), any(), anyLong(), any(), any());
        verifyNoInteractions(saves);
    }


    @Test
    @DisplayName("브라우저를 사람이 잡았거나 켤 수 없으면 같은 원고 번호로 다시 시작하는 방법을 알린다")
    void retriesSameSnapshotWhenBrowserUnavailable() {
        for (ErrorCode code : List.of(ErrorCode.CONNECTOR_BROWSER_HELD, ErrorCode.CONNECTOR_BROWSER_UNAVAILABLE)) {
            doThrow(new ApiException(code, "browser")).when(saves).save(OWNER, 31L, SNAPSHOT);
            var response = result(call(McpContentDraftSnapshots.SAVE, saveArgs()));
            assertThat(response.path("isError").booleanValue()).isTrue();
            assertThat(text(response)).contains(code.name(), "같은 snapshotId", "다시 부른다");
        }
    }


    @Test
    @DisplayName("사후 검사가 실패하면 만든 행은 두되 결과의 본문과 식별자를 차단한다")
    void blocksResultWhenCallerLosesPermissionAfterwards() {
        var calls = new AtomicInteger();
        doNothing().doThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "x")).when(guard).requireCurrent(caller);
        when(saves.save(OWNER, 31L, SNAPSHOT)).thenAnswer(invocation -> {
            calls.incrementAndGet();
            return new ContentDraftSaveRequestView(SNAPSHOT, UUID.randomUUID(), null, ContentDraftJobStatus.PREVIEW_READY);
        });

        var result = result(call(McpContentDraftSnapshots.SAVE, saveArgs()));

        assertThat(calls).hasValue(1);
        assertThat(result.path("isError").booleanValue()).isTrue();
        assertThat(text(result)).doesNotContain(SNAPSHOT.toString(), "PREVIEW_READY");
    }


    @Test
    @DisplayName("같은 snapshot 의 재호출은 같은 승인 줄과 job 을 돌려주고 typed 오류는 code 만 싣는다")
    void returnsSameRequestAndOnlyErrorCode() {
        var action = UUID.randomUUID();
        when(saves.save(OWNER, 31L, SNAPSHOT))
            .thenReturn(new ContentDraftSaveRequestView(SNAPSHOT, action, null, ContentDraftJobStatus.PREVIEW_READY));

        String first = text(result(call(McpContentDraftSnapshots.SAVE, saveArgs())));
        String second = text(result(call(McpContentDraftSnapshots.SAVE, saveArgs())));

        assertThat(first).isEqualTo(second).contains(action.toString(), "PREVIEW_READY");
        when(snapshots.preview(eq(OWNER), eq(41L), eq(DRAFT), eq(3L), eq(9L), eq(31L)))
            .thenThrow(new ContentDraftException(ErrorCode.CONTENT_DRAFT_STALE, null));
        var stale = result(call(McpContentDraftSnapshots.PREVIEW, previewArgs()));
        assertThat(stale.path("isError").booleanValue()).isTrue();
        assertThat(text(stale)).isEqualTo("{\"code\":\"CONTENT_DRAFT_STALE\",\"next\":\"다음 방법: currentRevision 으로 다시 읽고 고쳐 부른다\"}");
    }


    @Test
    @DisplayName("두 도구 schema 는 소유자·경로 없이 필요한 인자만 받는다")
    void definesStrictSchemas() {
        var tool = new McpContentDraftSnapshots(snapshots, saves, bindings, mock(McpContentDraftTools.class));
        JsonNode preview = json.valueToTree(tool.previewDeclaration()).path("inputSchema");
        JsonNode save = json.valueToTree(tool.saveDeclaration()).path("inputSchema");

        assertThat(preview.path("additionalProperties").booleanValue()).isFalse();
        assertThat(preview.path("properties").propertyNames()).containsExactlyInAnyOrder("draftId", "revision", "bindingId");
        assertThat(preview.path("required")).hasSize(2);
        assertThat(save.path("additionalProperties").booleanValue()).isFalse();
        assertThat(save.path("properties").propertyNames()).containsExactly("snapshotId");
    }


    private ContentDraftSnapshotView view() {
        var blocks = json.createArrayNode();
        blocks.addObject().put("type", "paragraph").put("text", MARKER);
        blocks.addObject().put("type", "image").put("assetId", "11");
        var draft = new CanonicalDraft(1, DRAFT, 3, UUID.randomUUID(), "제목", "분류", json.createArrayNode(), blocks);
        return new ContentDraftSnapshotView(SNAPSHOT, DRAFT, 3, "a".repeat(64), draft, List.of("11"), List.of("12"),
            Instant.parse("2026-10-12T00:00:00Z"));
    }


    private ObjectNode previewArgs() {
        return json.createObjectNode().put("draftId", DRAFT.toString()).put("revision", 3).put("bindingId", 9);
    }


    private ObjectNode saveArgs() {
        return json.createObjectNode().put("snapshotId", SNAPSHOT.toString());
    }


    private JsonNode call(String name, ObjectNode arguments) {
        var copy = arguments.deepCopy();
        copy.putObject(McpCallContext.FIELD).put("sig", "signed");
        var request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", name).set("arguments", copy);
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());
    }


    private static JsonNode result(JsonNode response) {
        assertThat(response.has("error")).as(response.toString()).isFalse();
        return response.path("result");
    }


    private static String error(JsonNode response) {
        assertThat(McpInvalidParams.is(response)).isTrue();
        return McpInvalidParams.text(response);
    }


    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").stringValue();
    }
}
