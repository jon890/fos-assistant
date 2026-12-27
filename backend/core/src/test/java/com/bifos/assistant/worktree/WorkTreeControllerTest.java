package com.bifos.assistant.worktree;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.worktree.application.ApprovalRetries;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryResult;
import com.bifos.assistant.worktree.application.WorkTreeService;
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeNow;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView;
import com.bifos.assistant.shared.contract.common.ChatPlace;
import com.bifos.assistant.worktree.presentation.WorkTreeController;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class WorkTreeControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final UUID ROOM = UUID.fromString("019a0000-0000-7000-8000-000000000001");
    private static final UUID ACTION = UUID.fromString("019a0000-0000-7000-8000-000000000002");

    private final WorkTreeService service = mock(WorkTreeService.class);
    private final ApprovalRetries retries = mock(ApprovalRetries.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new WorkTreeController(service, retries, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(matchesContract("agent"))
        .build();


    @Test
    @DisplayName("웹 토큰의 사용자로 보드를 읽고 대기와 진행 중 작업을 계약의 칸 이름(now.wait, 대기 항목의 이어 하기 열쇠 resumeKey 포함)과 모양으로 낸다")
    void returnsContractFields() throws Exception {
        when(currentUser.require()).thenReturn(MEMBER);
        WorkTreeItem approval = new WorkTreeItem("approval:" + ACTION, WorkTreeKindView.APPROVAL, WorkTreeColumnView.WAITING, "메일 보내기", null,
            Instant.parse("2026-12-04T01:00:00Z"),
            new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, "메일 보내기", null, null, null, null, "not_executable", true, null),
            List.of(new WorkTreeStep(WorkTreeStepKindView.APPROVAL, "a@example.com", null, "REJECTED", null, null, ACTION, "not_executable", true,
                null, false)),
            new ChatPlace(ROOM, 41L, null, null), false, false, List.of(), null);
        WorkTreeItem running = new WorkTreeItem("task:42", WorkTreeKindView.TASK, WorkTreeColumnView.RUNNING, null, null,
            Instant.parse("2026-12-04T02:00:00Z"), new WorkTreeNow(null, null, null, null, 2, 5, null, null, false, null), List.of(), null, true, false,
            List.of(new MessageFile(11L, "그림", "figure.png", MessageFileType.IMAGE, false)), null);
        WorkTreeItem login = new WorkTreeItem("task:43", WorkTreeKindView.TASK, WorkTreeColumnView.WAITING, "두유 주문", null,
            Instant.parse("2026-12-04T03:00:00Z"), new WorkTreeNow(WorkTreeWaitView.HANDOFF, "login", "네이버 쇼핑", null, null, null, null, null, false, null),
            List.of(), new ChatPlace(ROOM, 43L, null, "task:43"), false, false, List.of(), "action:" + ACTION);
        when(service.board(MEMBER)).thenReturn(new WorkTreeView(List.of(approval, login), List.of(running)));

        mvc.perform(get("/api/v1/work-tree"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.waiting[0].key").value("approval:" + ACTION))
            .andExpect(jsonPath("$.waiting[0].kind").value("APPROVAL"))
            .andExpect(jsonPath("$.waiting[0].column").value("WAITING"))
            .andExpect(jsonPath("$.waiting[0].now.wait").value("APPROVAL"))
            .andExpect(jsonPath("$.waiting[0].now.refusal").value("not_executable"))
            .andExpect(jsonPath("$.waiting[0].now.retry").value(true))
            .andExpect(jsonPath("$.waiting[0].steps[0].actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$.waiting[0].steps[0].retry").value(true))
            .andExpect(jsonPath("$.waiting[0].chat.conversationId").value(ROOM.toString()))
            .andExpect(jsonPath("$.waiting[0].files").isArray())
            .andExpect(jsonPath("$.waiting[1].resumeKey").value("action:" + ACTION))
            .andExpect(jsonPath("$.running[0].files[0].type").value("IMAGE"))
            .andExpect(jsonPath("$.running[0].key").value("task:42"))
            .andExpect(jsonPath("$.running[0].now.done").value(2))
            .andExpect(jsonPath("$.running[0].now.total").value(5))
            .andExpect(jsonPath("$.running[0].elsewhere").value(true));
        verify(service).board(MEMBER);
    }


    @Test
    @DisplayName("다시 시도는 웹 토큰의 사용자와 본문의 대화 번호로 서버 동작을 부르고, 넣은 대기 글 번호와 확인한 승인 줄을 계약의 모양으로 낸다")
    void retriesApproval() throws Exception {
        when(currentUser.require()).thenReturn(MEMBER);
        ConnectorActionView closed = new ConnectorActionView(ACTION, "drive", "upload", "올리기", ToolRisk.WRITE, ActionStatus.REJECTED,
            "{\"to\":\"a@example.com\"}", null, "not_executable", Instant.parse("2026-12-04T01:00:00Z"), Instant.parse("2026-12-04T02:00:00Z"),
            false, false, Map.of(), false, Instant.parse("2026-12-04T01:30:00Z"), null);
        when(retries.retry(MEMBER, ACTION, ROOM)).thenReturn(new ApprovalRetryResult(31L, closed));

        mvc.perform(post("/api/v1/work-tree/approvals/{actionId}/retry", ACTION).contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"" + ROOM + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pendingId").value(31))
            .andExpect(jsonPath("$.action.actionId").value(ACTION.toString()))
            .andExpect(jsonPath("$.action.status").value("REJECTED"))
            .andExpect(jsonPath("$.action.acknowledgedAt").exists());
        verify(retries).retry(MEMBER, ACTION, ROOM);
    }


    @Test
    @DisplayName("다시 시도할 수 없는 줄은 409 CONNECTOR_ACTION_NOT_RETRYABLE 이고, 대화 번호가 없는 본문은 서버 동작을 부르지 않고 400 이다")
    void rejectsRetry() throws Exception {
        when(currentUser.require()).thenReturn(MEMBER);
        when(retries.retry(MEMBER, ACTION, ROOM)).thenThrow(new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_RETRYABLE, "not retryable"));

        mvc.perform(post("/api/v1/work-tree/approvals/{actionId}/retry", ACTION).contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"" + ROOM + "\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONNECTOR_ACTION_NOT_RETRYABLE"));
        mvc.perform(post("/api/v1/work-tree/approvals/{actionId}/retry", ACTION).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest());
        verify(retries).retry(MEMBER, ACTION, ROOM);
    }
}
