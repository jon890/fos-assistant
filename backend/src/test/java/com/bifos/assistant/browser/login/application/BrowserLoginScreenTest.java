package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 승인 카드의 단추를 서버가 누르기 직전에 같은 문서의 승인 화면이고 같은 패널 단추이며 맨 위 요소인지, 로그인 잠금이 지키는 탭인지 다시 보고 그때만 누르는지
 * 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의 「PR6 카드 단추와 누르기」, 설계 DECISION24, 스펙 DECISION62).
 */
@DisplayName("승인 카드 단추 누르기")
class BrowserLoginScreenTest {

    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final ApprovalScreen.Button OTHER = new ApprovalScreen.Button(2, "다른 방법으로 인증", false);

    private final FakeCdp cdp = new FakeCdp();
    private final BrowserLoginHold loginHold = new BrowserLoginHold();
    private final BrowserHumanHold humans = mock(BrowserHumanHold.class);
    private final List<Boolean> heldWhilePressing = new ArrayList<>();
    private BrowserLoginScreen screen;
    private BrowserAgentTabs agentTabs;
    private LoginTab tab;
    private BrowserUsageHandle guard;


    /** 누르기 식의 답이다. */
    private static String pressed(double origin, int clickables, boolean writing, String label, boolean ok) {
        return """
            {"result":{"type":"object","value":{"top":true,"timeOrigin":%s,"guide":["카카오톡 메시지를 확인해 주세요"],"remaining":299,
             "expired":false,"buttons":[{"n":2,"label":"%s","resend":false}],"clickables":%d,"writing":%s,"textInput":false,
             "ok":%s,"x":120.5,"y":300}}}""".formatted(origin, label, clickables, writing, ok);
    }


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-03T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        agentTabs = new BrowserAgentTabs(cdp, Clock.systemUTC());
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, cdp, cdp, humans, loginHold, mock(BrowserSiteBlocks.class), new BrowserUsage(),
            agentTabs);
        screen = new BrowserLoginScreen(driver, humans, loginHold);
        cdp.pages.add(new CdpTarget("LOGIN1", "", "https://accounts.example.com/approve"));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.responses.put("Runtime.evaluate", pressed(5, 3, false, OTHER.label(), true));
        cdp.onSend = () -> {
            if ("Input.dispatchMouseEvent".equals(cdp.sent.getLast().method())) {
                heldWhilePressing.add(agentTabs.held(11L, "LOGIN1"));
            }
        };
        tab = new LoginTab("LOGIN1", "accounts.example.com", () -> {
        });
        loginHold.hold(OWNER, 11L);
        guard = loginHold.guard(OWNER, "LOGIN1");
    }


    @Test
    @DisplayName("같은 문서의 승인 화면에 같은 번호와 글의 패널 단추가 맨 위에 있으면 그 좌표를 누르고, 누르는 동안 로그인 탭을 에이전트가 쥔다")
    void pressesSameButton() {
        assertThat(screen.press(OWNER, tab, 5, OTHER, true)).isTrue();

        assertThat(cdp.sent("Input.dispatchMouseEvent")).extracting(sent -> sent.params().get("type")).containsExactly("mousePressed", "mouseReleased");
        assertThat(cdp.sent("Input.dispatchMouseEvent").getFirst().params()).containsEntry("x", 120.5).containsEntry("y", 300.0);
        assertThat(heldWhilePressing).containsOnly(true);
        assertThat(agentTabs.held(11L, "LOGIN1")).isFalse();
    }


    @Test
    @DisplayName("문서가 바뀌었거나, 글이 다르거나, 승인 화면이 아니거나, 덮인 단추면 누르지 않는다")
    void refusesChangedScreens() {
        List<String> answers = List.of(
            pressed(6, 3, false, OTHER.label(), true),
            pressed(5, 3, false, "게시", true),
            pressed(5, 41, false, OTHER.label(), true),
            pressed(5, 3, true, OTHER.label(), true),
            pressed(5, 3, false, OTHER.label(), false));
        for (String answer : answers) {
            cdp.responses.put("Runtime.evaluate", answer);
            assertThat(screen.press(OWNER, tab, 5, OTHER, true)).as(answer).isFalse();
        }

        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
    }


    @Test
    @DisplayName("로그인 잠금이 지키지 않는 탭은 누르지 않고, 사람이 브라우저를 쥐고 있으면 BROWSER_HUMAN_HELD 다")
    void refusesUnguardedTabAndHumanHold() {
        guard.close();
        assertThat(screen.press(OWNER, tab, 5, OTHER, true)).isFalse();

        when(humans.held(anyLong())).thenReturn(true);
        assertThatThrownBy(() -> screen.press(OWNER, tab, 5, OTHER, true))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
    }
}
