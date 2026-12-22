package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.orchestration.application.RunWorkLogs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 승인한 화면 조작이 실행 칸을 그대로 넘기고, 결과 글에 넣은 글을 담지 않으며, 멈추면 넘길 탭을 알리는지 본다. */
class BrowserPageActRunnerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Map<String, String> ARGS = Map.of("screen", "S1", "stop_at", "true",
        "plan", "[{\"ref\":\"e1\",\"action\":\"type\",\"text\":\"홍길동\"},{\"ref\":\"e2\",\"action\":\"click\"}]",
        "steps", "1. 「이름」 에 「홍길동」 넣기");

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final BrowserPageActRunner runner = new BrowserPageActRunner(control, acts, owners, mock(AgentExecutionRepository.class), mock(RunWorkLogs.class));


    @BeforeEach
    void setUp() {
        when(control.status(USER)).thenReturn(AgentControlStatus.ALLOWED);
        when(owners.sites()).thenReturn(List.of());
    }


    @Test
    @DisplayName("실행 칸의 탭, 화면 지문, 단계를 그대로 넘기고 멈췄으면 그 탭을 넘길 탭으로 알린다. 결과 글에 넣은 글이 없다")
    void passesPlanAndHandsOff() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        when(acts.actApproved(eq(7L), eq(PageActScreen.unread("T1", List.of())), eq("S1"), eq(steps), eq(true), any())).thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 2, "T1"));

        Map<String, String> args = new HashMap<>(ARGS);
        args.put("tab_id", "T1");

        ControlPlaneActionOutcome outcome = runner.run(USER, args);

        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.handoffTab()).isEqualTo("T1");
        assertThat(outcome.message()).contains("2개").doesNotContain("홍길동", "이름");
    }


    @Test
    @DisplayName("승인한 조작에서 사이트가 띄운 창의 글은 결과 글에 넣지 않는다. 알림창은 닫았다고만 적고, 확인 창이 떠서 멈췄으면 직접 답해 달라고 알린다")
    void reportsDialogs() {
        when(acts.actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenReturn(new PageActResult(PageActStatus.DONE, 2).with(new PageDialogs(null, List.of(new PageDialog("alert", "신청되었습니다")))))
            .thenReturn(new PageActResult(PageActStatus.STOPPED, 0).with(new PageDialogs(new PageDialog("confirm", "신청할까요?"), List.of())));

        ControlPlaneActionOutcome done = runner.run(USER, ARGS);
        assertThat(done.succeeded()).isTrue();
        assertThat(done.message()).contains("2개를 했어요", "알림창은 닫았어요").doesNotContain("신청되었습니다");

        ControlPlaneActionOutcome stopped = runner.run(USER, ARGS);
        assertThat(stopped.succeeded()).isFalse();
        assertThat(stopped.errorCode()).isEqualTo("dialog_open");
        assertThat(stopped.message()).contains("직접 답한 뒤").doesNotContain("신청할까요");
    }


    @Test
    @DisplayName("화면이 바뀌었으면 실패로 끝내고 넘기지 않는다. 스위치가 꺼졌으면 브라우저를 부르지 않는다")
    void failsOnChangedScreenAndSwitchOff() {
        when(acts.actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));

        ControlPlaneActionOutcome changed = runner.run(USER, ARGS);

        assertThat(changed.succeeded()).isFalse();
        assertThat(changed.handoffTab()).isNull();
        assertThat(changed.message()).contains("화면이");
        assertThat(changed.errorCode()).isEqualTo("screen_changed");

        when(control.status(USER)).thenReturn(AgentControlStatus.USER_OFF);
        BrowserPageActs untouched = mock(BrowserPageActs.class);
        assertThat(new BrowserPageActRunner(control, untouched, owners, mock(AgentExecutionRepository.class), mock(RunWorkLogs.class)).run(USER, ARGS).succeeded()).isFalse();
        verify(untouched, never()).actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 쥐고 있으면 human_held, 스위치가 꺼졌으면 switched_off 오류 코드와 그 글로 끝낸다")
    void failsWhileHumanHolds() {
        when(acts.actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        ControlPlaneActionOutcome held = runner.run(USER, ARGS);

        assertThat(held.succeeded()).isFalse();
        assertThat(held.message()).isEqualTo(BrowserTabRunners.HELD);
        assertThat(held.errorCode()).isEqualTo("human_held");
        when(control.status(USER)).thenReturn(AgentControlStatus.ADMIN_OFF);
        ControlPlaneActionOutcome off = runner.run(USER, ARGS);
        assertThat(off.message()).isEqualTo(BrowserTabRunners.SWITCHED_OFF);
        assertThat(off.errorCode()).isEqualTo("switched_off");
    }


    @Test
    @DisplayName("실행 칸의 동작(action)을 단계로 읽고, 동작이 없거나 모르는 동작인 칸은 읽지 않는다")
    void readsPlanActions() {
        assertThat(BrowserPageActRunner.steps("[{\"ref\":\"e1\",\"action\":\"type\",\"text\":\"가\\n나\"},"
            + "{\"ref\":\"e2\",\"action\":\"select\",\"option\":\"2025\"},{\"ref\":\"e3\",\"action\":\"click\"}]"))
                .contains(List.of(PageStep.type("e1", "가\n나"), PageStep.select("e2", "2025"), PageStep.click("e3")));
        assertThat(BrowserPageActRunner.steps(ARGS.get("plan"))).contains(List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")));
        assertThat(BrowserPageActRunner.steps("[{\"ref\":\"e1\",\"action\":\"drag\"}]")).isEmpty();
        assertThat(BrowserPageActRunner.steps("[{\"ref\":\"e1\",\"type\":true,\"text\":\"홍길동\"}]")).isEmpty();
    }


    @Test
    @DisplayName("문단을 나누는 사이 칸의 글이 비었으면 실패로 끝내고 확인하라고 알린다")
    void reportsEditorCleared() {
        when(acts.actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.EDITOR_CLEARED, 0));

        ControlPlaneActionOutcome cleared = runner.run(USER, ARGS);

        assertThat(cleared.succeeded()).isFalse();
        assertThat(cleared.message()).contains("글이 비어").doesNotContain("홍길동");
    }


    @Test
    @DisplayName("실패는 까닭마다 오류 코드를 적고, 문단을 나누는 사이 글이 빈 결과는 editor_cleared 다")
    void failuresCarryErrorCodes() {
        for (var pair : List.of(List.of(PageActStatus.BROWSER_STOPPED, "browser_stopped"), List.of(PageActStatus.UNKNOWN_TAB, "unknown_tab"),
            List.of(PageActStatus.NON_PUBLIC_ADDRESS, "non_public_address"), List.of(PageActStatus.TAKEN_OVER, "taken_over"),
            List.of(PageActStatus.EDITOR_CLEARED, "editor_cleared"))) {
            when(acts.actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult((PageActStatus)pair.get(0), 0));

            ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

            assertThat(outcome.succeeded()).isFalse();
            assertThat(outcome.errorCode()).isEqualTo(pair.get(1));
        }
    }


    @Test
    @DisplayName("단계 목록을 읽지 못하면 실행하지 않는다")
    void refusesBrokenPlan() {
        assertThat(runner.run(USER, Map.of("screen", "S1", "plan", "{broken")).succeeded()).isFalse();
        verify(acts, never()).actApproved(anyLong(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any());
    }
}
