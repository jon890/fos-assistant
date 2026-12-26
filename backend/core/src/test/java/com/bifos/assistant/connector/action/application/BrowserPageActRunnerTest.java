package com.bifos.assistant.connector.action.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageActBlock;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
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

    private static final PageDialogs CONFIRM = new PageDialogs(new PageDialog("confirm", "신청할까요?"), List.of());

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final BrowserPageActRunner runner = new BrowserPageActRunner(control, acts, owners, mock(AgentExecutionRepository.class), mock(RunWorkLogs.class), cardKeys());


    @BeforeEach
    void setUp() {
        when(control.status(USER)).thenReturn(AgentControlStatus.ALLOWED);
        when(owners.sites()).thenReturn(List.of());
    }


    @Test
    @DisplayName("실행 칸의 탭, 화면 지문, 단계를 그대로 넘기고 멈췄으면 그 탭을 넘길 탭으로 알린다. 결과 글에 넣은 글이 없다")
    void passesPlanAndHandsOff() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        when(acts.actApproved(eq(browser(7L)), eq(PageActScreen.unread("T1", List.of())), eq("S1"), eq(steps), eq(true), any())).thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 2, "T1"));

        Map<String, String> args = new HashMap<>(ARGS);
        args.put("tab_id", "T1");

        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(USER.id());

        ControlPlaneActionOutcome outcome = runner.run(USER, args, action);

        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.handoffTab()).isEqualTo("T1");
        assertThat(outcome.message()).contains("2개").doesNotContain("홍길동", "이름");
    }


    @Test
    @DisplayName("승인한 조작에서 팝업이 단추를 덮었으면 덮였다고 알리고, 사이트가 쓴 팝업의 이름은 결과 글에 넣지 않는다")
    void reportsCover() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of());
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenReturn(PageActResult.covered(0, "T1", null, cover)).thenReturn(PageActResult.covered(1, "T1", null, cover));

        ControlPlaneActionOutcome none = runner.run(USER, ARGS);
        assertThat(none.succeeded()).isFalse();
        assertThat(none.errorCode()).isEqualTo("covered");
        assertThat(none.message()).contains("덮고 있어 아무것도 하지 않았어요").doesNotContain("오늘의 광고");

        ControlPlaneActionOutcome some = runner.run(USER, ARGS);
        assertThat(some.succeeded()).isTrue();
        assertThat(some.message()).contains("조작 1개를 한 뒤", "남은 1개는 멈췄어요").doesNotContain("오늘의 광고");
    }


    @Test
    @DisplayName("서버가 허락하지 않아 하지 않은 승인 조작이면 화면이 달라졌다고 하지 않고 직접 해 달라고 알린다")
    void reportsBlockedAct() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(PageActResult.blocked(null, PageActBlock.HUMAN_ONLY));

        ControlPlaneActionOutcome blocked = runner.run(USER, ARGS);

        assertThat(blocked.succeeded()).isFalse();
        assertThat(blocked.errorCode()).isEqualTo("act_blocked");
        assertThat(blocked.message()).contains("비밀 칸", "직접 해 주세요").doesNotContain("달라져");

        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(PageActResult.blocked(null, PageActBlock.PROTECTED_FORM));
        assertThat(runner.run(USER, ARGS).message()).contains("결제나 구매로 이어지는").doesNotContain("비밀 칸");

        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(PageActResult.blocked(null, PageActBlock.PAGE_ADDRESS));
        assertThat(runner.run(USER, ARGS).message()).contains("주소를 읽지 못해").doesNotContain("비밀 칸", "결제");

        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(PageActResult.blocked(null, PageActBlock.CHECKOUT_UNCHECKED));
        ControlPlaneActionOutcome unchecked = runner.run(USER, ARGS);
        assertThat(unchecked.errorCode()).as("잠시 뒤 풀릴 수 있다").isEqualTo("unavailable");
        assertThat(unchecked.message()).contains("잠시 뒤 다시").doesNotContain("이어지는 화면", "직접 해 주세요");
    }


    @Test
    @DisplayName("승인한 조작에서 사이트가 띄운 창의 글은 결과 글에 넣지 않는다. 알림창은 닫았다고만 적고, 아무것도 하기 전에 확인 창이 떠 있었으면 답한 뒤 다시 부탁하라고 알린다")
    void reportsDialogs() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenReturn(new PageActResult(PageActStatus.DONE, 2).with(new PageDialogs(null, List.of(new PageDialog("alert", "신청되었습니다")))))
            .thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 2).with(new PageDialogs(null, List.of(new PageDialog("alert", "가격이 바뀌었습니다")))))
            .thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0).with(CONFIRM))
            .thenReturn(new PageActResult(PageActStatus.PAGE_WAITING, 0).with(CONFIRM));

        ControlPlaneActionOutcome done = runner.run(USER, ARGS);
        assertThat(done.succeeded()).isTrue();
        assertThat(done.message()).contains("2개를 했어요", "알림창은 닫았어요").doesNotContain("신청되었습니다");

        assertThat(runner.run(USER, ARGS).message()).as("마지막 단추를 넘길 때도 닫았다고 알린다")
            .contains("마지막 단추는 직접", "알림창은 닫았어요").doesNotContain("가격이 바뀌었습니다");

        for (int i = 0; i < 2; i++) {
            ControlPlaneActionOutcome stopped = runner.run(USER, ARGS);
            assertThat(stopped.succeeded()).isFalse();
            assertThat(stopped.errorCode()).isEqualTo("dialog_open");
            assertThat(stopped.message()).contains("하지 않았어요", "직접 답한 뒤 다시 부탁해").doesNotContain("신청할까요");
        }
    }


    @Test
    @DisplayName("승인한 조작을 시작한 뒤 확인 창이 뜨면 한 단계 수와 마지막 누르기가 됐을 수 있다는 것을 적고, 다시 부탁하라는 말 대신 창에 답하고 화면에서 결과를 확인하라고 한다")
    void startedActUnderDialogAsksToCheckResult() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenReturn(new PageActResult(PageActStatus.STOPPED, 1).with(CONFIRM))
            .thenReturn(new PageActResult(PageActStatus.STOPPED, 0).with(CONFIRM))
            .thenReturn(new PageActResult(PageActStatus.DONE, 2).with(CONFIRM));

        for (String count : List.of("조작 2개 가운데 1개", "조작 2개 가운데 0개", "조작 2개를 했")) {
            ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

            assertThat(outcome.succeeded()).as("시작한 조작은 하지 않은 실패로 적지 않는다").isTrue();
            assertThat(outcome.message()).contains(count, "됐을 수 있", "직접 답한 뒤 화면에서 결과를")
                .doesNotContain("다시 부탁해 주세요", "신청할까요");
        }
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 가져간 조작은 확인 창이 떠 있어도 taken_over 로 끝나 비서가 이어 가지 않는다")
    void takenOverWinsOverDialog() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
            .thenReturn(new PageActResult(PageActStatus.TAKEN_OVER, 1).with(CONFIRM));

        ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

        assertThat(outcome.succeeded()).isFalse();
        assertThat(outcome.errorCode()).isEqualTo("taken_over");
        assertThat(outcome.message()).contains("1개까지");
    }


    @Test
    @DisplayName("화면이 바뀌었으면 실패로 끝내고 넘기지 않는다. 앞 요청이 응답을 기다리면 화면이 달라졌다고 하지 않는다. 스위치가 꺼졌으면 브라우저를 부르지 않는다")
    void failsOnChangedScreenAndSwitchOff() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));

        ControlPlaneActionOutcome changed = runner.run(USER, ARGS);

        assertThat(changed.succeeded()).isFalse();
        assertThat(changed.handoffTab()).isNull();
        assertThat(changed.message()).contains("화면이");
        assertThat(changed.errorCode()).isEqualTo("screen_changed");

        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.PAGE_WAITING, 0));
        ControlPlaneActionOutcome waiting = runner.run(USER, ARGS);
        assertThat(waiting.succeeded()).isFalse();
        assertThat(waiting.errorCode()).isEqualTo("page_waiting");
        assertThat(waiting.message()).contains("아직 답하지 않아", "하지 않았어요", "됐는지 화면에서 확인한 뒤").doesNotContain("달라져");

        when(control.status(USER)).thenReturn(AgentControlStatus.USER_OFF);
        BrowserPageActs untouched = mock(BrowserPageActs.class);
        assertThat(new BrowserPageActRunner(control, untouched, owners, mock(AgentExecutionRepository.class), mock(RunWorkLogs.class), cardKeys()).run(USER, ARGS).succeeded()).isFalse();
        verify(untouched, never()).actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 쥐고 있으면 human_held, 스위치가 꺼졌으면 switched_off 오류 코드와 그 글로 끝낸다")
    void failsWhileHumanHolds() {
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any()))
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
        when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.EDITOR_CLEARED, 0));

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
            when(acts.actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any())).thenReturn(new PageActResult((PageActStatus)pair.get(0), 0));

            ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

            assertThat(outcome.succeeded()).isFalse();
            assertThat(outcome.errorCode()).isEqualTo(pair.get(1));
        }
    }


    @Test
    @DisplayName("단계 목록을 읽지 못하면 실행하지 않는다")
    void refusesBrokenPlan() {
        assertThat(runner.run(USER, Map.of("screen", "S1", "plan", "{broken")).succeeded()).isFalse();
        verify(acts, never()).actApproved(any(), any(PageActScreen.class), anyString(), any(), anyBoolean(), any());
    }
}
