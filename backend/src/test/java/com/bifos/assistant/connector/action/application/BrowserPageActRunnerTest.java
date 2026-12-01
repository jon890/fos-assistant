package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 승인한 화면 조작이 실행 칸을 그대로 넘기고, 결과 글에 넣은 글을 담지 않으며, 멈추면 넘길 탭을 알리는지 본다. */
class BrowserPageActRunnerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Map<String, String> ARGS = Map.of("tab_id", "T1", "screen", "S1", "stop_at", "true",
        "plan", "[{\"ref\":\"e1\",\"type\":true,\"text\":\"홍길동\"},{\"ref\":\"e2\",\"type\":false,\"text\":\"\"}]",
        "steps", "1. 「이름」 에 「홍길동」 넣기");

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final BrowserPageActRunner runner = new BrowserPageActRunner(control, acts);


    @BeforeEach
    void setUp() {
        when(control.status(USER)).thenReturn(AgentControlStatus.ALLOWED);
    }


    @Test
    @DisplayName("실행 칸의 탭, 화면 지문, 단계를 그대로 넘기고 멈췄으면 그 탭을 넘길 탭으로 알린다. 결과 글에 넣은 글이 없다")
    void passesPlanAndHandsOff() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        when(acts.act(7L, "T1", "S1", steps, true)).thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 2));

        ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.handoffTab()).isEqualTo("T1");
        assertThat(outcome.message()).contains("2개").doesNotContain("홍길동", "이름");
    }


    @Test
    @DisplayName("화면이 바뀌었으면 실패로 끝내고 넘기지 않는다. 스위치가 꺼졌으면 브라우저를 부르지 않는다")
    void failsOnChangedScreenAndSwitchOff() {
        when(acts.act(anyLong(), anyString(), anyString(), any(), anyBoolean())).thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));

        ControlPlaneActionOutcome changed = runner.run(USER, ARGS);

        assertThat(changed.succeeded()).isFalse();
        assertThat(changed.handoffTab()).isNull();
        assertThat(changed.message()).contains("화면이");
        assertThat(changed.errorCode()).isEqualTo("screen_changed");

        when(control.status(USER)).thenReturn(AgentControlStatus.USER_OFF);
        BrowserPageActs untouched = mock(BrowserPageActs.class);
        assertThat(new BrowserPageActRunner(control, untouched).run(USER, ARGS).succeeded()).isFalse();
        verify(untouched, never()).act(anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("단계 목록은 동작 종류로 읽고, 배포 전에 뜬 카드의 옛 모양도 읽으며, 모르는 동작이 있으면 읽지 않는다")
    void readsNewAndOldPlanShapes() {
        assertThat(BrowserPageActRunner.steps("[{\"ref\":\"e1\",\"action\":\"type\",\"text\":\"홍길동\"},"
            + "{\"ref\":\"e2\",\"action\":\"select\",\"option\":\"2026\"},{\"ref\":\"e3\",\"action\":\"click\"}]"))
                .contains(List.of(PageStep.type("e1", "홍길동"), PageStep.select("e2", "2026"), PageStep.click("e3")));
        assertThat(BrowserPageActRunner.steps(ARGS.get("plan"))).contains(List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")));
        assertThat(BrowserPageActRunner.steps("[{\"ref\":\"e1\",\"action\":\"drag\"}]")).isEmpty();
    }


    @Test
    @DisplayName("실패는 까닭마다 오류 코드를 적고, 문단을 나누는 사이 글이 빈 결과는 editor_cleared 다")
    void failuresCarryErrorCodes() {
        for (var pair : List.of(List.of(PageActStatus.BROWSER_STOPPED, "browser_stopped"), List.of(PageActStatus.UNKNOWN_TAB, "unknown_tab"),
            List.of(PageActStatus.BLOCKED_SITE, "blocked_site"), List.of(PageActStatus.TAKEN_OVER, "taken_over"),
            List.of(PageActStatus.EDITOR_CLEARED, "editor_cleared"))) {
            when(acts.act(anyLong(), anyString(), anyString(), any(), anyBoolean())).thenReturn(new PageActResult((PageActStatus)pair.get(0), 0));

            ControlPlaneActionOutcome outcome = runner.run(USER, ARGS);

            assertThat(outcome.succeeded()).isFalse();
            assertThat(outcome.errorCode()).isEqualTo(pair.get(1));
        }
    }


    @Test
    @DisplayName("단계 목록을 읽지 못하면 실행하지 않는다")
    void refusesBrokenPlan() {
        assertThat(runner.run(USER, Map.of("tab_id", "T1", "screen", "S1", "plan", "{broken")).succeeded()).isFalse();
        verify(acts, never()).act(anyLong(), anyString(), anyString(), any(), anyBoolean());
    }
}
