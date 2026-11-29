package com.bifos.assistant.browser.application;

import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.GroupSettingStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 승인한 화면 묶음 조작이 승인 때 화면에서만, 그 순서대로만 돌고 사람 몫 앞에서 멈추는지 본다(design 의 「PR3 화면 묶음 조작」). */
class BrowserPageActsTest {

    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");
    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9222");
    private static final String URL = "https://booking.example.com/apply";
    private static final String ELEMENTS = """
        [{"ref":"e1","kind":"input","label":"이름","input_type":"text"},
        {"ref":"e2","kind":"button","label":"다음"},
        {"ref":"e3","kind":"button","label":"신청하기","human_only":true,"reason":"publish"}]""";
    private static final String OK = "{\"result\":{\"value\":{\"ok\":true,\"url\":\"" + URL + "\"}}}";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();
    private final UserBrowserRepository repository = mock(UserBrowserRepository.class);
    private final BrowserRuntime runtime = mock(BrowserRuntime.class);
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private final AtomicReference<Runnable> kick = new AtomicReference<>();
    private final AtomicBoolean heldDuring = new AtomicBoolean();
    private volatile String readValue;
    private BrowserAgentTabs agentTabs;
    private BrowserPageActs acts;

    private final GroupSettingStore groupSettings = mock(GroupSettingStore.class);
    private final AppUserRepository users = mock(AppUserRepository.class);


    @BeforeEach
    void setUp() {
        AppUser owner = mock(AppUser.class);
        when(owner.groupId()).thenReturn(1L);
        when(users.findById(OWNER)).thenReturn(Optional.of(owner));
        UserBrowser browser = UserBrowser.create(OWNER, "p7", NOW);
        browser.beginStart(NOW);
        browser.markRunning("c-owner", NOW);
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(repository.findByUserId(OWNER)).thenReturn(Optional.of(browser));
        when(runtime.cdpAddress("c-owner")).thenReturn(Optional.of(CDP));
        when(holds.watch(anyLong(), any())).thenAnswer(call -> {
            kick.set(call.getArgument(1));
            return (BrowserUsageHandle)() -> {
            };
        });
        cdp.pages.add(new CdpTarget("T1", "신청서", URL));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        readValue = read(ELEMENTS);
        // 읽기 식이면 지금 화면을, 요소 하나를 다루는 식이면 했다는 답을 돌려준다
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            heldDuring.set(heldDuring.get() || agentTabs.held(11L, "T1"));
            if ("Runtime.evaluate".equals(last.method())) {
                cdp.responses.put("Runtime.evaluate", String.valueOf(last.params().get("expression")).contains("\"op\":") ? OK : readValue);
            }
        };
        agentTabs = new BrowserAgentTabs(cdp, Clock.systemUTC());
        BrowserTabControl tabs = new BrowserTabControl(repository, mock(UserBrowserService.class), runtime, cdp, cdp, agentTabs,
            (userId, tab, since) -> false, holds, new BrowserUsage(), new BrowserSiteBlocks(groupSettings, users));
        acts = new BrowserPageActs(tabs, cdp, cdp, agentTabs, holds, new BrowserUsage(), mock(UserBrowserService.class));
    }


    @Test
    @DisplayName("승인 때 화면이면 그 순서대로 글자를 넣고 누르며, 하는 동안 탭을 쥐고 끝나면 놓는다")
    void runsStepsInOrderWhileHolding() {
        PageActResult result = acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(cdp.sent("Input.insertText")).singleElement().extracting(sent -> sent.params().get("text")).isEqualTo("홍길동");
        List<String> commands = cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression")))
            .filter(expression -> expression.contains("\"op\":")).toList();
        assertThat(commands).hasSize(2);
        assertThat(commands.get(0)).contains("\"ref\":\"e1\"", "\"op\":\"focus\"");
        assertThat(commands.get(1)).contains("\"ref\":\"e2\"", "\"op\":\"click\"");
        assertThat(heldDuring).isTrue();
        assertThat(agentTabs.held(11L, "T1")).isFalse();
        assertThat(cdp.closedByUs("T1")).isTrue();
    }


    @Test
    @DisplayName("관리자가 더한 사이트면 실행 전에 막고, 단계 사이에 그 사이트로 가면 남은 단계를 멈춘다")
    void refusesGroupBlockedSiteBeforeAndBetweenSteps() {
        when(groupSettings.read(1L, GroupSetting.BROWSER_BLOCKED_SITES)).thenReturn(Optional.of("{\"version\":1,\"sites\":[\"booking.example.com\"]}"));
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.type("e1", "홍길동")), false).status())
            .isEqualTo(PageActStatus.BLOCKED_SITE);
        assertThat(cdp.attached).isEmpty();

        when(groupSettings.read(1L, GroupSetting.BROWSER_BLOCKED_SITES)).thenReturn(Optional.of("{\"version\":1,\"sites\":[\"pay.example\"]}"));
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                boolean command = String.valueOf(last.params().get("expression")).contains("\"op\":");
                // 첫 단계를 한 뒤 페이지가 관리자가 막은 사이트로 간다
                cdp.responses.put("Runtime.evaluate", command ? OK
                    : cdp.sent("Runtime.evaluate").size() > 1 ? read(ELEMENTS).replace(URL, "https://www.pay.example/") : readValue);
            }
        };
        PageActResult result = acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);
        assertThat(result.status()).isEqualTo(PageActStatus.STOPPED);
        assertThat(result.done()).isEqualTo(1);
    }


    @Test
    @DisplayName("실행 직전 화면 지문이 승인 때와 다르면 아무것도 하지 않는다")
    void refusesChangedScreen() {
        PageActResult result = acts.act(OWNER, "T1", screen(ELEMENTS.replace("다음", "다음 단계")), List.of(PageStep.type("e1", "홍길동")),
            false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        assertThat(cdp.sent("Input.insertText")).isEmpty();
    }


    @Test
    @DisplayName("한 단계 뒤 화면이 바뀌면 남은 단계를 멈춘다")
    void stopsWhenScreenChangesMidway() {
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                boolean command = String.valueOf(last.params().get("expression")).contains("\"op\":");
                cdp.responses.put("Runtime.evaluate", command ? OK : readValue);
                if (command) {
                    readValue = read(ELEMENTS.replace("다음", "확인"));
                }
            }
        };

        PageActResult result = acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.click("e2"), PageStep.type("e1", "홍길동")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1));
        assertThat(cdp.sent("Input.insertText")).isEmpty();
    }


    @Test
    @DisplayName("사람만 할 요소는 누르지도 채우지도 않고, 멈출 곳이 있으면 모든 단계 뒤에 넘긴다")
    void neverTouchesHumanOnlyAndHandsOff() {
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.click("e3")), false).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);

        PageActResult handed = acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.type("e1", "홍길동")), true);

        assertThat(handed).isEqualTo(new PageActResult(PageActStatus.HANDED_OFF, 1));
        assertThat(cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression"))))
            .noneMatch(expression -> expression.contains("\"ref\":\"e3\""));
    }


    @Test
    @DisplayName("사람이 하는 도중 「직접 할게요」 로 넘겨받으면 연결을 닫고 남은 단계를 멈춘다")
    void stopsWhenHumanTakesOver() {
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Input.insertText".equals(last.method())) {
                kick.get().run();
            }
            if ("Runtime.evaluate".equals(last.method())) {
                cdp.responses.put("Runtime.evaluate", String.valueOf(last.params().get("expression")).contains("\"op\":") ? OK : readValue);
            }
        };

        PageActResult result = acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result.status()).isEqualTo(PageActStatus.TAKEN_OVER);
        assertThat(cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression"))))
            .noneMatch(expression -> expression.contains("\"op\":\"click\""));
    }


    @Test
    @DisplayName("앞 단계가 페이지를 옮겨 다음 화면을 읽지 못하면 한 것까지 알리고 멈춘다. 넘기기만 하는 카드도 화면이 다르면 넘기지 않는다")
    void stopsAfterNavigationAndChecksStopOnlyCard() {
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                boolean command = String.valueOf(last.params().get("expression")).contains("\"op\":");
                cdp.responses.put("Runtime.evaluate", command ? OK : readValue);
                if (command) {
                    cdp.failMethod = "Page.getFrameTree";
                }
            }
        };

        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS), List.of(PageStep.click("e2"), PageStep.type("e1", "홍길동")), false))
            .isEqualTo(new PageActResult(PageActStatus.STOPPED, 1));

        cdp.failMethod = null;
        cdp.onSend = () -> {
        };
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS.replace("신청하기", "확인")));
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS), List.of(), true).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS));
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS), List.of(), true).status()).isEqualTo(PageActStatus.HANDED_OFF);
    }


    @Test
    @DisplayName("꺼짐과 입력 종류가 바뀌는 것만으로는 화면 지문이 바뀌지 않는다")
    void screenIgnoresDisabledAndInputType() {
        assertThat(screen(ELEMENTS.replace("{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"다음\"}",
            "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"다음\",\"disabled\":true}"))).isEqualTo(screen(ELEMENTS));
    }


    @Test
    @DisplayName("사람이 쥐고 있으면 붙지 않고, 목록에 없는 탭과 막는 사이트에는 붙지 않는다")
    void refusesHeldUnknownAndBlocked() {
        when(holds.held(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> acts.act(OWNER, "T1", "s", List.of(PageStep.click("e2")), false))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        when(holds.held(OWNER)).thenReturn(false);

        assertThat(acts.act(OWNER, "NOPE", "s", List.of(PageStep.click("e2")), false).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);
        cdp.pages.add(new CdpTarget("BANK", "은행", "https://obank.kbstar.com/"));
        assertThat(acts.act(OWNER, "BANK", "s", List.of(PageStep.click("e2")), false).status()).isEqualTo(PageActStatus.BLOCKED_SITE);
        assertThat(cdp.attached).isEmpty();
    }


    private static String read(String elements) {
        return "{\"result\":{\"value\":{\"url\":\"" + URL + "\",\"title\":\"신청서\",\"text\":\"본문\",\"elements\":" + elements + "}}}";
    }


    /** 그 요소 목록을 읽은 화면의 지문이다. 운영 코드와 같은 해석을 거친다. */
    private static String screen(String elements) {
        return PageReadScript.parse(JSON.readTree(read(elements)), "booking.example.com").screen();
    }
}
