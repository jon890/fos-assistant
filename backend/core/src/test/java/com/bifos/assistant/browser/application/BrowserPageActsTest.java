package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.GroupSettingStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.Predicate;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
    private static final String DOCUMENT = "1764374400000.5";
    /** 승인 뒤 일정 간격으로 글이 바뀌는 소식 링크가 붙은 화면이다. 대상 요소는 그대로다. */
    private static final String MOVING = ELEMENTS.replace("]", ",\n{\"ref\":\"e4\",\"kind\":\"link\",\"label\":\"%s\"}]");
    private static final String OK = "{\"result\":{\"value\":{\"ok\":true,\"url\":\"" + URL + "\"}}}";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final PageActLog LOG = new PageActLog(new WorkLogContext(OWNER, null, null, null, null), "browser-card:test");
    private static final BrowserTabScope PURCHASE_SCOPE = new BrowserTabScope(30L, null);

    private final FakeCdp cdp = new FakeCdp();
    private final UserBrowserRepository repository = mock(UserBrowserRepository.class);
    private final BrowserRuntime runtime = mock(BrowserRuntime.class);
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final BrowserKeptTabs keptTabs = mock(BrowserKeptTabs.class, CALLS_REAL_METHODS);
    private final WorkLogWriter workLogs = mock(WorkLogWriter.class);
    private final WorkLogResults workLogResults = mock(WorkLogResults.class);
    private final List<WorkLogEntry> logged = new ArrayList<>();
    private final List<Integer> sentBeforeLog = new ArrayList<>();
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
            keptTabs, owners, new BrowserUsage(), new BrowserLoginHold(),
            mock(BrowserStartupCookies.class), FakeBrowserScreens.relayOnly(cdp, cdp), mock(UserBrowserRevival.class), FakeBrowserScreens.over(cdp));
        acts = new BrowserPageActs(tabs, cdp, cdp, agentTabs, holds, owners, new BrowserUsage(), mock(UserBrowserService.class), workLogs, workLogResults);
        when(workLogs.record(any())).thenAnswer(call -> {
            logged.add(call.getArgument(0));
            sentBeforeLog.add(commands().size());
            WorkLog row = mock(WorkLog.class);
            when(row.id()).thenReturn(100L + logged.size());
            return row;
        });
    }


    @Test
    @DisplayName("단계마다 그 단계의 명령을 보내기 전에 작업 기록을 남기고 끝나면 결과를 채운다. 요약에는 넣은 글이 없고 원문에만 있다")
    void logsEachStepBeforeSending() {
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(sentBeforeLog).as("기록할 때마다 앞 단계의 명령만 나가 있다").containsExactly(0, 1);
        assertThat(logged).extracting(WorkLogEntry::sourceKey).containsExactly("browser-card:test:0", "browser-card:test:1");
        assertThat(logged).extracting(WorkLogEntry::kind).containsOnly(WorkLogKind.BROWSER);
        assertThat(logged.getFirst().summary()).isEqualTo("booking.example.com 에서 글자를 넣었다").doesNotContain("홍길동");
        assertThat(logged.getFirst().raw()).contains("홍길동");
        assertThat(logged.get(1).summary()).isEqualTo("booking.example.com 에서 누르기를 했다");
        verify(workLogResults).settle(101L, WorkLogResult.DONE);
        verify(workLogResults).settle(102L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 그 단계부터 하지 않는다")
    void stopsWhenLogFails() {
        when(workLogs.record(any())).thenThrow(new IllegalStateException("work log"));

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.NOT_LOGGED, 0));
        assertThat(commands()).isEmpty();
        assertThat(cdp.sent("Input.insertText")).isEmpty();
    }


    @Test
    @DisplayName("승인 때 화면이면 그 순서대로 글자를 넣고 누르며, 하는 동안 탭을 쥐고 끝나면 놓는다")
    void runsStepsInOrderWhileHolding() {
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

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
    @DisplayName("단계 사이에 내부 주소로 이동하면 남은 단계를 멈춘다")
    void stopsWhenPageMovesToInternalAddressBetweenSteps() {

        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                boolean command = String.valueOf(last.params().get("expression")).contains("\"op\":");
                // 첫 단계가 끝난 뒤 내부 주소로 이동한다
                cdp.responses.put("Runtime.evaluate", command ? OK
                    : cdp.sent("Runtime.evaluate").size() > 1 ? read(ELEMENTS).replace(URL, "https://office.internal/") : readValue);
            }
        };
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);
        assertThat(result.status()).isEqualTo(PageActStatus.STOPPED);
        assertThat(result.done()).isEqualTo(1);
    }


    @Test
    @DisplayName("실행 직전 대상 요소의 이름이 승인 때와 다르면 아무것도 하지 않는다")
    void refusesChangedTarget() {
        PageActResult result = act(ELEMENTS.replace("이름", "성명"), List.of(PageStep.type("e1", "홍길동")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        assertThat(cdp.sent("Input.insertText")).isEmpty();
    }


    @Test
    @DisplayName("광고·소식처럼 대상이 아닌 영역의 글이 승인 뒤와 단계 사이에 바뀌어도 같은 문서면 글자를 넣고 누른다")
    void ignoresMovingAreaOnSameDocument() {
        readValue = read(MOVING.formatted("소식 2"));
        changeAfterFirstCommand(read(MOVING.formatted("소식 3")));

        PageActResult result = act(MOVING.formatted("소식 1"), List.of(PageStep.type("e1", "가습기"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(cdp.sent("Input.insertText")).singleElement().extracting(sent -> sent.params().get("text")).isEqualTo("가습기");
    }


    @Test
    @DisplayName("이름이 같은 요소가 여럿인 대상은 앞에 요소가 끼어 이웃 요소가 그 번호로 밀려 오거나 다른 영역이 바뀌면 아무것도 하지 않는다")
    void refusesShiftedTwinTarget() {
        String twins = """
            [{"ref":"e1","kind":"link","label":"소식 1"},
            {"ref":"e2","kind":"button","label":"담기"},
            {"ref":"e3","kind":"button","label":"담기"}]""";
        List<PageStep> steps = List.of(PageStep.click("e3"));
        String approved = screen(twins, steps);

        // 앞에 「담기」 가 하나 끼어 승인한 두 번째 「담기」 자리(e3)에 다른 「담기」 가 왔다
        readValue = read("""
            [{"ref":"e1","kind":"link","label":"소식 1"},
            {"ref":"e2","kind":"button","label":"담기"},
            {"ref":"e3","kind":"button","label":"담기"},
            {"ref":"e4","kind":"button","label":"담기"}]""");
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        // 이름이 같은 요소가 여럿이면 다른 영역의 글이 바뀌어도 그 번호의 요소를 믿지 않는다
        readValue = read(twins.replace("소식 1", "소식 2"));
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        readValue = read(twins);
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.DONE, 1));
    }


    @Test
    @DisplayName("승인 때 이름이 하나뿐이던 대상과 같은 이름의 요소가 실행 때 생기면 아무것도 하지 않는다")
    void refusesWhenTargetGetsTwin() {
        List<PageStep> steps = List.of(PageStep.click("e2"));
        String approved = screen(ELEMENTS, steps);
        readValue = read(ELEMENTS.replace("]", ",\n{\"ref\":\"e4\",\"kind\":\"button\",\"label\":\"다음\"}]"));

        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
    }


    @Test
    @DisplayName("붙은 뒤 화면을 읽기 전에 사람이 넘겨받았으면 읽지도 다루지도 않고 넘겨받음으로 끝낸다")
    void stopsBeforeReadWhenTakenOver() {
        when(owners.human(OWNER)).thenReturn(false, true);

        assertThat(act(ELEMENTS, List.of(PageStep.type("e1", "홍길동")), false)).isEqualTo(new PageActResult(PageActStatus.TAKEN_OVER, 0));
        assertThat(cdp.sent("Runtime.evaluate")).isEmpty();
    }


    @Test
    @DisplayName("요소가 같아도 다른 페이지로 갔거나 새로 고친 문서면 아무것도 하지 않는다")
    void refusesOtherDocument() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"));
        String approved = screen(ELEMENTS, steps);

        readValue = read(ELEMENTS, URL + "?step=2", DOCUMENT);
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        readValue = read(ELEMENTS, URL, "1764374460000.25");
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        assertThat(cdp.sent("Input.insertText")).isEmpty();
    }


    @Test
    @DisplayName("한 단계 뒤 남은 단계의 대상 요소가 바뀌거나 문서가 바뀌면 남은 단계를 멈추고, 이미 다룬 요소가 바뀐 것은 보지 않는다")
    void stopsWhenTargetOrDocumentChangesMidway() {
        List<PageStep> steps = List.of(PageStep.click("e2"), PageStep.type("e1", "홍길동"));
        for (String after : List.of(read(ELEMENTS.replace("이름", "성명")), read(ELEMENTS, URL, "1764374460000.25"))) {
            readValue = read(ELEMENTS);
            changeAfterFirstCommand(after);
            assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1));
        }
        assertThat(cdp.sent("Input.insertText")).isEmpty();

        // 누른 「다음」 이 「확인」 으로 바뀌어도 남은 칸이 그대로면 이어서 넣는다
        readValue = read(ELEMENTS);
        changeAfterFirstCommand(read(ELEMENTS.replace("다음", "확인")));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
    }


    @Test
    @DisplayName("사람만 할 요소는 누르지도 채우지도 않고, 멈출 곳이 있으면 모든 단계 뒤에 넘긴다")
    void neverTouchesHumanOnlyAndHandsOff() {
        assertThat(act(ELEMENTS, List.of(PageStep.click("e3")), false).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);

        PageActResult handed = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동")), true);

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

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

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

        assertThat(act(ELEMENTS, List.of(PageStep.click("e2"), PageStep.type("e1", "홍길동")), false))
            .isEqualTo(new PageActResult(PageActStatus.STOPPED, 1));

        cdp.failMethod = null;
        cdp.onSend = () -> {
        };
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS, URL, "1764374460000.25"));
        assertThat(act(ELEMENTS, List.of(), true).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        // 멈출 단추는 누르지 않으므로 넘기기만 하는 카드는 같은 문서인지만 본다
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS.replace("신청하기", "확인")));
        assertThat(act(ELEMENTS, List.of(), true).status()).isEqualTo(PageActStatus.HANDED_OFF);
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS));
        assertThat(act(ELEMENTS, List.of(), true).status()).isEqualTo(PageActStatus.HANDED_OFF);
    }


    @Test
    @DisplayName("꺼짐과 입력 종류가 바뀌는 것만으로는 승인 지문이 바뀌지 않는다")
    void screenIgnoresDisabledAndInputType() {
        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(screen(ELEMENTS.replace("{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"다음\"}",
            "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"다음\",\"disabled\":true}"), steps)).isEqualTo(screen(ELEMENTS, steps));
    }


    @Test
    @DisplayName("사람이 쥐고 있으면 붙지 않고, 목록에 없는 탭과 내부 주소에는 붙지 않는다")
    void refusesHeldUnknownAndInternal() {
        when(owners.human(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> acts.act(OWNER, "T1", "s", List.of(PageStep.click("e2")), false, LOG))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        when(owners.human(OWNER)).thenReturn(false);

        assertThat(acts.act(OWNER, "NOPE", "s", List.of(PageStep.click("e2")), false, LOG).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);
        cdp.pages.add(new CdpTarget("INNER", "사내", "https://office.internal/"));
        assertThat(acts.act(OWNER, "INNER", "s", List.of(PageStep.click("e2")), false, LOG).status()).isEqualTo(PageActStatus.NON_PUBLIC_ADDRESS);
        assertThat(cdp.attached).isEmpty();
    }


    @Test
    @DisplayName("쓰기가 아닌 링크는 요소를 누르지 않고 그 주소로 탭만 옮기고, 펼치기 단추는 free_click 을 다시 보는 식으로 누른다")
    void clicksFreeLinkByNavigating() {
        readValue = read("""
            [{"ref":"e1","kind":"link","label":"다음 쪽","href":"https://booking.example.com/apply?page=2","free_click":true},
            {"ref":"e2","kind":"button","label":"더 보기","free_click":true}]""");

        assertThat(acts.click(OWNER, "T1", "e1")).isEqualTo(new PageClick(PageClick.Status.CLICKED, "booking.example.com"));
        assertThat(cdp.sent("Page.navigate")).singleElement()
            .satisfies(sent -> assertThat(sent.params()).containsEntry("url", "https://booking.example.com/apply?page=2"));
        assertThat(commands()).isEmpty();
        assertThat(heldDuring).isTrue();
        assertThat(agentTabs.held(11L, "T1")).isFalse();

        assertThat(acts.click(OWNER, "T1", "e2").status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(commands()).singleElement().asString().contains("\"ref\":\"e2\"", "\"op\":\"click\"", "\"free\":true");
    }


    @Test
    @DisplayName("플러그인이 맡는 탭이나 링크 목적지는 누르지도 옮기지도 않고 맡는 쪽 호스트를 돌려준다")
    void refusesPluginOwnedSites() {
        readValue = read("""
            [{"ref":"e1","kind":"link","label":"메일","href":"https://mail.example.org/inbox","free_click":true}]""");

        assertThat(acts.click(OWNER, "T1", "e1", url -> url.contains("mail.example.org")))
            .isEqualTo(new PageClick(PageClick.Status.OWNED_SITE, "mail.example.org"));
        assertThat(cdp.sent("Page.navigate")).isEmpty();

        assertThat(acts.click(OWNER, "T1", "e1", url -> url.contains("booking.example.com")))
            .isEqualTo(new PageClick(PageClick.Status.OWNED_SITE, "booking.example.com"));
        assertThat(cdp.sent("Page.navigate")).isEmpty();
    }


    @Test
    @DisplayName("탭 목록을 본 뒤 읽기 전에 문서가 플러그인이 맡는 사이트로 옮겨 갔으면 요소를 누르지 않는다")
    void refusesDocumentMovedToOwnedSite() {
        readValue = read("""
            [{"ref":"e2","kind":"button","label":"더 보기","free_click":true}]""").replace(URL, "https://mail.example.org/inbox");

        assertThat(acts.click(OWNER, "T1", "e2", url -> url.contains("mail.example.org")))
            .isEqualTo(new PageClick(PageClick.Status.OWNED_SITE, "mail.example.org"));
        assertThat(commands()).isEmpty();
    }


    @Test
    @DisplayName("접속하지 못한 주소의 Chrome 오류 화면이 뜬 탭은 요소를 누르지 않고 접속하지 못했다(page_unreachable)로 알린다")
    void refusesClickOnChromeErrorPage() {
        readValue = read("""
            [{"ref":"e2","kind":"button","label":"다시 시도","free_click":true}]""").replace(URL, "chrome-error://chromewebdata/");

        assertThat(acts.click(OWNER, "T1", "e2").status()).isEqualTo(PageClick.Status.PAGE_UNREACHABLE);
        assertThat(commands()).isEmpty();
        assertThat(heldDuring).isFalse();
    }


    @Test
    @DisplayName("넓힌 누르기는 탭 모양과 정할 수 없는 단추를 넓힌 표시와 함께 누르고, 쓰기 이름 단추와 종류가 없는 단추, 켜고 끄는 요소는 받지 않는다")
    void wideClickAcceptsTabLikeAndUndecidedButNotWrites() {
        readValue = read("""
            [{"ref":"e1","kind":"button","label":"다음 달","click_kind":"undecided"},
            {"ref":"e2","kind":"button","label":"주간","click_kind":"tab_like"},
            {"ref":"e3","kind":"button","label":"일정 삭제","click_kind":"undecided"},
            {"ref":"e4","kind":"button","label":"검색"},
            {"ref":"e5","kind":"input","label":"알림","toggle":true,"checked":false}]""");

        assertThat(acts.click(OWNER, "T1", "e1", url -> false, false).status()).as("범위 밖의 누르기는 지금 그대로다").isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(commands()).isEmpty();

        assertThat(acts.click(OWNER, "T1", "e1", url -> false, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(acts.click(OWNER, "T1", "e2", url -> false, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(acts.click(OWNER, "T1", "e3", url -> false, true).status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(OWNER, "T1", "e4", url -> false, true).status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(OWNER, "T1", "e5", url -> false, true).status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(commands()).hasSize(2).allSatisfy(command -> assertThat(String.valueOf(command)).contains("\"op\":\"click\"", "\"wide\":true"));
    }


    @Test
    @DisplayName("넓힌 누르기의 탭 모양 링크가 다른 문서로 가면 목적지가 맡는 사이트 판정을 지나야 누르고, 같은 문서 안의 자리 옮기기 링크는 그대로 누른다")
    void wideClickJudgesLinkDestination() {
        readValue = read("""
            [{"ref":"e1","kind":"link","label":"링크 메뉴","href":"https://other.example.org/menu","click_kind":"tab_like"},
            {"ref":"e2","kind":"link","label":"주간","href":"https://booking.example.com/week","click_kind":"tab_like"},
            {"ref":"e3","kind":"link","label":"위로","href":"https://booking.example.com/apply#top","click_kind":"undecided"}]""");
        List<String> judged = new ArrayList<>();
        Predicate<String> outside = url -> {
            judged.add(url);
            return url.contains("other.example.org");
        };

        assertThat(acts.click(OWNER, "T1", "e1", outside, true).status()).as("밖으로 가는 탭 모양 링크").isEqualTo(PageClick.Status.OWNED_SITE);
        assertThat(commands()).isEmpty();
        assertThat(judged).contains("https://other.example.org/menu");

        assertThat(acts.click(OWNER, "T1", "e2", outside, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(judged).contains("https://booking.example.com/week");
        assertThat(acts.click(OWNER, "T1", "e3", outside, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(judged).as("같은 문서의 조각 링크는 목적지 판정을 거치지 않는다").noneMatch(url -> url.contains("#top"));
        assertThat(commands()).hasSize(2);
        assertThat(cdp.sent("Page.navigate")).as("넓힌 누르기는 링크도 옮기지 않고 요소를 누른다").isEmpty();
    }


    @Test
    @DisplayName("이름이 상한에 닿아 잘렸을 수 있는 단추는 두 칸 글자가 섞여 있어도 넓힌 누르기로 받지 않는다")
    void wideClickRefusesClippedNames() {
        readValue = read("[{\"ref\":\"e1\",\"kind\":\"button\",\"label\":\"" + "다".repeat(78) + "😀" + "\",\"click_kind\":\"undecided\"},"
            + "{\"ref\":\"e2\",\"kind\":\"button\",\"label\":\"" + "다".repeat(79) + "\",\"click_kind\":\"undecided\"}]");

        assertThat(acts.click(OWNER, "T1", "e1", url -> false, true).status()).as("UTF-16 길이 80").isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(OWNER, "T1", "e2", url -> false, true).status()).as("길이 79").isEqualTo(PageClick.Status.CLICKED);
    }


    @Test
    @DisplayName("쓰기일 수 있는 요소, 사람 몫 요소, 내부 주소로 가는 링크는 누르지도 옮기지도 않고 탭도 쥐지 않는다")
    void refusesWriteClicks() {
        readValue = read("""
            [{"ref":"e1","kind":"button","label":"다음"},
            {"ref":"e2","kind":"button","label":"보내기","human_only":true,"reason":"publish","free_click":true},
            {"ref":"e3","kind":"link","label":"사내","href":"https://office.internal/","free_click":true},
            {"ref":"e4","kind":"input","label":"동의","toggle":true,"checked":false,"free_click":true}]""");

        assertThat(acts.click(OWNER, "T1", "e1").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(OWNER, "T1", "e2").status()).isEqualTo(PageClick.Status.HUMAN_ONLY);
        assertThat(acts.click(OWNER, "T1", "e3").status()).isEqualTo(PageClick.Status.HUMAN_ONLY);
        assertThat(acts.click(OWNER, "T1", "e4").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(OWNER, "T1", "e9").status()).isEqualTo(PageClick.Status.UNKNOWN_ELEMENT);
        assertThat(acts.click(OWNER, "NOPE", "e1").status()).isEqualTo(PageClick.Status.UNKNOWN_TAB);
        assertThat(cdp.sent("Page.navigate")).isEmpty();
        assertThat(commands()).isEmpty();
        assertThat(heldDuring).isFalse();

        when(owners.human(OWNER)).thenReturn(true);
        assertThatThrownBy(() -> acts.click(OWNER, "T1", "e1"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
    }


    @Test
    @DisplayName("승인한 뒤 사람이 스위치를 바꿨으면 그 누르기를 하지 않는다")
    void refusesChangedToggle() {
        String on = "[{\"ref\":\"e1\",\"kind\":\"button\",\"label\":\"인맥에게 알리기\",\"toggle\":true,\"checked\":true}]";
        List<PageStep> steps = List.of(PageStep.click("e1"));
        String approved = screen(on, steps);

        readValue = read(on.replace("true}", "false}"));
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        assertThat(commands()).isEmpty();
        readValue = read(on);
        assertThat(acts.act(OWNER, "T1", approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.DONE, 1));
    }


    @Test
    @DisplayName("체크 칸을 누르자 다른 칸이 사라져 번호가 밀려도 이름이 하나뿐인 뒤 단계는 하고, 이름이 같은 요소가 여럿인 뒤 단계는 멈춘다")
    void relocatesUniqueTargetsAfterLayoutChange() {
        String before = """
            [{"ref":"e1","kind":"input","label":"진행 중","toggle":true,"checked":false},
            {"ref":"e2","kind":"select","label":"종료 연도","options":["2025"]},
            {"ref":"e3","kind":"button","label":"담기"},
            {"ref":"e4","kind":"button","label":"담기"},
            {"ref":"e5","kind":"button","label":"저장"}]""";
        String after = """
            [{"ref":"e1","kind":"input","label":"진행 중","toggle":true,"checked":true},
            {"ref":"e2","kind":"button","label":"담기"},
            {"ref":"e3","kind":"button","label":"담기"},
            {"ref":"e4","kind":"button","label":"저장"}]""";
        readValue = read(before);
        changeAfterFirstCommand(read(after));

        assertThat(act(before, List.of(PageStep.click("e1"), PageStep.click("e5")), false)).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(commands().get(1)).contains("\"ref\":\"e4\"", "\"label\":\"저장\"");

        readValue = read(before);
        changeAfterFirstCommand(read(after));
        assertThat(act(before, List.of(PageStep.click("e1"), PageStep.click("e4")), false)).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1));
    }


    @Test
    @DisplayName("편집기의 줄바꿈은 조각 사이 문단 나눔으로 넣고 키 사건을 보내지 않으며, 고르기는 선택지 이름으로 고른다")
    void insertsParagraphsAndSelects() {
        String form = """
            [{"ref":"e1","kind":"editor","label":"소개"},
            {"ref":"e2","kind":"select","label":"시작 연도","options":["2024","2025"]}]""";
        readValue = read(form);

        PageActResult result = act(form, List.of(PageStep.type("e1", "첫 문단\n\n둘째 문단"), PageStep.select("e2", "2025")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(cdp.sent("Input.insertText")).extracting(sent -> sent.params().get("text")).containsExactly("첫 문단", "둘째 문단");
        assertThat(cdp.sent("Input.dispatchKeyEvent")).isEmpty();
        assertThat(commands()).hasSize(4);
        assertThat(commands().get(1)).contains("\"op\":\"paragraph\"", "\"after\":\"첫 문단\"");
        assertThat(commands().get(2)).contains("\"op\":\"paragraph\"");
        assertThat(commands().get(3)).contains("\"op\":\"select\"", "\"option\":\"2025\"");
    }


    @Test
    @DisplayName("문단을 나누기 전에 편집기 글이 비었으면 남은 조각을 넣지 않고 멈춘다")
    void stopsWhenEditorCleared() {
        String form = "[{\"ref\":\"e1\",\"kind\":\"editor\",\"label\":\"메시지\"}]";
        readValue = read(form);
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                String expression = String.valueOf(last.params().get("expression"));
                cdp.responses.put("Runtime.evaluate", expression.contains("\"op\":\"paragraph\"")
                    ? "{\"result\":{\"value\":{\"ok\":false,\"cleared\":true}}}" : expression.contains("\"op\":") ? OK : readValue);
            }
        };

        assertThat(act(form, List.of(PageStep.type("e1", "안녕\n다음 줄")), false)).isEqualTo(new PageActResult(PageActStatus.EDITOR_CLEARED, 0));
        assertThat(cdp.sent("Input.insertText")).extracting(sent -> sent.params().get("text")).containsExactly("안녕");
    }


    @Test
    @DisplayName("탭을 쥔 직후 사람이 「직접 할게요」 로 가져갔으면 옮기지도 누르지도 않는다")
    void clickStopsWhenTakenOverAfterHolding() {
        readValue = read("[{\"ref\":\"e1\",\"kind\":\"link\",\"label\":\"다음 쪽\",\"href\":\"https://booking.example.com/2\",\"free_click\":true}]");
        when(owners.human(OWNER)).thenReturn(false, true);

        assertThat(acts.click(OWNER, "T1", "e1").status()).isEqualTo(PageClick.Status.TAKEN_OVER);
        assertThat(cdp.sent("Page.navigate")).isEmpty();
        assertThat(commands()).isEmpty();
    }


    @Test
    @DisplayName("켜고 끄는 요소가 아닌 대상의 승인 값은 그 전과 같아 배포 때 떠 있던 카드도 같은 화면이면 실행된다")
    void identityOfPlainTargetIsUnchanged() {
        PageRead read = PageReadScript.parse(JSON.readTree(read(ELEMENTS)), "booking.example.com");

        assertThat(read.identity("e2")).isEqualTo(List.of("e2", "button", "다음", false));
    }


    private List<String> commands() {
        return cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression")))
            .filter(expression -> expression.contains("\"op\":")).toList();
    }


    /** 요소 하나를 다루는 첫 식 뒤부터 읽기 식이 {@code after} 를 돌려주게 한다. */
    private void changeAfterFirstCommand(String after) {
        cdp.onSend = () -> {
            FakeCdp.Sent last = cdp.sent.getLast();
            if ("Runtime.evaluate".equals(last.method())) {
                boolean command = String.valueOf(last.params().get("expression")).contains("\"op\":");
                cdp.responses.put("Runtime.evaluate", command ? OK : readValue);
                if (command) {
                    readValue = after;
                }
            }
        };
    }


    /** 그 요소 목록의 화면에서 승인한 단계를 지금 화면에서 한다. */
    @Test
    @DisplayName("허락한 마지막 사람 몫 단추만 allow_human 표시로 누르고, 마지막이 아니거나 허락이 없으면 누르지 않는다")
    void allowHumanClicksOnlyLastGrantedButton() {
        allowPurchaseTab();
        List<PageStep> buy = List.of(PageStep.type("e1", "1"), PageStep.click("e3"));
        PageActResult done = acts.act(OWNER, "T1", screen(ELEMENTS, buy), buy, false, true, URL, LOG, PURCHASE_SCOPE);

        assertThat(done).isEqualTo(new PageActResult(PageActStatus.DONE, 2));
        assertThat(sentBeforeLog).containsExactly(0, 1);
        assertThat(logged).extracting(WorkLogEntry::sourceKey).containsExactly("browser-card:test:0", "browser-card:test:1");
        assertThat(cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression"))))
            .anyMatch(expression -> expression.contains("\"ref\":\"e3\"") && expression.contains("\"allow_human\":true"));

        cdp.sent.clear();
        List<PageStep> early = List.of(PageStep.click("e3"), PageStep.click("e2"));
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS, early), early, false, true, URL, LOG, PURCHASE_SCOPE).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression"))))
            .noneMatch(expression -> expression.contains("\"allow_human\":true"));
    }


    @Test
    @DisplayName("구매 허락이 있어도 작업 기록을 남기지 못한 결제 단추는 누르지 않는다")
    void purchaseGrantStopsBeforeUnloggedStep() {
        allowPurchaseTab();
        List<PageStep> buy = List.of(PageStep.type("e1", "1"), PageStep.click("e3"));
        when(workLogs.record(any())).thenReturn(mock(WorkLog.class)).thenThrow(new IllegalStateException("work log"));

        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS, buy), buy, false, true, URL, LOG, PURCHASE_SCOPE))
            .isEqualTo(new PageActResult(PageActStatus.NOT_LOGGED, 1));
        assertThat(commands()).hasSize(1);
        assertThat(cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression"))))
            .noneMatch(expression -> expression.contains("\"allow_human\":true"));
    }


    @Test
    @DisplayName("허락한 단계는 그 탭의 주소가 판정 때와 다르면 아무것도 하지 않는다")
    void allowHumanRequiresSameUrl() {
        allowPurchaseTab();
        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(acts.act(OWNER, "T1", screen(ELEMENTS, steps), steps, false, false, URL + "?moved=1", LOG, PURCHASE_SCOPE))
            .isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0));
        assertThat(cdp.sent("Runtime.evaluate")).isEmpty();
    }


    @Test
    @DisplayName("실행 직전에 구매 탭 허락이 끝났거나 같은 주소의 다른 탭이면 누르지 않는다")
    void purchaseGrantRequiresLiveHandoffForThatTab() {
        cdp.pages.add(new CdpTarget("T2", "같은 주소", URL));
        allowPurchaseTab();
        List<PageStep> steps = List.of(PageStep.click("e2"));
        String screen = screen(ELEMENTS, steps);
        assertThat(acts.act(OWNER, "T2", screen, steps, false, false, URL, LOG, PURCHASE_SCOPE).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);

        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.FREE);
        assertThat(acts.act(OWNER, "T1", screen, steps, false, false, URL, LOG, PURCHASE_SCOPE).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);
        assertThat(commands()).isEmpty();
        assertThat(logged).isEmpty();
    }


    @Test
    @DisplayName("새 주문서 준비는 보호된 탭과 주소가 바뀐 탭을 건드리지 않고 주문서 링크로 직접 이동한다")
    void preparationNavigatesOnlyFromTheExpectedFreeTab() {
        String checkout = "https://checkout.example.com/";
        String elements = """
            [{"ref":"e1","kind":"link","label":"주문서 열기","href":"https://checkout.example.com/sheet","free_click":true}]""";
        readValue = read(elements);
        List<PageStep> steps = List.of(PageStep.click("e1"));
        String screen = screen(elements, steps);
        when(keptTabs.protection(OWNER, "T1", NOW, null)).thenReturn(BrowserTabProtection.KEPT);
        assertThat(acts.prepareCheckout(OWNER, "T1", screen, steps, false, URL, List.of(checkout), LOG).status())
            .isEqualTo(PageActStatus.UNKNOWN_TAB);

        when(keptTabs.protection(OWNER, "T1", NOW, null)).thenReturn(BrowserTabProtection.FREE);
        assertThat(acts.prepareCheckout(OWNER, "T1", screen, steps, false, URL + "?moved=1", List.of(checkout), LOG).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(cdp.sent("Page.navigate")).isEmpty();

        assertThat(acts.prepareCheckout(OWNER, "T1", screen, steps, false, URL, List.of(checkout), LOG))
            .isEqualTo(new PageActResult(PageActStatus.DONE, 1));
        assertThat(cdp.sent("Page.navigate")).singleElement()
            .satisfies(sent -> assertThat(sent.params()).containsEntry("url", checkout + "sheet"));
        assertThat(commands()).isEmpty();
    }


    private void allowPurchaseTab() {
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.PURCHASE);
    }


    private PageActResult act(String approvedElements, List<PageStep> steps, boolean stop) {
        return acts.act(OWNER, "T1", screen(approvedElements, steps), steps, stop, LOG);
    }


    private static String read(String elements) {
        return read(elements, URL, DOCUMENT);
    }


    private static String read(String elements, String url, String document) {
        return "{\"result\":{\"value\":{\"url\":\"" + url + "\",\"document\":\"" + document + "\",\"title\":\"신청서\",\"text\":\"본문\","
            + "\"elements\":" + elements + "}}}";
    }


    /** 그 요소 목록을 읽은 화면에서 그 단계들을 승인할 때의 승인 지문이다. 운영 코드와 같은 해석을 거친다. */
    private static String screen(String elements, List<PageStep> steps) {
        return PageReadScript.parse(JSON.readTree(read(elements)), "booking.example.com").screen(steps.stream().map(PageStep::ref).toList());
    }
}
