package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.GrantPeriod;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialSummaries;
import com.bifos.assistant.connector.approval.application.dto.ConnectorConversationGrantView;
import com.bifos.assistant.connector.approval.application.dto.ConnectorGrantView;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionController;
import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftJobs;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftSaveApproval;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.CheckoutActionSummary;
import com.bifos.assistant.shared.contract.common.FinancialActionSummary;
import com.bifos.assistant.shared.contract.common.Normalization;
import com.bifos.assistant.shared.contract.common.Notice;
import com.bifos.assistant.shared.contract.common.Option;
import com.bifos.assistant.shared.contract.common.PreparedActionDisplay;
import com.bifos.assistant.shared.contract.common.Row;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class ConnectorActionControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final UUID CONVERSATION = UUID.fromString("019a0000-0000-7000-8000-000000000001");
    private static final UUID ACTION = UUID.fromString("019a0000-0000-7000-8000-000000000002");
    private static final ConnectorActionView PENDING = new ConnectorActionView(
        ACTION,
        "demo-notes",
        "write_note",
        "메모 쓰기",
        ToolRisk.WRITE,
        ActionStatus.PENDING,
        "{\"text\":\"안녕\"}",
        null,
        null,
        Instant.parse("2026-10-01T00:00:00Z"),
        Instant.parse("2026-10-02T00:00:00Z"),
        true,
        true,
        Map.of("text", "내용"),
        false,
        null,
        null);

    private final ConnectorActionService service = mock(ConnectorActionService.class);
    private final ConversationAccess conversations = mock(ConversationAccess.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ContentDraftSaveApproval contentDrafts = mock(ContentDraftSaveApproval.class);
    private final ContentDraftJobs contentDraftJobs = mock(ContentDraftJobs.class);
    private final ConnectorFinancialSummaries financialSummaries = mock(ConnectorFinancialSummaries.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
        new ConnectorActionController(service, contentDrafts, contentDraftJobs, financialSummaries, conversations, currentUser,
            mock(ConnectorActionRoots.class)))
        .setControllerAdvice(new GlobalExceptionHandler())
        // 대화 영역 경로는 대화 계약, 나머지 경로는 플러그인 연결 계약과 대조한다.
        .alwaysExpect(ConnectorsContract.matches())
        .build();


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
    }


    @Test
    @DisplayName("승인 응답에 주문서, 표시 항목과 브라우저 대기 순서를 함께 담는다")
    void returnsCheckoutDisplayAndQueue() throws Exception {
        var queued = PENDING.withBrowserQueue(BrowserQueueView.queued(2));
        when(service.approve(MEMBER, ACTION, null, false)).thenReturn(queued);
        var checkout = new CheckoutActionSummary(true, "두유", "가게", List.of(new Option("맛", "담백")), 1, 3000L, 0L, 3000L, false, null);
        when(financialSummaries.checkoutOf(MEMBER, ACTION)).thenReturn(Optional.of(checkout));
        var display = new PreparedActionDisplay(true, List.of(), "주문서", List.of(new Row("수량", "1")), List.of(new Notice("info", "확인")));
        when(financialSummaries.displays(MEMBER, List.of(ACTION))).thenReturn(Map.of(ACTION, display));

        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.checkout.options[0].value").value("담백"))
            .andExpect(jsonPath("$.display.rows[0].value").value("1"))
            .andExpect(jsonPath("$.display.notices[0].text").value("확인"))
            .andExpect(jsonPath("$.browserQueue.state").value("QUEUED"))
            .andExpect(jsonPath("$.browserQueue.ahead").value(2));
    }


    @Test
    @DisplayName("위험도와 상태가 비어 있는 줄은 두 JSON 칸을 null로 남긴다")
    void keepsNullRiskAndStatus() {
        var action = new ConnectorActionView(ACTION, "demo-notes", null, "메모", null, null, null, null, null,
            PENDING.createdAt(), null, false, false, Map.of(), false, null, null);
        var json = JsonMapper.builder().build().valueToTree(ConnectorActionDtos.actionView(action));
        assertThat(json.path("risk").isNull()).isTrue();
        assertThat(json.path("status").isNull()).isTrue();
    }


    @Test
    @DisplayName("대화의 승인 줄 목록은 공개 식별자를 대화 번호로 바꿔 읽고 약속한 칸을 모두 낸다")
    void listResolvesConversationAndReturnsContractFields() throws Exception {
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(service.listForConversation(MEMBER, 42L)).thenReturn(List.of(PENDING));

        mvc.perform(get("/api/v1/chat/conversations/{id}/connector-actions", CONVERSATION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].display").isEmpty())
            .andExpect(jsonPath("$[0].acknowledgedAt").isEmpty())
            .andExpect(jsonPath("$[0].requestedBy").isEmpty())
            .andExpect(jsonPath("$[0].checkout").isEmpty())
            .andExpect(jsonPath("$[0].contentDraft").isEmpty())
            .andExpect(jsonPath("$[0].financial").isEmpty())
            .andExpect(jsonPath("$[0].actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$[0].connectorId").value("demo-notes"))
            .andExpect(jsonPath("$[0].toolName").value("write_note"))
            .andExpect(jsonPath("$[0].title").value("메모 쓰기"))
            .andExpect(jsonPath("$[0].risk").value("WRITE"))
            .andExpect(jsonPath("$[0].status").value("PENDING"))
            .andExpect(jsonPath("$[0].argsJson").value("{\"text\":\"안녕\"}"))
            .andExpect(jsonPath("$[0].resultText").isEmpty())
            .andExpect(jsonPath("$[0].errorCode").isEmpty())
            .andExpect(jsonPath("$[0].createdAt").exists())
            .andExpect(jsonPath("$[0].expiresAt").exists())
            .andExpect(jsonPath("$[0].grantAllowed").value(true))
            .andExpect(jsonPath("$[0].hiddenArgs").value(true))
            .andExpect(jsonPath("$[0].argLabels.text").value("내용"))
            .andExpect(jsonPath("$[0].conversationGrantAllowed").value(false));
    }


    @Test
    @DisplayName("대화의 에이전트와 다른 에이전트가 요청한 줄에 그 이름표를 붙인다")
    void attachesRequesterLabel() throws Exception {
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(service.listForConversation(MEMBER, 42L)).thenReturn(List.of(PENDING));
        when(service.requestersOf(MEMBER, 42L, List.of(ACTION)))
            .thenReturn(Map.of(ACTION, new AgentLabel("shopper", "쇼핑 담당", "🛍️", "ROSE")));

        mvc.perform(get("/api/v1/chat/conversations/{id}/connector-actions", CONVERSATION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].requestedBy.code").value("shopper"))
            .andExpect(jsonPath("$[0].requestedBy.name").value("쇼핑 담당"))
            .andExpect(jsonPath("$[0].requestedBy.icon").value("🛍️"))
            .andExpect(jsonPath("$[0].requestedBy.color").value("ROSE"));
    }


    @Test
    @DisplayName("금융 요약은 금융 줄에만 붙고 승인과 거절 응답에도 그 줄의 요약을 붙인다")
    void attachesFinancialSummaryOnlyToFinancialLines() throws Exception {
        UUID financialAction = UUID.fromString("019a0000-0000-7000-8000-000000000004");
        var financialView = new ConnectorActionView(financialAction, "tossinvest", "create_order", "주문 넣기", ToolRisk.FINANCIAL,
            ActionStatus.PENDING, "{}", null, null, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-02T00:00:00Z"),
            false, false, Map.of(), false, null, null);
        var summary = new FinancialActionSummary(true, "7", "CREATE", "ABC", "NASDAQ", "USD", "BUY", null, "25", null, "MARKET",
            "DAY", null, List.of(new Normalization("timeInForce", null, "DAY")));
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(service.listForConversation(MEMBER, 42L)).thenReturn(List.of(PENDING, financialView));
        when(financialSummaries.summaries(MEMBER, List.of(financialAction))).thenReturn(Map.of(financialAction, summary));
        when(financialSummaries.summaryOf(MEMBER, financialAction)).thenReturn(Optional.of(summary));
        when(service.approve(MEMBER, financialAction, null, false)).thenReturn(financialView);
        when(service.reject(MEMBER, financialAction)).thenReturn(financialView);
        when(service.reject(MEMBER, ACTION)).thenReturn(PENDING);

        mvc.perform(get("/api/v1/chat/conversations/{id}/connector-actions", CONVERSATION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].financial").isEmpty())
            .andExpect(jsonPath("$[1].financial.available").value(true))
            .andExpect(jsonPath("$[1].financial.accountSeq").value("7"))
            .andExpect(jsonPath("$[1].financial.orderAmount").value("25"))
            .andExpect(jsonPath("$[1].financial.quantity").isEmpty())
            .andExpect(jsonPath("$[1].financial.normalization[0].field").value("timeInForce"))
            .andExpect(jsonPath("$[1].financial.normalization[0].after").value("DAY"));
        // 금융이 아닌 줄의 번호는 요약 조회에 넘기지 않는다.
        verify(financialSummaries).summaries(MEMBER, List.of(financialAction));
        mvc.perform(post("/api/v1/connector-actions/{id}/approve", financialAction))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.financial.accountSeq").value("7"));
        mvc.perform(post("/api/v1/connector-actions/{id}/reject", financialAction))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.financial.accountSeq").value("7"));
        mvc.perform(post("/api/v1/connector-actions/{id}/reject", ACTION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.financial").isEmpty());
    }


    @Test
    @DisplayName("남의 대화의 승인 줄 목록은 다른 대화 경로와 같은 CONVERSATION_NOT_FOUND 이고 줄을 읽지 않는다")
    void listOfForeignConversationIsNotFound() throws Exception {
        when(conversations.requireOwnId(MEMBER, CONVERSATION))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));

        mvc.perform(get("/api/v1/chat/conversations/{id}/connector-actions", CONVERSATION))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));

        verify(service, never()).listForConversation(any(), any());
    }


    @Test
    @DisplayName("승인은 grant 를 기간으로 읽어 넘기고 승인한 줄을 돌려준다")
    void approvePassesGrantPeriod() throws Exception {
        when(service.approve(MEMBER, ACTION, GrantPeriod.TODAY, false)).thenReturn(PENDING);

        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"grant\":\"TODAY\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$.argLabels.text").value("내용"));
    }


    @Test
    @DisplayName("grant 가 null 이거나 본문이 없으면 허락 없는 승인이다")
    void approveWithoutGrantPassesNull() throws Exception {
        when(service.approve(MEMBER, ACTION, null, false)).thenReturn(PENDING);

        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"grant\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"));
        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)).andExpect(status().isOk());
    }


    @Test
    @DisplayName("원고 job 링크가 있는 줄의 승인은 원고 저장 승인으로 넘기고 일반 승인을 부르지 않는다")
    void approveRoutesContentDraftLineByJobLink() throws Exception {
        when(contentDrafts.select(MEMBER, ACTION)).thenReturn(Optional.of(ACTION));
        when(contentDrafts.approve(MEMBER, ACTION, null, false)).thenReturn(PENDING);
        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)).andExpect(status().isOk());
        verify(contentDrafts).approve(MEMBER, ACTION, null, false);
        verify(service, never()).approve(any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("grant 가 모르는 글이면 400 VALIDATION_FAILED 이고 승인하지 않는다")
    void approveWithUnknownGrantIsBadRequest() throws Exception {
        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"grant\":\"FOREVER\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(service, never()).approve(any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("PENDING 이 아닌 줄의 승인은 409 CONNECTOR_ACTION_NOT_PENDING 이다")
    void approveOfFinishedActionIsConflict() throws Exception {
        when(service.approve(MEMBER, ACTION, null, false))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "not pending"));

        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONNECTOR_ACTION_NOT_PENDING"));
    }


    @Test
    @DisplayName("거절은 거절한 줄을 돌려주고, 남의 줄이면 404 CONNECTOR_ACTION_NOT_FOUND 다")
    void rejectReturnsActionOrNotFound() throws Exception {
        UUID foreign = UUID.fromString("019a0000-0000-7000-8000-000000000003");
        when(service.reject(MEMBER, ACTION)).thenReturn(PENDING);
        when(service.reject(MEMBER, foreign))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_FOUND, "no such action"));

        mvc.perform(post("/api/v1/connector-actions/{id}/reject", ACTION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$.argLabels.text").value("내용"));
        mvc.perform(post("/api/v1/connector-actions/{id}/reject", foreign))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONNECTOR_ACTION_NOT_FOUND"));
    }


    @Test
    @DisplayName("결과를 모르는 줄의 확인은 서비스가 돌려준 줄을 확인 시각과 함께 내고, 없는 줄은 404 CONNECTOR_ACTION_NOT_FOUND 다")
    void acknowledgeReturnsActionOrNotFound() throws Exception {
        UUID foreign = UUID.fromString("019a0000-0000-7000-8000-000000000003");
        Instant at = Instant.parse("2026-12-01T00:00:00Z");
        var unknown = new ConnectorActionView(ACTION, "demo-notes", "write_note", "메모 쓰기", ToolRisk.WRITE, ActionStatus.UNKNOWN,
            "{}", null, null, Instant.parse("2026-10-01T00:00:00Z"), null, false, false, Map.of(), false, at, null);
        when(service.acknowledge(MEMBER, ACTION)).thenReturn(unknown);
        when(service.acknowledge(MEMBER, foreign))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_FOUND, "no such action"));

        mvc.perform(post("/api/v1/connector-actions/{id}/acknowledge", ACTION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$.status").value("UNKNOWN"))
            .andExpect(jsonPath("$.acknowledgedAt").exists());
        mvc.perform(post("/api/v1/connector-actions/{id}/acknowledge", foreign))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONNECTOR_ACTION_NOT_FOUND"));
    }


    @Test
    @DisplayName("허락 목록은 grantId, connectorId, toolName, title, expiresAt 을 낸다")
    void grantsReturnContractFields() throws Exception {
        when(service.grants(MEMBER))
            .thenReturn(List.of(new ConnectorGrantView(
                5L, "demo-notes", "write_note", "메모 쓰기", Instant.parse("2026-10-02T00:00:00Z"))));

        mvc.perform(get("/api/v1/connector-grants"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].length()").value(5))
            .andExpect(jsonPath("$[0].title").value("메모 쓰기"))
            .andExpect(jsonPath("$[0].grantId").value(5))
            .andExpect(jsonPath("$[0].connectorId").value("demo-notes"))
            .andExpect(jsonPath("$[0].toolName").value("write_note"))
            .andExpect(jsonPath("$[0].expiresAt").exists());
    }


    @Test
    @DisplayName("허락을 거두면 본문 없는 204 이고, 남의 허락이면 404 CONNECTOR_ACTION_NOT_FOUND 다")
    void revokeGrantReturnsNoContentOrNotFound() throws Exception {
        doThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_FOUND, "no such grant"))
            .when(service)
            .revokeGrant(MEMBER, 6L);

        mvc.perform(delete("/api/v1/connector-grants/{id}", 5L))
            .andExpect(status().isNoContent())
            .andExpect(content().string(""));
        mvc.perform(delete("/api/v1/connector-grants/{id}", 6L))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONNECTOR_ACTION_NOT_FOUND"));

        verify(service).revokeGrant(MEMBER, 5L);
    }


    @Test
    @DisplayName("conversationGrant 가 참이면 대화 허락을 함께 주는 승인으로 넘긴다")
    void approvePassesConversationGrant() throws Exception {
        when(service.approve(MEMBER, ACTION, null, true)).thenReturn(PENDING);

        mvc.perform(post("/api/v1/connector-actions/{id}/approve", ACTION)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"grant\":null,\"conversationGrant\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.actionId").value(ACTION.toString()));

        verify(service).approve(MEMBER, ACTION, null, true);
    }


    @Test
    @DisplayName("대화 허락 목록은 주인의 대화 번호로 읽고 grantId, title, expiresAt, agentName 만 낸다")
    void conversationGrantsReturnContractFields() throws Exception {
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(service.conversationGrants(MEMBER, 42L))
            .thenReturn(List.of(new ConnectorConversationGrantView(
                7L, "메모 쓰기", Instant.parse("2026-10-13T00:00:00Z"), "글 다듬기")));

        mvc.perform(get("/api/v1/chat/conversations/{id}/connector-conversation-grants", CONVERSATION))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].length()").value(4))
            .andExpect(jsonPath("$[0].grantId").value(7))
            .andExpect(jsonPath("$[0].title").value("메모 쓰기"))
            .andExpect(jsonPath("$[0].expiresAt").exists())
            .andExpect(jsonPath("$[0].agentName").value("글 다듬기"));
    }


    @Test
    @DisplayName("대화 허락을 거두면 204 이고, 남의 대화면 CONVERSATION_NOT_FOUND 로 거두지 않는다")
    void revokeConversationGrantChecksConversationOwner() throws Exception {
        UUID foreign = UUID.fromString("019a0000-0000-7000-8000-000000000009");
        when(conversations.requireOwnId(MEMBER, CONVERSATION)).thenReturn(42L);
        when(conversations.requireOwnId(MEMBER, foreign))
            .thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));

        mvc.perform(delete("/api/v1/chat/conversations/{id}/connector-conversation-grants/{grantId}", CONVERSATION, 7L))
            .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/chat/conversations/{id}/connector-conversation-grants/{grantId}", foreign, 7L))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));

        verify(service).revokeConversationGrant(MEMBER, 42L, 7L);
        verify(service, never()).revokeConversationGrant(MEMBER, null, 7L);
    }
}
