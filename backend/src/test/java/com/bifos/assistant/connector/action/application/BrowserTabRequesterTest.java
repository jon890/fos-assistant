package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneApprovalRequest;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 조작 카드의 줄과 실행 칸을 본다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
class BrowserTabRequesterTest {

    @Test
    @DisplayName("켜고 끄는 대상은 지금 상태를 뒤집는 「끄기」 와 「켜기」 로, 라디오 단추는 「고르기」 로, 고르기는 선택지 이름으로, 여러 줄 글은 들여 써서 보이고 실행 칸에는 동작 종류를 적는다")
    @SuppressWarnings("unchecked")
    void actCardShowsToggleSelectAndParagraphs() {
        ControlPlaneApprovals approvals = mock(ControlPlaneApprovals.class);
        when(approvals.request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), anyMap()))
            .thenReturn(new ControlPlaneApprovalRequest(UUID.randomUUID(), true, ActionStatus.PENDING));

        new BrowserTabRequester(approvals).requestAct(USER, 3L, new BrowserActRequest("T1", "S1", "프로필", "www.linkedin.com", List.of(
            new BrowserActRequest.Step(PageStep.type("e1", "첫 문단\n\n둘째 문단"), "소개"),
            new BrowserActRequest.Step(PageStep.select("e2", "2026"), "종료 연도"),
            new BrowserActRequest.Step(PageStep.click("e3"), "인맥 알림", true, false),
            new BrowserActRequest.Step(PageStep.click("e4"), "진행 중", false, false),
            new BrowserActRequest.Step(PageStep.click("e5"), "공개", true, true),
            new BrowserActRequest.Step(PageStep.click("e6"), "저장")), null));

        ArgumentCaptor<Map<String, String>> args = ArgumentCaptor.forClass(Map.class);
        verify(approvals).request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), args.capture());
        assertThat(args.getValue().get("steps")).isEqualTo("""
            1. 「소개」 에 넣기
              첫 문단
             \s
              둘째 문단
            2. 「종료 연도」 에서 「2026」 고르기
            3. 「인맥 알림」 끄기
            4. 「진행 중」 켜기
            5. 「공개」 고르기
            6. 「저장」 누르기""");
        assertThat(args.getValue().get("plan")).isEqualTo("[{\"ref\":\"e1\",\"action\":\"type\",\"text\":\"첫 문단\\n\\n둘째 문단\"},"
            + "{\"ref\":\"e2\",\"action\":\"select\",\"option\":\"2026\"},{\"ref\":\"e3\",\"action\":\"click\"},"
            + "{\"ref\":\"e4\",\"action\":\"click\"},{\"ref\":\"e5\",\"action\":\"click\"},{\"ref\":\"e6\",\"action\":\"click\"}]");
    }


    @Test
    @DisplayName("화면 조작 카드는 단계마다 요소 이름과 넣을 글을 한 줄씩 보이고, 멈출 곳을 적고, 실행 칸은 카드에서 뺀다")
    @SuppressWarnings("unchecked")
    void actCardShowsStepsAndHidesExecutionFields() {
        ControlPlaneApprovals approvals = mock(ControlPlaneApprovals.class);
        when(approvals.request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), anyMap()))
            .thenReturn(new ControlPlaneApprovalRequest(UUID.randomUUID(), true, ActionStatus.PENDING));

        Map<String, Object> answer = new BrowserTabRequester(approvals).requestAct(USER, 3L, new BrowserActRequest("T1", "S1", "신청\n서",
            "booking.example.com", List.of(new BrowserActRequest.Step(PageStep.type("e1", "홍길동"), "이름"),
                new BrowserActRequest.Step(PageStep.click("e3"), "다음")),
            "신청하기"));

        assertThat(answer).containsEntry("status", "approval_requested");
        ArgumentCaptor<Map<String, String>> args = ArgumentCaptor.forClass(Map.class);
        verify(approvals).request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), args.capture());
        assertThat(args.getValue())
            .containsEntry("page", "신청 서 · booking.example.com")
            .containsEntry("steps", "1. 「이름」 에 「홍길동」 넣기\n2. 「다음」 누르기")
            .containsEntry("tab_id", "T1")
            .containsEntry("screen", "S1")
            .containsEntry("stop_at", "true");
        assertThat(args.getValue().get("stop")).contains("신청하기");
        String card = ControlPlaneActions.cardArgs(ControlPlaneActions.BROWSER_PAGE_ACT,
            JsonMapper.builder().build().writeValueAsString(args.getValue()));
        assertThat(card).contains("홍길동").doesNotContain("\"plan\"", "\"screen\"", "\"tab_id\"", "\"stop_at\"");
    }


    @Test
    @DisplayName("넣을 글이 카드 가림에 걸리면 카드를 띄우지 않는다")
    void refusesHiddenText() {
        ControlPlaneApprovals approvals = mock(ControlPlaneApprovals.class);

        Map<String, Object> answer = new BrowserTabRequester(approvals).requestAct(USER, 3L, new BrowserActRequest("T1", "S1", "t", "a.example.com",
            List.of(new BrowserActRequest.Step(PageStep.type("e1", "Bearer " + "x".repeat(40)), "메모")), null));

        assertThat(answer).containsEntry("status", "text_not_displayable");
        verify(approvals, never()).request(eq(USER), anyLong(), anyString(), anyString(), anyMap());
    }


    private static final CurrentUser USER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
}
