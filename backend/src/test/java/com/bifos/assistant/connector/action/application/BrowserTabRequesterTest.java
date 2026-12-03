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

/** 화면 조작 카드의 줄이 페이지 글로 위조되지 않고 실행 칸을 숨기는지 본다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). */
class BrowserTabRequesterTest {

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
    @DisplayName("스위치는 켜짐 상태로 끄기·켜기를, 고르기는 선택지 이름을 보이고, 여러 줄 글은 두 칸 들여 쓰며 실행 칸에 동작 이름을 적는다")
    @SuppressWarnings("unchecked")
    void actCardShowsToggleSelectAndParagraphs() {
        ControlPlaneApprovals approvals = mock(ControlPlaneApprovals.class);
        when(approvals.request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), anyMap()))
            .thenReturn(new ControlPlaneApprovalRequest(UUID.randomUUID(), true, ActionStatus.PENDING));

        new BrowserTabRequester(approvals).requestAct(USER, 3L, new BrowserActRequest("T1", "S1", "편집", "www.example.com", List.of(
            new BrowserActRequest.Step(PageStep.type("e1", "첫 문단\n\n2. 「저장」 누르기"), "소개"),
            new BrowserActRequest.Step(PageStep.select("e2", "2025"), "시작 연도"),
            new BrowserActRequest.Step(PageStep.click("e3"), "인맥에게 알리기", true),
            new BrowserActRequest.Step(PageStep.click("e4"), "진행 중", false),
            new BrowserActRequest.Step(PageStep.click("e5"), "저장")), null));

        ArgumentCaptor<Map<String, String>> args = ArgumentCaptor.forClass(Map.class);
        verify(approvals).request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), args.capture());
        assertThat(args.getValue().get("steps")).isEqualTo("1. 「소개」 에 넣기\n  첫 문단\n  \n  2. 「저장」 누르기\n"
            + "2. 「시작 연도」 에서 「2025」 고르기\n3. 「인맥에게 알리기」 끄기\n4. 「진행 중」 켜기\n5. 「저장」 누르기");
        assertThat(args.getValue().get("plan")).contains("{\"ref\":\"e2\",\"action\":\"select\",\"option\":\"2025\"}",
            "{\"ref\":\"e5\",\"action\":\"click\"}");
    }


    @Test
    @DisplayName("README 이미지 주소에 GitHub 커밋 해시가 있으면 원문이 보이는 승인 카드를 띄운다")
    @SuppressWarnings("unchecked")
    void requestsApprovalForReadmeWithGithubCommitImage() {
        ControlPlaneApprovals approvals = mock(ControlPlaneApprovals.class);
        when(approvals.request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), anyMap()))
            .thenReturn(new ControlPlaneApprovalRequest(UUID.randomUUID(), true, ActionStatus.PENDING));
        String readme = "# 사용량\n\n![사용량](https://raw.githubusercontent.com/owner/repo/"
            + "a1".repeat(20) + "/agent-usage.svg)";

        Map<String, Object> answer = new BrowserTabRequester(approvals).requestAct(USER, 3L,
            new BrowserActRequest("T1", "S1", "README 편집", "github.com",
                List.of(new BrowserActRequest.Step(PageStep.type("e1", readme), "README")), null));

        assertThat(answer).containsEntry("status", "approval_requested");
        ArgumentCaptor<Map<String, String>> args = ArgumentCaptor.forClass(Map.class);
        verify(approvals).request(eq(USER), eq(3L), eq(ControlPlaneActions.BROWSER_PAGE_ACT), anyString(), args.capture());
        String card = ControlPlaneActions.cardArgs(ControlPlaneActions.BROWSER_PAGE_ACT,
            JsonMapper.builder().build().writeValueAsString(args.getValue()));
        assertThat(card).contains(readme.substring(readme.indexOf("![사용량]"))).doesNotContain("[가림]");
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
