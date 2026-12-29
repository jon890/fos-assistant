package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.CoverElement;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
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
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActBlock;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Act;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Acted;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActedStep;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.testsupport.FakeBrowserFiles;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.domain.BrowserScreenLink.FileRefusal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 화면 묶음 조작과 승인 없는 누르기가 읽기 한 번으로 판정한 뒤 조작 요청 한 번을 보내고, 서비스의 답을 다시 판정하는지 본다
 * (docs/features/browser/browser-service/design.md 의 「3단계 바꾸는 동작」). 화면을 실제로 다루는 일은 이미지의 서비스 테스트가 본다.
 */
class BrowserPageActsTest {

    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");
    private static final Long OWNER = 7L;
    private static final String URL = "https://booking.example.com/apply";
    private static final String ELEMENTS = """
        [{"ref":"e1","kind":"input","effect":"blocked","label":"이름","input_type":"text"},
        {"ref":"e2","kind":"button","effect":"blocked","label":"다음"},
        {"ref":"e3","kind":"button","effect":"blocked","label":"신청하기","human_only":true,"reason":"publish"}]""";
    private static final String LEFT_SCREEN = """
        [{"ref":"e1","kind":"link","effect":"link:test","label":"주문 상세","href":"https://booking.example.com/orders/1","free_click":true},
        {"ref":"e2","kind":"select","label":"색상","options":["라벤더"],"effect":"option:test","delegatable":true},
        {"ref":"e4","kind":"button","effect":"blocked","label":"구매하기","delegatable":true}]""";
    private static final String QUANTITY = """
        [{"ref":"e1","kind":"input","label":"수량","input_type":"number","effect":"quantity:test"},
        {"ref":"e2","kind":"button","effect":"blocked","label":"다음"},
        {"ref":"e3","kind":"button","effect":"blocked","label":"신청하기","human_only":true,"reason":"publish"}]""";
    private static final String DOCUMENT = "1764374400000.5";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final PageActLog LOG = new PageActLog(new WorkLogContext(OWNER, null, null, null, null), "browser-card:test");
    private static final BrowserTabScope PURCHASE_SCOPE = new BrowserTabScope(30L, null);
    private static final UUID PAYMENT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    /** 서비스의 요청을 다시 보내는 길은 이 테스트의 대역보다 아래에 있다. 여기서는 조작 요청이 한 번만 갔는지로 본다. */
    private static final BackgroundTasks INLINE = new BackgroundTasks() {
        @Override
        public Thread start(String name, Runnable task) {
            task.run();
            return Thread.currentThread();
        }


        @Override
        public Thread unstarted(String name, Runnable task) {
            return new Thread(task, name);
        }
    };

    private final FakeCdp cdp = new FakeCdp();
    private final FakeBrowserScreens service = FakeBrowserScreens.over(cdp);
    private final FakeBrowserFiles files = new FakeBrowserFiles();
    private final UserBrowserRepository repository = mock(UserBrowserRepository.class);
    private final BrowserHost host = mock(BrowserHost.class);
    private final BrowserHumanStops stops = mock(BrowserHumanStops.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final BrowserKeptTabs keptTabs = mock(BrowserKeptTabs.class, CALLS_REAL_METHODS);
    private final WorkLogWriter workLogs = mock(WorkLogWriter.class);
    private final WorkLogResults workLogResults = mock(WorkLogResults.class);
    private final List<WorkLogEntry> logged = new ArrayList<>();
    private final List<Integer> actsBeforeLog = new ArrayList<>();
    private final AtomicReference<Runnable> kick = new AtomicReference<>();
    private final AtomicBoolean heldDuring = new AtomicBoolean();
    private BrowserAgentTabs agentTabs;
    private BrowserTabControl tabs;
    private BrowserPageActs acts;
    private final BrowserCheckoutPages checkoutPages = mock(BrowserCheckoutPages.class);

    private final InstallationSettingStore installationSettings = mock(InstallationSettingStore.class);
    private final AppUserRepository users = mock(AppUserRepository.class);


    @BeforeEach
    void setUp() {
        when(checkoutPages.blocked()).thenReturn(url -> false);
        AppUser owner = mock(AppUser.class);
        when(owner.groupId()).thenReturn(1L);
        when(users.findById(OWNER)).thenReturn(Optional.of(owner));
        UserBrowser browser = UserBrowser.create(OWNER, "p7", NOW);
        browser.beginStart(NOW);
        browser.markRunning(new BrowserRef("c-owner"), NOW);
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(repository.find(any())).thenReturn(Optional.of(browser));
        when(host.locate(new BrowserRef("c-owner"))).thenReturn(true);
        when(stops.watch(anyLong(), any())).thenAnswer(call -> {
            kick.set(call.getArgument(1));
            return (BrowserUsageHandle)() -> {
            };
        });
        cdp.pages.add(new BrowserWindow("T1", "신청서", URL));
        show(ELEMENTS);
        agentTabs = new BrowserAgentTabs();
        tabs = new BrowserTabControl(repository, mock(UserBrowserService.class), host, cdp, agentTabs,
            keptTabs, owners, new BrowserUsage(), BrowserHolds.login(),
            mock(BrowserStartupCookies.class), new BrowserCurrentScreen(service), mock(UserBrowserRevival.class), service, key -> Optional.of(77L));
        acts = new BrowserPageActs(tabs, cdp, service, files, agentTabs, stops, owners, new BrowserUsage(), mock(UserBrowserService.class), workLogs,
            workLogResults, INLINE, checkoutPages);
        service.acting = act -> {
            heldDuring.set(agentTabs.held(11L, "T1"));
            return FakeBrowserScreens.allDone(act);
        };
        when(workLogs.record(any())).thenAnswer(call -> {
            logged.add(call.getArgument(0));
            actsBeforeLog.add(service.acts.size());
            WorkLog row = mock(WorkLog.class);
            when(row.id()).thenReturn(100L + logged.size());
            return row;
        });
    }


    @Test
    @DisplayName("쓰기 단계의 작업 기록을 모두 조작 요청 전에 남기고 끝나면 결과를 채운다. 요약에는 넣은 글이 없고 원문에만 있다")
    void logsEveryStepBeforeSending() {
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2, "T1"));
        assertThat(actsBeforeLog).as("줄을 남길 때는 조작 요청이 아직 가지 않았다").containsExactly(0, 0);
        assertThat(logged).extracting(WorkLogEntry::sourceKey).containsExactly("browser-card:test:0", "browser-card:test:1");
        assertThat(logged).extracting(WorkLogEntry::kind).containsOnly(WorkLogKind.BROWSER);
        assertThat(logged.getFirst().summary()).isEqualTo("booking.example.com에서 글자를 넣었다").doesNotContain("홍길동");
        assertThat(logged.getFirst().raw()).contains("홍길동");
        assertThat(logged.get(1).summary()).isEqualTo("booking.example.com에서 누르기를 했다");
        verify(workLogResults).settle(101L, WorkLogResult.DONE);
        verify(workLogResults).settle(102L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("작업 기록을 하나라도 남기지 못하면 조작 요청을 보내지 않고, 이미 남긴 앞 줄은 실패로 채운다")
    void sendsNothingWhenAnyLogFails() {
        WorkLog first = mock(WorkLog.class);
        when(first.id()).thenReturn(101L);
        when(workLogs.record(any())).thenReturn(first).thenThrow(new IllegalStateException("work log"));

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.NOT_LOGGED, 0, "T1"));
        assertThat(service.count("screen.act")).isZero();
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("묶음 조작은 단계 수와 무관하게 읽기 한 번과 조작 한 번이고, 단계를 그 순서대로 보내며 하는 동안 탭을 쥐고 끝나면 놓는다")
    void readsOnceAndSendsOneActWhileHolding() {
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"), PageStep.type("e1", "김철수")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 3, "T1"));
        assertThat(service.calls).containsExactly("screen.read", "screen.act");
        Act sent = service.acts.getFirst();
        assertThat(sent.tabId()).isEqualTo("T1");
        assertThat(sent.documentUrl()).isEqualTo(URL);
        assertThat(sent.document()).isEqualTo(DOCUMENT);
        assertThat(sent.steps()).extracting(ActStep::action).containsExactly("type", "click", "type");
        assertThat(sent.steps().get(0)).isEqualTo(new ActStep("type", new ActTarget("e1", "input", "이름", false, "", null), "홍길동", null, null, false, false, "approved"));
        assertThat(sent.steps().get(1)).isEqualTo(new ActStep("click", new ActTarget("e2", "button", "다음", false, "", null), null, null, null, false, false, "approved"));
        assertThat(heldDuring).isTrue();
        assertThat(agentTabs.held(11L, "T1")).isFalse();
    }


    @Test
    @DisplayName("부르는 쪽이 방금 읽은 결과를 넘기면 다시 읽지 않고 조작 요청 한 번만 보낸다")
    void doesNotReadAgainWhenCallerAlreadyRead() {
        ScreenRead seen = tabs.read(browser(OWNER), null, List.of());
        service.calls.clear();
        List<PageStep> steps = List.of(PageStep.click("e2"));

        PageActResult result = acts.actApproved(browser(OWNER), PageActScreen.seen(seen, List.of()), screen(ELEMENTS, steps), steps, false, LOG);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(service.calls).containsExactly("screen.act");
    }


    @Test
    @DisplayName("고르기는 선택지 이름을, 켜고 끄는 요소는 켜짐 상태를 대상 줄에 넣어 보낸다")
    void sendsOptionAndToggleState() {
        String form = """
            [{"ref":"e1","kind":"input","effect":"blocked","label":"동의","toggle":true,"checked":false},
            {"ref":"e2","kind":"select","effect":"option:test","label":"시작 연도","options":["2024","2025"]},
            {"ref":"e3","kind":"button","effect":"blocked","label":"알림","toggle":true}]""";
        show(form);

        PageActResult result = act(form, List.of(PageStep.click("e1"), PageStep.select("e2", "2025"), PageStep.click("e3")), false);

        assertThat(result.status()).isEqualTo(PageActStatus.DONE);
        List<ActStep> steps = service.acts.getFirst().steps();
        assertThat(steps.get(0).target().state()).isEqualTo(false);
        assertThat(steps.get(1)).isEqualTo(new ActStep("select", new ActTarget("e2", "select", "시작 연도", false, "", null), null, "2025", null, false, false, "approved"));
        assertThat(steps.get(2).target().state()).isEqualTo("unknown");
    }


    @Test
    @DisplayName("화면은 그대로인데 비밀 칸의 양식이거나 구매 요소, 사람만 할 요소라 보내지 않았으면 화면이 바뀌었다고 하지 않고 그 까닭을 돌려준다")
    void tellsWhyFirstStepIsBlocked() {
        for (var each : Map.of("locked", PageActBlock.PROTECTED_FORM, "purchase-start:test", PageActBlock.PURCHASE).entrySet()) {
            String form = """
                [{"ref":"e1","kind":"input","effect":"%s","label":"선택 발급","input_type":"radio","toggle":true,"radio":true,"checked":false}]""".formatted(each.getKey());
            show(form);

            assertThat(act(form, List.of(PageStep.click("e1")), false)).as(each.getKey()).isEqualTo(PageActResult.blocked("T1", each.getValue()));
        }
        show(ELEMENTS);
        assertThat(act(ELEMENTS, List.of(PageStep.click("e3")), false).block()).isEqualTo(PageActBlock.HUMAN_ONLY);
        String odd = "https://booking.example.com/apply?q=a|b";
        cdp.pages.set(0, new BrowserWindow("T1", "신청서", odd));
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS, odd, DOCUMENT));
        List<PageStep> steps = List.of(PageStep.click("e2"));
        String shown = PageReadScript.parse(JSON.readTree(read(ELEMENTS, odd, DOCUMENT)), "booking.example.com").screen(List.of("e2"));
        assertThat(acts.actApproved(browser(OWNER), unread(), shown, steps, false, LOG)).as("쿼리의 글자 때문에 읽지 못하는 주소")
            .isEqualTo(PageActResult.blocked("T1", PageActBlock.PAGE_ADDRESS));
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("읽은 화면에서 대상 요소의 이름이 승인 때와 다르면 조작 요청을 보내지 않는다")
    void refusesChangedTarget() {
        show(ELEMENTS.replace("이름", "성명"));

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        assertThat(service.count("screen.act")).isZero();
        assertThat(logged).isEmpty();
    }


    @Test
    @DisplayName("광고·소식처럼 대상이 아닌 영역의 글이 승인 뒤에 바뀌어도 같은 문서면 조작을 보낸다")
    void ignoresMovingAreaOnSameDocument() {
        String moving = ELEMENTS.replace("]", ",\n{\"ref\":\"e4\",\"kind\":\"link\",\"effect\":\"link:test\",\"label\":\"%s\"}]");
        show(moving.formatted("소식 2"));

        PageActResult result = act(moving.formatted("소식 1"), List.of(PageStep.type("e1", "가습기"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 2, "T1"));
    }


    @Test
    @DisplayName("이름이 같은 요소가 여럿인 대상은 화면 전체의 요소 줄을 함께 보내고, 이웃 요소가 그 번호로 밀려 오거나 다른 영역이 바뀌면 보내지 않는다")
    void sendsRowsForTwinTargetAndRefusesShiftedOnes() {
        String twins = """
            [{"ref":"e1","kind":"link","effect":"link:test","label":"소식 1"},
            {"ref":"e2","kind":"button","effect":"blocked","label":"담기"},
            {"ref":"e3","kind":"button","effect":"blocked","label":"담기"}]""";
        List<PageStep> steps = List.of(PageStep.click("e3"));
        String approved = screen(twins, steps);

        // 앞에 「담기」 가 하나 끼어 승인한 두 번째 「담기」 자리(e3)에 다른 「담기」 가 왔다
        show("""
            [{"ref":"e1","kind":"link","effect":"link:test","label":"소식 1"},
            {"ref":"e2","kind":"button","effect":"blocked","label":"담기"},
            {"ref":"e3","kind":"button","effect":"blocked","label":"담기"},
            {"ref":"e4","kind":"button","effect":"blocked","label":"담기"}]""");
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        // 이름이 같은 요소가 여럿이면 다른 영역의 글이 바뀌어도 그 번호의 요소를 믿지 않는다
        show(twins.replace("소식 1", "소식 2"));
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();

        show(twins);
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(service.acts.getFirst().steps().getFirst().target().rows()).isEqualTo(List.of(
            List.of("e1", "link", "소식 1", false), List.of("e2", "button", "담기", false), List.of("e3", "button", "담기", false)));
    }


    @Test
    @DisplayName("승인 때 이름이 하나뿐이던 대상과 같은 이름의 요소가 실행 때 생기면 조작 요청을 보내지 않는다")
    void refusesWhenTargetGetsTwin() {
        List<PageStep> steps = List.of(PageStep.click("e2"));
        String approved = screen(ELEMENTS, steps);
        show(ELEMENTS.replace("]", ",\n{\"ref\":\"e4\",\"kind\":\"button\",\"effect\":\"blocked\",\"label\":\"다음\"}]"));

        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("요소가 같아도 다른 페이지로 갔거나 새로 고친 문서면 조작 요청을 보내지 않는다")
    void refusesOtherDocument() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"));
        String approved = screen(ELEMENTS, steps);

        cdp.pages.set(0, new BrowserWindow("T1", "신청서", URL + "?step=2"));
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS, URL + "?step=2", DOCUMENT));
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        cdp.pages.set(0, new BrowserWindow("T1", "신청서", URL));
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS, URL, "1764374460000.25"));
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("사람만 할 요소는 보내지 않고, 멈출 곳이 있으면 모든 단계 뒤에 넘긴다. 넘기기만 하는 카드는 읽기만 하고 화면이 다르면 넘기지 않는다")
    void neverSendsHumanOnlyAndHandsOff() {
        assertThat(act(ELEMENTS, List.of(PageStep.click("e3")), false).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();

        assertThat(act(ELEMENTS, List.of(PageStep.type("e1", "홍길동")), true)).isEqualTo(new PageActResult(PageActStatus.HANDED_OFF, 1, "T1"));
        assertThat(service.acts.getFirst().steps()).extracting(step -> step.target().ref()).containsExactly("e1");

        service.acts.clear();
        assertThat(act(ELEMENTS, List.of(), true)).isEqualTo(new PageActResult(PageActStatus.HANDED_OFF, 0, "T1"));
        cdp.responses.put("Runtime.evaluate", read(ELEMENTS, URL, "1764374460000.25"));
        assertThat(act(ELEMENTS, List.of(), true).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("보낼 조작 없이 결제 단추만 사람에게 넘기는 사이 사람이 가져갔으면 아무것도 하지 않은 것으로 끝낸다")
    void handOffOnlyTakenOverIsNotUnsure() {
        // 화면을 읽은 뒤 넘기기 전에 사람이 가져간다
        when(checkoutPages.blocked()).thenAnswer(call -> {
            when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
            return (Predicate<String>)url -> false;
        });

        assertThat(act(ELEMENTS, List.of(), true)).isEqualTo(new PageActResult(PageActStatus.TAKEN_BEFORE, 0, "T1"));
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("사람 몫 단계가 뒤에 섞인 계획은 그 앞까지만 보내고 한 것까지 알린 뒤 멈춘다")
    void sendsOnlyStepsBeforeHumanOnly() {
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e3"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        assertThat(service.acts.getFirst().steps()).extracting(step -> step.target().ref()).containsExactly("e1");
        assertThat(logged).hasSize(1);
    }


    @Test
    @DisplayName("단계가 많아 요청 본문이 서비스의 상한을 넘으면 담기는 앞 단계까지만 보내고 한 것까지 알린 뒤 멈춘다. 보내지 않은 단계의 줄은 남기지 않는다")
    void sendsOnlyStepsThatFitInOneRequest() {
        service.fits = 1;

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e3")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        assertThat(service.acts.getFirst().steps()).extracting(step -> step.target().ref()).containsExactly("e1");
        assertThat(logged).hasSize(1);
    }


    @Test
    @DisplayName("서비스가 대상이 달라져 멈췄다고 답하면 한 단계가 없을 때 화면이 바뀐 것으로, 있으면 멈춤으로 끝내고 하지 않은 단계의 줄을 실패로 채운다")
    void mapsChangedReply() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"), PageStep.type("e1", "김철수"));
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.CHANGED));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);
        verify(workLogResults).settle(103L, WorkLogResult.FAILED);

        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 1, BrowserScreenLink.CHANGED));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        verify(workLogResults).settle(104L, WorkLogResult.DONE);
        verify(workLogResults).settle(105L, WorkLogResult.FAILED);
        verify(workLogResults).settle(106L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("누르기가 띄운 화면이 아직 뜨는 중이면 다 한 결과에도 그 사실을 남긴다")
    void keepsPageLoading() {
        service.acting = act -> {
            Acted all = FakeBrowserScreens.stoppedAt(act, act.steps().size(), null);
            return new BrowserScreenLink.Done<>(new Acted(all.tabId(), all.done(), null, all.steps(), null, PageDialogs.NONE, null, null, false, true));
        };
        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1").loading(true));
        assertThat(act(ELEMENTS, steps, true)).isEqualTo(new PageActResult(PageActStatus.HANDED_OFF, 1, "T1").loading(true));
        show("""
            [{"ref":"e2","kind":"button","effect":"expand:test","label":"더 보기","free_click":true}]""");
        assertThat(click("e2")).isEqualTo(new PageClick(PageClick.Status.CLICKED, "booking.example.com", PageDialogs.NONE, false, null, true));
    }


    @Test
    @DisplayName("누르다 확인 창이 뜨면 눌렸을 수 있어 멈춤과 결과 모름으로 남기고, 누르기 전에 떠 있었으면 하지 않은 것으로 끝낸다")
    void mapsDialogDuringAndBeforeClick() {
        PageDialogs open = new PageDialogs(new PageDialog("confirm", "정말 신청할까요?"), List.of());
        List<PageStep> steps = List.of(PageStep.click("e2"));
        service.acting = act -> {
            Acted stopped = FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED);
            return new BrowserScreenLink.Done<>(new Acted(stopped.tabId(), 0, stopped.stopped(), stopped.steps(), null, open));
        };
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.STOPPED, 0, "T1").with(open));
        verify(workLogResults).settle(101L, WorkLogResult.UNKNOWN);

        service.acting = act -> new BrowserScreenLink.Refused<>("dialog_open", "", "", "T1", open);
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1").with(open));
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);

        show("""
            [{"ref":"e2","kind":"button","effect":"expand:test","label":"더 보기","free_click":true}]""");
        assertThat(click("e2")).isEqualTo(new PageClick(PageClick.Status.PAGE_CHANGED, "booking.example.com", open, false));
        assertThat(service.actRules).allMatch(BrowserScreenLink.Rules::closesAlerts);
    }


    @Test
    @DisplayName("팝업이 단추를 덮어 누르지 못하면 화면이 바뀐 것과 다른 결과로 덮은 요소를 돌려주고, 누르지 않은 단계라 작업 기록은 실패로 남긴다")
    void mapsCoveredClick() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")));
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        service.acting = act -> covered(act, 1, cover);
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(PageActResult.covered(1, "T1", null, cover));
        verify(workLogResults).settle(101L, WorkLogResult.DONE);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);

        service.acting = act -> covered(act, 0, cover);
        assertThat(act(ELEMENTS, List.of(PageStep.click("e2")), false)).isEqualTo(PageActResult.covered(0, "T1", null, cover));
        verify(workLogResults).settle(103L, WorkLogResult.FAILED);

        show("""
            [{"ref":"e2","kind":"button","effect":"expand:test","label":"더 보기","free_click":true}]""");
        assertThat(click("e2")).isEqualTo(new PageClick(PageClick.Status.COVERED, "booking.example.com", PageDialogs.NONE, false, cover, false));
    }


    @Test
    @DisplayName("덮여 멈추기 전 단계가 새 창을 열었으면 그 창의 번호를 잃지 않고 돌려준다")
    void coveredKeepsOpenedTab() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of());
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        service.acting = act -> covered(act, 1, "CHILD", cover);

        assertThat(act(ELEMENTS, steps, false)).isEqualTo(PageActResult.covered(1, "T1", "CHILD", cover));
    }


    @Test
    @DisplayName("한 단계도 하지 못하고 덮였으면 그사이 열린 창은 앞 조작이 늦게 연 것이라 돌려주지 않고, 구매 허락이 원래 창에 남게 한다")
    void coveredWithoutStepIgnoresOpenedTab() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of());
        service.acting = act -> covered(act, 0, "AD", cover);

        assertThat(act(ELEMENTS, List.of(PageStep.click("e2")), false)).isEqualTo(PageActResult.covered(0, "T1", null, cover));
    }


    @Test
    @DisplayName("덮였다는 답이 와도 그사이 사람이 화면을 가져갔으면 가져간 것으로 끝낸다")
    void takenWinsOverCovered() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")));
        service.acting = act -> {
            kick.get().run();
            return covered(act, 1, cover);
        };
        assertThat(act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false))
            .isEqualTo(new PageActResult(PageActStatus.TAKEN_OVER, 1, "T1"));
    }


    @Test
    @DisplayName("덮였다는 답의 단계 기록이 요청한 문서와 다르면 덮인 것으로 믿지 않고 화면이 바뀐 것으로 끝낸다")
    void mismatchedCoveredReplyIsScreenChanged() {
        Cover cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")));
        service.acting = act -> {
            Acted stopped = FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED);
            ActedStep other = new ActedStep(URL, "다른 문서", stopped.steps().getFirst().target());
            return new BrowserScreenLink.Done<>(new Acted(stopped.tabId(), 0, stopped.stopped(), List.of(other), null, PageDialogs.NONE, cover));
        };
        assertThat(act(ELEMENTS, List.of(PageStep.click("e2")), false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
    }


    private static BrowserScreenLink.Reply<Acted> covered(BrowserScreenLink.Act act, int done, Cover cover) {
        return covered(act, done, null, cover);
    }


    private static BrowserScreenLink.Reply<Acted> covered(BrowserScreenLink.Act act, int done, String openedTabId, Cover cover) {
        Acted stopped = FakeBrowserScreens.stoppedAt(act, done, BrowserScreenLink.FAILED);
        return new BrowserScreenLink.Done<>(new Acted(stopped.tabId(), done, stopped.stopped(), stopped.steps(), openedTabId, PageDialogs.NONE, cover));
    }


    @Test
    @DisplayName("조작 직전 읽기에서 알림창을 닫았으면 비서도 승인한 사람도 그 글을 보지 못했으므로 누르지 않고 글을 돌려준다")
    void refusesToActAfterClosingUnseenAlert() {
        PageDialogs closed = new PageDialogs(null, List.of(new PageDialog("alert", "가격이 바뀌었습니다")));
        ScreenRead read = tabs.read(browser(OWNER), null, List.of()).with(closed);
        PageActScreen view = PageActScreen.seen(read, List.of());
        List<PageStep> steps = List.of(PageStep.click("e2"));

        assertThat(acts.act(browser(OWNER), view, screen(ELEMENTS, steps), steps, false, LOG))
            .isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1").with(closed));
        assertThat(acts.click(browser(OWNER), view, "e2", url -> false)).isEqualTo(new PageClick(PageClick.Status.PAGE_CHANGED, "", closed, false));
        assertThat(service.count("screen.act")).isZero();
        assertThat(logged).isEmpty();
    }


    @Test
    @DisplayName("서비스가 편집기 글이 비었거나 동작이 실패했다고 답하면 멈춘 단계의 줄은 결과를 모르는 것으로, 그 뒤는 실패로 채운다")
    void mapsClearedAndFailedReply() {
        List<PageStep> steps = List.of(PageStep.type("e1", "안녕\n다음 줄"), PageStep.click("e2"));
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.CLEARED));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.EDITOR_CLEARED, 0, "T1"));
        verify(workLogResults).settle(101L, WorkLogResult.UNKNOWN);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);

        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        verify(workLogResults).settle(103L, WorkLogResult.UNKNOWN);

        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 1, BrowserScreenLink.FAILED));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        verify(workLogResults).settle(105L, WorkLogResult.DONE);
        verify(workLogResults).settle(106L, WorkLogResult.UNKNOWN);
    }


    @Test
    @DisplayName("일반 단일 클릭의 대상을 서비스가 찾지 못하면 page_changed로 돌려준다")
    void reportsUnmatchedSingleClick() {
        String buttons = """
            [{"ref":"e1","kind":"button","label":"사이즈 펼치기","effect":"blocked","click_key":"상품 옵션"}]
            """;
        show(buttons);
        List<PageStep> steps = List.of(PageStep.click("e1"));
        service.actAnswer = new BrowserScreenLink.Refused<>("page_changed", "", "", "");

        assertThat(acts.act(browser(OWNER), unread(), screen(buttons, steps), steps, false, LOG))
            .isEqualTo(new PageActResult(PageActStatus.PAGE_CHANGED, 0, "T1"));
        assertThat(service.acts.getLast().steps().getFirst().target().clickMatch())
            .isEqualTo(new BrowserScreenLink.ClickMatch("상품 옵션", 1));
    }


    @Test
    @DisplayName("서비스가 아무것도 하지 않고 서명해 거절하면 모든 줄을 실패로 채워 확인 중으로 남는 줄이 없다")
    void settlesEveryLineOnSignedRefusal() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        service.actAnswer = new BrowserScreenLink.Refused<>("page_changed", "", "", "");
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        service.actAnswer = new BrowserScreenLink.Refused<>("tab_in_use", "", "", "");
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);
        service.actAnswer = new BrowserScreenLink.Refused<>("blocked_site", "", "", "");
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.NON_PUBLIC_ADDRESS);
        service.actAnswer = new BrowserScreenLink.Refused<>("owned_site", "", "mail", "");
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        service.actAnswer = new BrowserScreenLink.Refused<>("page_unreachable", "", "", "");
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        service.actAnswer = new BrowserScreenLink.Refused<>("page_waiting", "", "", "T1");
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.PAGE_WAITING);
        service.actAnswer = new BrowserScreenLink.Refused<>("tab_crashed", "", "", "T1");
        assertThatThrownBy(() -> act(ELEMENTS, steps, false)).isInstanceOfSatisfying(CrashedTabException.class, ex -> assertThat(ex.tabId()).isEqualTo("T1"));

        for (long id = 101; id <= 114; id++) {
            verify(workLogResults).settle(id, WorkLogResult.FAILED);
        }
        verify(workLogResults, never()).settle(anyLong(), ArgumentMatchers.eq(WorkLogResult.UNKNOWN));
    }


    @Test
    @DisplayName("서비스가 성공으로 답해도 단계 직전의 주소가 플러그인이 맡는 사이트이거나 공개 웹 주소가 아니면 그 단계부터 실패로 기록한다")
    void recordsFailureWhenReplyUrlIsOwnedOrInternal() {
        List<PageStep> steps = List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2"));
        for (String moved : List.of("https://mail.example.org/inbox", "https://office.internal/")) {
            service.acting = act -> {
                Acted all = FakeBrowserScreens.stoppedAt(act, 2, null);
                ActedStep second = all.steps().get(1);
                return new BrowserScreenLink.Done<>(new Acted(act.tabId(), 2, null,
                    List.of(all.steps().getFirst(), new ActedStep(moved, second.document(), second.target()))));
            };
            PageActResult result = acts.actApproved(browser(OWNER), PageActScreen.unread("T1", List.of(new OwnedSite("mail.example.org", "mail"))), screen(ELEMENTS, steps),
                steps, false, LOG);
            assertThat(result).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        }
        verify(workLogResults).settle(101L, WorkLogResult.DONE);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);
        verify(workLogResults).settle(103L, WorkLogResult.DONE);
        verify(workLogResults).settle(104L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("서비스가 성공으로 답해도 대상 줄이나 문서가 보낸 것과 다르면 실패로 기록하고, 번호만 밀린 대상은 같은 것으로 본다")
    void recordsFailureWhenReplyTargetDiffers() {
        List<PageStep> steps = List.of(PageStep.click("e2"));
        service.acting = act -> new BrowserScreenLink.Done<>(new Acted(act.tabId(), 1, null,
            List.of(new ActedStep(URL, DOCUMENT, new ActTarget("e2", "button", "결제", false, "", null)))));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);

        service.acting = act -> new BrowserScreenLink.Done<>(new Acted(act.tabId(), 1, null,
            List.of(new ActedStep(URL, "1764374460000.25", new ActTarget("e2", "button", "다음", false, "", null)))));
        assertThat(act(ELEMENTS, steps, false).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);

        service.acting = act -> new BrowserScreenLink.Done<>(new Acted(act.tabId(), 1, null,
            List.of(new ActedStep(URL, DOCUMENT, new ActTarget("e5", "button", "다음", false, "", null)))));
        assertThat(act(ELEMENTS, steps, false)).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        verify(workLogResults).settle(103L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("묶음 도중 사람이 카드로 넘겨받으면 그 조작의 번호로 멈춤을 보내고 사람이 가져감으로 끝낸다. 하지 않은 단계의 줄은 실패다")
    void sendsStopWhenHumanTakesOver() {
        service.acting = act -> {
            kick.get().run();
            return new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 1, BrowserScreenLink.TAKEN));
        };

        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.TAKEN_OVER, 1, "T1"));
        assertThat(service.stops).containsExactly(service.acts.getFirst().actId());
        assertThat(service.acts.getFirst().actId()).matches("^[A-Za-z0-9_-]{1,64}$");
        verify(workLogResults).settle(101L, WorkLogResult.DONE);
        verify(workLogResults).settle(102L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("탭을 쥔 직후 사람이 넘겨받았으면 조작 요청을 보내지 않고 사람이 가져감으로 끝내며 남긴 줄을 실패로 채운다")
    void sendsNothingWhenTakenOverBeforeSending() {
        when(stops.watch(anyLong(), any())).thenAnswer(call -> {
            when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
            return (BrowserUsageHandle)() -> {
            };
        });

        assertThat(act(ELEMENTS, List.of(PageStep.type("e1", "홍길동")), false)).isEqualTo(new PageActResult(PageActStatus.TAKEN_BEFORE, 0, "T1"));
        assertThat(service.count("screen.act")).isZero();
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("서비스가 다 했다고 답한 뒤에도 사람이 쥐고 있으면 사람이 가져감으로 끝낸다")
    void checksHumanHoldAfterReply() {
        service.acting = act -> {
            when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
            return FakeBrowserScreens.allDone(act);
        };

        assertThat(act(ELEMENTS, List.of(PageStep.click("e2")), false)).isEqualTo(new PageActResult(PageActStatus.TAKEN_OVER, 1, "T1"));
    }


    @Test
    @DisplayName("조작 요청에 답이 없으면 다시 보내지 않고 닿지 못함으로 끝내며, 단계가 됐을 수 있어 모든 줄을 결과를 모르는 것으로 채운다")
    void doesNotResendUnreachableAct() {
        service.actAnswer = new BrowserScreenLink.Unreachable<>();

        assertThatThrownBy(() -> act(ELEMENTS, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e2")), false))
            .isInstanceOf(IllegalStateException.class);
        assertThat(service.count("screen.act")).isEqualTo(1);
        verify(workLogResults).settle(101L, WorkLogResult.UNKNOWN);
        verify(workLogResults).settle(102L, WorkLogResult.UNKNOWN);
    }


    @Test
    @DisplayName("꺼짐과 입력 종류가 바뀌는 것만으로는 승인 지문이 바뀌지 않는다")
    void screenIgnoresDisabledAndInputType() {
        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(screen(ELEMENTS.replace("{\"ref\":\"e2\",\"kind\":\"button\",\"effect\":\"blocked\",\"label\":\"다음\"}",
            "{\"ref\":\"e2\",\"kind\":\"button\",\"effect\":\"blocked\",\"label\":\"다음\",\"disabled\":true}"), steps)).isEqualTo(screen(ELEMENTS, steps));
    }


    @Test
    @DisplayName("사람이 쥐고 있으면 서비스를 부르지 않고, 지금 화면이 승인한 탭이 아니거나 내부 주소면 조작 요청을 보내지 않는다")
    void refusesHeldOtherTabAndInternal() {
        when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
        assertThatThrownBy(() -> acts.actApproved(browser(OWNER), unread(), "s", List.of(PageStep.click("e2")), false, LOG))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
        assertThat(service.calls).isEmpty();
        when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(false);

        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(acts.actApproved(browser(OWNER), PageActScreen.unread("NOPE", List.of()), screen(ELEMENTS, steps), steps, false, LOG))
            .isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        cdp.pages.set(0, new BrowserWindow("T1", "사내", "https://office.internal/"));
        assertThat(acts.actApproved(browser(OWNER), unread(), "s", steps, false, LOG).status()).isEqualTo(PageActStatus.NON_PUBLIC_ADDRESS);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("넘기기 카드가 지키는 탭에는 조작 요청을 보내지 않는다")
    void refusesKeptTab() {
        ScreenRead seen = tabs.read(browser(OWNER), null, List.of());
        when(keptTabs.keptTabs(OWNER, NOW, null)).thenReturn(Set.of("T1"));
        List<PageStep> steps = List.of(PageStep.click("e2"));

        assertThat(acts.actApproved(browser(OWNER), PageActScreen.seen(seen, List.of()), screen(ELEMENTS, steps), steps, false, LOG).status())
            .isEqualTo(PageActStatus.UNKNOWN_TAB);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("비서가 떠난 결제 화면의 탭은 카드가 지키는 중에도 그 범위의 링크 누르기와 일반 조작, 사람에게 넘기기를 받는다")
    void actsOnLeftPaymentTab() {
        leavePaymentTab();
        show(LEFT_SCREEN);

        var option = List.of(PageStep.select("e2", "라벤더"));
        assertThat(acts.act(browser(OWNER), unread().by(PURCHASE_SCOPE), screen(LEFT_SCREEN, option), option, false, LOG))
            .isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(acts.act(browser(OWNER), unread().by(PURCHASE_SCOPE), screen(LEFT_SCREEN, List.of()), List.of(), true, LOG).status())
            .isEqualTo(PageActStatus.HANDED_OFF);
        assertThat(acts.click(browser(OWNER), unread().by(PURCHASE_SCOPE), "e1", url -> false).status()).isEqualTo(PageClick.Status.CLICKED);
    }


    @Test
    @DisplayName("비서가 떠난 결제 화면의 탭에서도 구매 허락, 주문서 준비, 결제 확정, 승인 카드의 조작은 탭 보호에 막힌다")
    void purchaseStaysBlockedOnLeftPaymentTab() {
        show(LEFT_SCREEN);
        ScreenRead seen = tabs.read(browser(OWNER), null, List.of());
        leavePaymentTab();
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.KEPT);
        var view = PageActScreen.seen(seen, List.of()).by(PURCHASE_SCOPE);
        var buy = List.of(PageStep.click("e4"));
        String screen = screen(LEFT_SCREEN, buy);

        assertThat(List.of(
            acts.shop(browser(OWNER), view, screen, buy, LOG),
            acts.shop(browser(OWNER), view, screen, buy, LOG, PURCHASE_SCOPE),
            acts.assigned(browser(OWNER), view, screen, buy, LOG, NOW),
            acts.act(browser(OWNER), view, screen, buy, false, true, URL, LOG, PURCHASE_SCOPE),
            acts.act(browser(OWNER), view, screen, buy, false, true, URL, LOG, null),
            acts.prepareCheckout(browser(OWNER), view, screen, buy, false, URL, List.of(), LOG),
            acts.confirmPayment(browser(OWNER), seen, "e4", screen, LOG, PURCHASE_SCOPE, PAYMENT),
            acts.dismissPaymentPopup(browser(OWNER), view, "e4", LOG, PURCHASE_SCOPE),
            acts.actApproved(browser(OWNER), view, screen, buy, false, LOG)))
                .extracting(PageActResult::status).containsOnly(PageActStatus.UNKNOWN_TAB);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("비서가 떠난 결제 화면의 탭에서도 결제와 비밀번호, 인증처럼 사람만 누르는 단추는 보내지 않는다")
    void humanButtonsStayBlockedOnLeftPaymentTab() {
        leavePaymentTab();
        for (String reason : List.of("payment", "secret", "authentication")) {
            String elements = """
                [{"ref":"e1","kind":"button","effect":"blocked","label":"확인","human_only":true,"reason":"%s","free_click":true}]""".formatted(reason);
            show(elements);
            var press = List.of(PageStep.click("e1"));

            assertThat(acts.click(browser(OWNER), unread().by(PURCHASE_SCOPE), "e1", url -> false).status()).as(reason).isEqualTo(PageClick.Status.HUMAN_ONLY);
            assertThat(acts.act(browser(OWNER), unread().by(PURCHASE_SCOPE), screen(elements, press), press, false, LOG).done()).as(reason).isZero();
        }
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("비서가 화면을 읽은 뒤 사용자가 결제 화면을 다시 열면 누르기와 조작을 보내지 않고, 다른 하위 작업의 조작도 보내지 않는다")
    void actsStopWhenPersonReturnsOrOtherWork() {
        leavePaymentTab();
        show(LEFT_SCREEN);
        ScreenRead seen = tabs.read(browser(OWNER), PURCHASE_SCOPE.forActs(), List.of());
        assertThat(seen.read().status()).isEqualTo(PageReadStatus.OK);
        var option = List.of(PageStep.select("e2", "라벤더"));
        String screen = screen(LEFT_SCREEN, option);

        var other = PageActScreen.seen(seen, List.of()).by(new BrowserTabScope(PURCHASE_SCOPE.conversationId(), 9L));
        assertThat(acts.act(browser(OWNER), other, screen, option, false, LOG).status()).as("다른 하위 작업").isEqualTo(PageActStatus.UNKNOWN_TAB);
        assertThat(acts.click(browser(OWNER), other, "e1", url -> false).status()).as("다른 하위 작업").isEqualTo(PageClick.Status.UNKNOWN_TAB);

        when(keptTabs.keptTabs(eq(OWNER), eq(NOW), any())).thenReturn(Set.of("T1"));
        var view = PageActScreen.seen(seen, List.of()).by(PURCHASE_SCOPE);
        assertThat(acts.act(browser(OWNER), view, screen, option, false, LOG).status()).as("다시 열었다").isEqualTo(PageActStatus.UNKNOWN_TAB);
        assertThat(acts.click(browser(OWNER), view, "e1", url -> false).status()).as("다시 열었다").isEqualTo(PageClick.Status.UNKNOWN_TAB);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("쓰기가 아닌 링크는 요소를 누르지 않고 그 목적지로 가는 단계를, 펼치기 단추는 승인 없는 누르기 표시를 단 누르기 단계를 보낸다")
    void clicksFreeLinkByGoingToItsTarget() {
        show("""
            [{"ref":"e1","kind":"link","effect":"link:test","label":"다음 쪽","href":"https://booking.example.com/apply?page=2","free_click":true},
            {"ref":"e2","kind":"button","effect":"expand:test","label":"더 보기","free_click":true}]""");

        assertThat(click("e1")).isEqualTo(new PageClick(PageClick.Status.CLICKED, "booking.example.com"));
        assertThat(service.calls).containsExactly("screen.read", "screen.act");
        assertThat(service.acts.getFirst().steps()).containsExactly(new ActStep("goto", new ActTarget("e1", "link", "다음 쪽", false, "", null), null, null,
            "https://booking.example.com/apply?page=2", true, false, "link:test"));
        assertThat(heldDuring).isTrue();
        assertThat(agentTabs.held(11L, "T1")).isFalse();
        assertThat(logged).as("승인 없는 누르기는 쓰기가 아니라 줄을 남기지 않는다").isEmpty();

        cdp.pages.set(0, new BrowserWindow("T1", "신청서", URL));
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(service.acts.get(1).steps()).containsExactly(new ActStep("click", new ActTarget("e2", "button", "더 보기", false, "", null), null, null, null,
            true, false, "expand:test"));
    }


    @Test
    @DisplayName("플러그인이 맡는 화면이나 링크 목적지는 조작 요청을 보내지 않고 맡는 쪽 호스트를 돌려준다")
    void refusesPluginOwnedSites() {
        show("""
            [{"ref":"e1","kind":"link","effect":"link:test","label":"메일","href":"https://mail.example.org/inbox","free_click":true}]""");

        assertThat(acts.click(browser(OWNER), unread(), "e1", url -> url.contains("mail.example.org")))
            .isEqualTo(new PageClick(PageClick.Status.OWNED_SITE, "mail.example.org"));
        assertThat(acts.click(browser(OWNER), unread(), "e1", url -> url.contains("booking.example.com")))
            .isEqualTo(new PageClick(PageClick.Status.OWNED_SITE, "booking.example.com"));
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("접속하지 못한 주소의 Chrome 오류 화면이 뜬 탭은 조작 요청을 보내지 않고 접속하지 못했다(page_unreachable)로 알린다")
    void refusesClickOnChromeErrorPage() {
        cdp.responses.put("Runtime.evaluate", read("""
            [{"ref":"e2","kind":"button","effect":"blocked","label":"다시 시도","free_click":true}]""", "chrome-error://chromewebdata/", DOCUMENT));

        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_UNREACHABLE);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("보기만 하는 실행의 누르기는 비서가 고른 단추와 링크를 이름과 종류로 거절하지 않고 누르며, 사람 몫 요소와 맡는 사이트로 가는 링크만 받지 않는다")
    void readOnlyRunClicksWhatAssistantPicked() {
        show("""
            [{"ref":"e1","kind":"button","label":"다음 달","effect":"blocked"},
            {"ref":"e2","kind":"button","label":"저장한 글 보기","effect":"blocked"},
            {"ref":"e3","kind":"button","label":"비밀번호","effect":"blocked","human_only":true,"reason":"secret"},
            {"ref":"e4","kind":"link","label":"맡는 사이트","href":"https://other.example.org/menu","effect":"blocked"},
            {"ref":"e5","kind":"link","label":"목록","href":"https://mail.example.org/list","effect":"blocked","free_click":true},
            {"ref":"e6","kind":"button","label":"펼치기","effect":"blocked","free_click":true},
            {"ref":"e7","kind":"button","label":"꺼진 단추","effect":"blocked","disabled":true},
            {"ref":"e8","kind":"input","label":"완료","effect":"blocked","toggle":true,"checked":false},
            {"ref":"e9","kind":"button","label":"잠긴 단추","effect":"locked","free_click":true}]""");
        Predicate<String> owned = url -> url.contains("other.example.org");

        assertThat(acts.click(browser(OWNER), unread(), "e1", owned, false).status()).as("보통 실행은 browser_page_act 로 한다").isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(acts.click(browser(OWNER), unread(), "e3", owned, true).status()).isEqualTo(PageClick.Status.HUMAN_ONLY);
        assertThat(acts.click(browser(OWNER), unread(), "e4", owned, true).status()).isEqualTo(PageClick.Status.OWNED_SITE);
        for (String ref : List.of("e7", "e8", "e9")) {
            assertThat(acts.click(browser(OWNER), unread(), ref, owned, true).status()).as("누를 수 있다고 알리지 않은 요소 " + ref).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        }
        for (String ref : List.of("e5", "e6")) {
            assertThat(acts.click(browser(OWNER), unread(), ref, owned, false).status()).as("보통 실행의 " + ref).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        }
        assertThat(service.count("screen.act")).isZero();

        assertThat(acts.click(browser(OWNER), unread(), "e1", owned, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(acts.click(browser(OWNER), unread(), "e2", owned, true).status()).isEqualTo(PageClick.Status.CLICKED);
        assertThat(acts.click(browser(OWNER), unread(), "e5", owned, true).status()).as("누르면 스크립트가 도는 링크").isEqualTo(PageClick.Status.CLICKED);
        assertThat(acts.click(browser(OWNER), unread(), "e6", owned, true).status()).as("양식 안의 펼치기").isEqualTo(PageClick.Status.CLICKED);
        assertThat(service.acts).hasSize(4).allSatisfy(act -> assertThat(act.steps()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo("click");
            assertThat(step.effect()).isEqualTo("write");
        }));
    }


    @Test
    @DisplayName("쓰기일 수 있는 요소, 사람 몫 요소, 내부 주소로 가는 링크는 조작 요청을 보내지 않고 탭도 쥐지 않는다")
    void refusesWriteClicks() {
        show("""
            [{"ref":"e1","kind":"button","effect":"blocked","label":"다음"},
            {"ref":"e2","kind":"button","effect":"blocked","label":"보내기","human_only":true,"reason":"publish","free_click":true},
            {"ref":"e3","kind":"link","effect":"link:test","label":"사내","href":"https://office.internal/","free_click":true},
            {"ref":"e4","kind":"input","effect":"blocked","label":"동의","toggle":true,"checked":false,"free_click":true}]""");

        assertThat(click("e1").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.HUMAN_ONLY);
        assertThat(click("e3").status()).isEqualTo(PageClick.Status.HUMAN_ONLY);
        assertThat(click("e4").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(click("e9").status()).isEqualTo(PageClick.Status.UNKNOWN_ELEMENT);
        assertThat(acts.click(browser(OWNER), PageActScreen.unread("NOPE", List.of()), "e1", url -> false).status()).isEqualTo(PageClick.Status.UNKNOWN_TAB);
        assertThat(service.count("screen.act")).isZero();
        verify(stops, never()).watch(anyLong(), any());

        when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
        assertThatThrownBy(() -> click("e1"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_HUMAN_HELD));
    }


    @Test
    @DisplayName("누르기는 서비스의 답을 누르기 결과로 옮긴다. 대상이 달라졌거나 가려 누르지 못했으면 화면이 바뀐 것이고, 멈춤을 받았으면 사람이 가져감이다")
    void mapsClickReplies() {
        show("[{\"ref\":\"e2\",\"kind\":\"button\",\"effect\":\"expand:test\",\"label\":\"더 보기\",\"free_click\":true}]");

        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.CHANGED));
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_CHANGED);
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED));
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_CHANGED);
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.TAKEN));
        assertThat(click("e2").status()).as("멈춤을 먼저 받아 시작하지 않았다").isEqualTo(PageClick.Status.TAKEN_BEFORE);
        service.acting = act -> new BrowserScreenLink.Done<>(new Acted(act.tabId(), 1, null,
            List.of(new ActedStep("https://mail.example.org/", DOCUMENT, act.steps().getFirst().target()))));
        assertThat(acts.click(browser(OWNER), PageActScreen.unread("T1", List.of(new OwnedSite("example.org", "mail"))), "e2", url -> false).status())
            .as("서비스가 눌렀다고 답해도 직전 주소가 맡는 사이트면 눌렀다고 하지 않는다").isEqualTo(PageClick.Status.PAGE_CHANGED);

        service.actAnswer = new BrowserScreenLink.Refused<>("page_changed", "", "", "");
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_CHANGED);
        service.actAnswer = new BrowserScreenLink.Refused<>("tab_in_use", "", "", "");
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.UNKNOWN_TAB);
        service.actAnswer = new BrowserScreenLink.Refused<>("page_unreachable", "", "", "");
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_UNREACHABLE);
        service.actAnswer = new BrowserScreenLink.Refused<>("page_waiting", "", "", "T1");
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.PAGE_WAITING);
        service.actAnswer = new BrowserScreenLink.Unreachable<>();
        int before = service.acts.size();
        assertThatThrownBy(() -> click("e2")).isInstanceOf(IllegalStateException.class);
        assertThat(service.acts).as("닿지 못한 누르기는 다시 보내지 않는다").hasSize(before + 1);
    }


    @Test
    @DisplayName("누르거나 조작하는 도중 사람이 카드로 넘겨받았으면, 시작하지 않은 것이 확실할 때만 하지 않았다고 끝내고 답을 받지 못했거나 시작했으면 됐을 수 있다고 끝낸다")
    void tellsWhetherTakenActStarted() {
        Map<Function<BrowserScreenLink.Act, BrowserScreenLink.Reply<Acted>>, Boolean> replies = new LinkedHashMap<>();
        replies.put(act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.TAKEN)), true);
        replies.put(act -> new BrowserScreenLink.Refused<>("page_changed", "", "", ""), true);
        replies.put(act -> new BrowserScreenLink.Refused<>("page_waiting", "", "", "T1"), true);
        replies.put(FakeBrowserScreens::allDone, false);
        replies.put(act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED)), false);
        replies.put(act -> new BrowserScreenLink.Refused<>("act_failed", "", "", ""), false);
        replies.put(act -> new BrowserScreenLink.Unreachable<>(), false);

        replies.forEach((reply, before) -> {
            service.acting = act -> {
                kick.get().run();
                return reply.apply(act);
            };
            show("[{\"ref\":\"e2\",\"kind\":\"button\",\"effect\":\"expand:test\",\"label\":\"더 보기\",\"free_click\":true}]");
            assertThat(click("e2").status()).isEqualTo(before ? PageClick.Status.TAKEN_BEFORE : PageClick.Status.TAKEN_OVER);
            show(ELEMENTS);
            assertThat(act(ELEMENTS, List.of(PageStep.click("e2")), false).status()).isEqualTo(before ? PageActStatus.TAKEN_BEFORE : PageActStatus.TAKEN_OVER);
        });
    }


    @Test
    @DisplayName("탭을 쥔 직후 사람이 카드로 넘겨받았으면 누르기 요청을 보내지 않는다")
    void clickStopsWhenTakenOverAfterHolding() {
        show("[{\"ref\":\"e1\",\"kind\":\"link\",\"effect\":\"link:test\",\"label\":\"다음 쪽\",\"href\":\"https://booking.example.com/2\",\"free_click\":true}]");
        when(stops.watch(anyLong(), any())).thenAnswer(call -> {
            when(owners.human(BrowserKeys.browser(OWNER))).thenReturn(true);
            return (BrowserUsageHandle)() -> {
            };
        });

        assertThat(click("e1").status()).isEqualTo(PageClick.Status.TAKEN_BEFORE);
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("승인한 뒤 사람이 스위치를 바꿨으면 그 누르기를 보내지 않는다")
    void refusesChangedToggle() {
        String on = "[{\"ref\":\"e1\",\"kind\":\"button\",\"effect\":\"blocked\",\"label\":\"인맥에게 알리기\",\"toggle\":true,\"checked\":true}]";
        List<PageStep> steps = List.of(PageStep.click("e1"));
        String approved = screen(on, steps);

        show(on.replace("true}", "false}"));
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();
        show(on);
        assertThat(acts.actApproved(browser(OWNER), unread(), approved, steps, false, LOG)).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(service.acts.getFirst().steps().getFirst().target().state()).isEqualTo(true);
    }


    @Test
    @DisplayName("켜고 끄는 요소가 아닌 대상의 승인 값은 그 전과 같아 배포 때 떠 있던 카드도 같은 화면이면 실행된다")
    void identityOfPlainTargetIsUnchanged() {
        PageRead read = PageReadScript.parse(JSON.readTree(read(ELEMENTS)), "booking.example.com");

        assertThat(read.identity("e2")).isEqualTo(List.of("e2", "button", "다음", false));
    }


    @Test
    @DisplayName("주문서 확정은 예전 구매 허락으로 거절하고 확정 전용 경로로 같은 탭과 문서에서만 한 번 보낸다")
    void confirmedPaymentOnly() {
        allowPurchaseTab();
        when(checkoutPages.blocked()).thenReturn(url -> true);
        String elements = """
            [{"ref":"e1","kind":"button","label":"결제 확정","effect":"locked","human_only":true,"reason":"payment"},
            {"ref":"e2","kind":"button","label":"7","effect":"locked","human_only":true,"reason":"secret"},
            {"ref":"e3","kind":"button","label":"가입하기","effect":"locked"}]""";
        show(elements);
        ScreenRead seen = tabs.read(browser(OWNER), PURCHASE_SCOPE, List.of());
        var steps = List.of(PageStep.click("e1"));
        String screen = screen(elements, steps);
        assertThat(acts.act(browser(OWNER), unread(), screen, steps, false, true, URL, LOG, PURCHASE_SCOPE).done()).isZero();
        assertThat(acts.act(browser(OWNER), unread(), screen, steps, false, LOG).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e3", seen.read().screen(List.of("e3")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e2", seen.read().screen(List.of("e2")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e1", "다른 문서", LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e1", screen, LOG, PURCHASE_SCOPE, PAYMENT).done()).isOne();
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.FREE);
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e1", screen, LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(service.acts).singleElement().satisfies(act -> assertThat(act.steps()).extracting(ActStep::effect).containsExactly("payment-confirm"));
    }


    @Test
    @DisplayName("결제 화면에서는 이름이 정확히 맞지 않는 결제 단추도 확정 전용 경로로 누르고, 키패드와 결제 화면 밖 단추는 거절한다")
    void confirmsJudgedButtonOnPaymentScreen() {
        allowPurchaseTab();
        when(checkoutPages.blocked()).thenReturn(url -> true);
        String elements = """
            [{"ref":"e1","kind":"button","label":"동의하고 결제하기","effect":"locked"},
            {"ref":"e2","kind":"button","label":"7","effect":"locked","human_only":true,"reason":"secret"},
            {"ref":"e3","kind":"button","label":"이용 약관","effect":"locked","disabled":true}]""";
        cdp.responses.put("Runtime.evaluate", read(elements).replace("\"title\"", "\"payment_screen\":true,\"title\""));
        ScreenRead seen = tabs.read(browser(OWNER), PURCHASE_SCOPE, List.of());
        assertThat(seen.read().paymentConfirmation("e1")).isTrue();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e2", seen.read().screen(List.of("e2")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e3", seen.read().screen(List.of("e3")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(acts.confirmPayment(browser(OWNER), seen, "e1", seen.read().screen(List.of("e1")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isOne();
        assertThat(service.acts).singleElement().satisfies(act -> assertThat(act.steps()).extracting(ActStep::effect).containsExactly("payment-confirm"));

        // 같은 단추라도 결제 화면이 아니면 확정으로 받지 않는다
        show(elements);
        ScreenRead plain = tabs.read(browser(OWNER), PURCHASE_SCOPE, List.of());
        assertThat(plain.read().paymentConfirmation("e1")).isFalse();
        assertThat(acts.confirmPayment(browser(OWNER), plain, "e1", plain.read().screen(List.of("e1")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isZero();
        assertThat(service.acts).hasSize(1);
    }


    @Test
    @DisplayName("결제 확정은 읽은 화면에서 양식의 식별자와 보낼 주소와 결제 번호를 함께 보내고, 그 번호로 확정 뒤의 요청 확인을 끝낸다")
    void confirmSendsApprovedAddressAndEnds() {
        allowPurchaseTab();
        when(checkoutPages.blocked()).thenReturn(url -> true);
        String form = "{\"ref\":\"e%d\",\"kind\":\"button\",\"label\":\"결제 %d\",\"effect\":\"locked\",\"submits\":{\"form\":\"0123456789abcdef0123456789abcdef\",\"url\":\"%s\",\"method\":\"%s\",\"target\":\"%s\"}}";
        String url = "https://shop.example.org/submit";
        String elements = "[" + String.join(",", form.formatted(1, 1, url, "post", ""), form.formatted(2, 2, url, "get", ""),
            form.formatted(3, 3, url, "post", "_top"), form.formatted(4, 4, "http://shop.example.org/submit", "post", ""),
            form.formatted(5, 5, "https://127.0.0.1/submit", "post", "")) + "]";
        cdp.responses.put("Runtime.evaluate", read(elements).replace("\"title\"", "\"payment_screen\":true,\"title\""));
        ScreenRead seen = tabs.read(browser(OWNER), PURCHASE_SCOPE, List.of());
        var approved = new BrowserScreenLink.Submission(url, "0123456789abcdef0123456789abcdef");
        assertThat(seen.read().elements()).extracting(each -> each.get(PageRead.SUBMITS)).containsExactly(approved, null, null, null, null);
        assertThat(seen.read().modelElements()).noneMatch(each -> each.containsKey(PageRead.SUBMITS));

        assertThat(acts.confirmPayment(browser(OWNER), seen, "e1", seen.read().screen(List.of("e1")), LOG, PURCHASE_SCOPE, PAYMENT).done()).isOne();
        assertThat(service.acts).singleElement().satisfies(act -> {
            assertThat(act.actId()).isEqualTo(PAYMENT.toString());
            assertThat(act.steps()).extracting(ActStep::submit).containsExactly(approved);
        });

        service.refused = 2;
        assertThat(acts.endPayment(browser(OWNER), PAYMENT)).isEqualTo(2);
        assertThat(service.stops).containsExactly(PAYMENT.toString());
    }


    @Test
    @DisplayName("결제 뒤 거절로 확인한 팝업 단추만 넘긴 탭에서 누르고, 같은 화면의 사람 몫과 입력 칸은 건드리지 않는다")
    void dismissesOnlyVerifiedPopupButton() {
        allowPurchaseTab();
        when(checkoutPages.blocked()).thenReturn(url -> true);
        String elements = ELEMENTS.replace("blocked", "locked");
        show(elements);
        var view = PageActScreen.seen(tabs.read(browser(OWNER), PURCHASE_SCOPE, List.of()), List.of());
        assertThat(act(elements, List.of(PageStep.click("e2")), false).done()).isZero();
        assertThat(acts.dismissPaymentPopup(browser(OWNER), view, "e1", LOG, PURCHASE_SCOPE).done()).isZero();
        assertThat(acts.dismissPaymentPopup(browser(OWNER), view, "e3", LOG, PURCHASE_SCOPE).done()).isZero();
        assertThat(acts.dismissPaymentPopup(browser(OWNER), view, "e2", LOG, PURCHASE_SCOPE).done()).isOne();
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.FREE);
        assertThat(acts.dismissPaymentPopup(browser(OWNER), view, "e2", LOG, PURCHASE_SCOPE).done()).isZero();
        assertThat(service.acts).singleElement().satisfies(act -> assertThat(act.steps()).extracting(ActStep::effect).containsExactly("payment-dismiss"));
    }


    @Test
    @DisplayName("예전 구매 허락이 있어도 마지막 사람 몫 단추는 누르지 않는다")
    void neverClickPayment() {
        allowPurchaseTab();
        show(QUANTITY);
        List<PageStep> buy = List.of(PageStep.type("e1", "1"), PageStep.click("e3"));
        PageActResult done = acts.act(browser(OWNER), unread(), screen(QUANTITY, buy), buy, false, true, URL, LOG, PURCHASE_SCOPE);
        assertThat(done).isEqualTo(new PageActResult(PageActStatus.STOPPED, 1, "T1"));
        assertThat(service.acts.getFirst().steps()).extracting(ActStep::action).containsExactly("type");

        service.acts.clear();
        List<PageStep> early = List.of(PageStep.click("e3"), PageStep.click("e2"));
        assertThat(acts.act(browser(OWNER), unread(), screen(QUANTITY, early), early, false, true, URL, LOG, PURCHASE_SCOPE).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("구매 허락이 있어도 작업 기록을 남기지 못하면 아무 단계도 보내지 않는다")
    void purchaseGrantSendsNothingWhenLogFails() {
        allowPurchaseTab();
        show(QUANTITY);
        List<PageStep> buy = List.of(PageStep.type("e1", "1"), PageStep.type("e1", "2"));
        WorkLog first = mock(WorkLog.class);
        when(first.id()).thenReturn(101L);
        when(workLogs.record(any())).thenReturn(first).thenThrow(new IllegalStateException("work log"));

        assertThat(acts.act(browser(OWNER), unread(), screen(QUANTITY, buy), buy, false, true, URL, LOG, PURCHASE_SCOPE))
            .isEqualTo(new PageActResult(PageActStatus.NOT_LOGGED, 0, "T1"));
        assertThat(service.count("screen.act")).isZero();
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("허락한 단계는 그 탭의 주소가 판정 때와 다르면 조작 요청을 보내지 않는다")
    void allowHumanRequiresSameUrl() {
        allowPurchaseTab();
        List<PageStep> steps = List.of(PageStep.click("e2"));
        assertThat(acts.act(browser(OWNER), unread(), screen(ELEMENTS, steps), steps, false, false, URL + "?moved=1", LOG, PURCHASE_SCOPE))
            .isEqualTo(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"));
        assertThat(service.count("screen.act")).isZero();
    }


    @Test
    @DisplayName("보내기 직전에 구매 탭 허락이 끝났으면 조작 요청을 보내지 않는다")
    void purchaseGrantRequiresLiveHandoffForThatTab() {
        allowPurchaseTab();
        List<PageStep> steps = List.of(PageStep.click("e2"));
        String screen = screen(ELEMENTS, steps);
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.FREE);

        assertThat(acts.act(browser(OWNER), unread(), screen, steps, false, false, URL, LOG, PURCHASE_SCOPE).status()).isEqualTo(PageActStatus.UNKNOWN_TAB);
        assertThat(service.count("screen.act")).isZero();
        assertThat(logged).isEmpty();
    }


    @Test
    @DisplayName("새 주문서 준비는 보호된 탭과 주소가 바뀐 탭을 건드리지 않고, 검증한 주문서 링크의 목적지로 가는 단계만 보낸다")
    void preparationGoesOnlyFromTheExpectedFreeTab() {
        String checkout = "https://checkout.example.com/";
        String elements = """
            [{"ref":"e1","kind":"link","effect":"link:test","label":"주문서 열기","href":"https://checkout.example.com/sheet","free_click":true},
            {"ref":"e2","kind":"link","effect":"link:test","label":"다른 곳","href":"https://elsewhere.example.com/","free_click":true}]""";
        show(elements);
        List<PageStep> steps = List.of(PageStep.click("e1"));
        String screen = screen(elements, steps);
        when(keptTabs.keptTabs(OWNER, NOW, null)).thenReturn(Set.of("T1"));
        assertThat(acts.prepareCheckout(browser(OWNER), unread(), screen, steps, false, URL, List.of(checkout), LOG).status())
            .isEqualTo(PageActStatus.UNKNOWN_TAB);

        when(keptTabs.keptTabs(OWNER, NOW, null)).thenReturn(Set.of());
        assertThat(acts.prepareCheckout(browser(OWNER), unread(), screen, steps, false, URL + "?moved=1", List.of(checkout), LOG).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);
        List<PageStep> other = List.of(PageStep.click("e2"));
        assertThat(acts.prepareCheckout(browser(OWNER), unread(), screen(elements, other), other, false, URL, List.of(checkout), LOG).status())
            .isEqualTo(PageActStatus.SCREEN_CHANGED);
        assertThat(service.count("screen.act")).isZero();

        assertThat(acts.prepareCheckout(browser(OWNER), unread(), screen, steps, false, URL, List.of(checkout), LOG))
            .isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(service.acts.getFirst().steps()).containsExactly(
            new ActStep("goto", new ActTarget("e1", "link", "주문서 열기", false, "", null), null, null, checkout + "sheet", true, false, "checkout:test"));
    }


    @Test
    @DisplayName("구매 탭에서 조작을 시작한 뒤 실패하면 클릭 전에 화면이 바뀐 경우와 구분한다")
    void distinguishesUncertainPurchaseFromScreenChange() {
        String elements = """
            [{"ref":"e1","kind":"button","label":"결제하기","effect":"blocked","delegatable":true}]""";
        show(elements);
        var view = PageActScreen.seen(tabs.read(browser(OWNER), null, List.of()), List.of());
        var steps = List.of(PageStep.click("e1"));
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.CHANGED));
        assertThat(acts.assigned(browser(OWNER), view, screen(elements, steps), steps, LOG, NOW).status()).isEqualTo(PageActStatus.SCREEN_CHANGED);
        service.acting = act -> new BrowserScreenLink.Done<>(FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.FAILED));
        assertThat(acts.assigned(browser(OWNER), view, screen(elements, steps), steps, LOG, NOW).status()).isEqualTo(PageActStatus.STOPPED);
        verify(workLogResults).settle(102L, WorkLogResult.UNKNOWN);
    }


    @Test
    @DisplayName("상품 옵션과 구매 단추는 조작할 수 있고 판매처가 지정한 주문서 링크는 구매 전용 조작으로 연다")
    void opensOrderInAttendedChat() {
        // 읽기 식은 구매하기, 바로구매 같은 이름으로 사람 몫을 정하지 않는다(사용자 결정 2026-12-15)
        String elements = """
            [{"ref":"e1","kind":"button","label":"구매하기","effect":"blocked","delegatable":true},
             {"ref":"e2","kind":"link","label":"바로구매","href":"https://booking.example.com/checkout","effect":"blocked","delegatable":true},
             {"ref":"e4","kind":"select","label":"색상","options":["라벤더"],"effect":"option:test","delegatable":true},
             {"ref":"e5","kind":"input","input_type":"number","label":"수량","effect":"quantity:test","delegatable":true}]""";
        show(elements);
        ScreenRead seen = tabs.read(browser(OWNER), null, List.of());
        var view = PageActScreen.seen(seen, List.of());
        assertThat(seen.read().modelElements().get(1)).doesNotContainKeys("free_click", "effect", "href", "human_only");
        for (var step : List.of(PageStep.select("e4", "라벤더"), PageStep.type("e5", "2"))) {
            var steps = List.of(step);
            assertThat(acts.act(browser(OWNER), view, screen(elements, steps), steps, false, LOG).done()).as("결제 화면이 아니면 옵션과 수량을 바꾼다").isOne();
            assertThat(acts.shop(browser(OWNER), view, screen(elements, steps), steps, LOG).done()).isOne();
        }
        var buy = List.of(PageStep.click("e1"));
        assertThat(acts.act(browser(OWNER), view, screen(elements, buy), buy, false, LOG).done()).isOne();
        assertThat(acts.shop(browser(OWNER), view, screen(elements, buy), buy, LOG).done()).isOne();
        when(checkoutPages.blocked()).thenReturn("https://booking.example.com/checkout"::equals);
        var link = List.of(PageStep.click("e2"));
        assertThat(acts.act(browser(OWNER), view, screen(elements, link), link, false, LOG).done()).as("판매처가 지정한 주문서 링크").isZero();
        assertThat(acts.actApproved(browser(OWNER), view, screen(elements, link), link, false, LOG).done()).isZero();
        assertThat(acts.shop(browser(OWNER), view, screen(elements, link), link, LOG).done()).isOne();
        assertThat(service.acts).extracting(act -> act.steps().getFirst().action())
            .containsExactly("select", "select", "type", "type", "click", "click", "click");
    }


    @Test
    @DisplayName("결제 화면에서는 일반 도구가 옵션과 수량을 바꾸지 않는다")
    void keepsOptionsOnPaymentScreen() {
        String elements = """
            [{"ref":"e4","kind":"select","label":"색상","options":["라벤더"],"effect":"option:test"},
             {"ref":"e5","kind":"input","input_type":"number","label":"수량","effect":"quantity:test"}]""";
        cdp.responses.put("Runtime.evaluate", read(elements).replace("\"title\"", "\"payment_screen\":true,\"title\""));
        var view = PageActScreen.seen(tabs.read(browser(OWNER), null, List.of()), List.of());
        assertThat(view.seen().read().paymentScreen()).isTrue();
        for (var step : List.of(PageStep.select("e4", "라벤더"), PageStep.type("e5", "2"))) {
            var steps = List.of(step);
            assertThat(acts.act(browser(OWNER), view, screen(elements, steps), steps, false, LOG).done()).isZero();
        }
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("일반 도구와 승인 카드는 글과 설정을 저장하지만 같은 화면이 주문서로 등록되면 모든 단계가 막힌다")
    void writesOutsideCheckout() {
        String form = """
            [{"ref":"e1","kind":"input","input_type":"text","label":"제목","effect":"blocked"},
             {"ref":"e2","kind":"editor","label":"본문","effect":"blocked"},
             {"ref":"e3","kind":"select","label":"분류","options":["소식"],"effect":"option:form"},
             {"ref":"e4","kind":"input","input_type":"number","label":"표시 개수","effect":"quantity:form"},
             {"ref":"e5","kind":"input","input_type":"checkbox","label":"공개","toggle":true,"checked":false,"effect":"blocked"},
             {"ref":"e6","kind":"button","label":"저장","effect":"blocked"}]""";
        show(form);
        var steps = List.of(PageStep.type("e1", "공지"), PageStep.type("e2", "내용"), PageStep.select("e3", "소식"),
            PageStep.type("e4", "2"), PageStep.click("e5"), PageStep.click("e6"));
        var view = PageActScreen.seen(tabs.read(browser(OWNER), null, List.of()), List.of());
        for (var step : List.of(steps.get(2), steps.get(3))) {
            var single = List.of(step);
            assertThat(acts.shop(browser(OWNER), view, screen(form, single), single, LOG).done()).as("상품 화면이 아닌 일반 양식").isZero();
        }
        assertThat(acts.act(browser(OWNER), unread(), screen(form, steps), steps, false, LOG).done()).isEqualTo(steps.size());
        assertThat(act(form, steps, false).done()).isEqualTo(steps.size());
        assertThat(service.acts.getFirst().steps()).extracting(ActStep::effect).containsOnly("write");
        assertThat(service.acts.getLast().steps()).extracting(ActStep::effect).containsOnly("approved");
        when(checkoutPages.blocked()).thenReturn(url -> url.startsWith(URL));
        for (var step : steps) {
            var single = List.of(step);
            assertThat(acts.act(browser(OWNER), unread(), screen(form, single), single, false, LOG).done()).isZero();
            assertThat(act(form, single, false).done()).isZero();
        }
        assertThat(service.acts).hasSize(2);
    }


    @Test
    @DisplayName("일반 도구는 저장용 링크를 직접 누르고 읽기 전용 링크만 주소로 이동한다")
    void clicksActionLinksAndNavigatesReadOnlyLinks() {
        // 스크립트 링크는 읽기 식이 실행할 코드를 주소로 내보내지 않는다.
        String form = """
            [{"ref":"e1","kind":"link","label":"저장","href":"https://booking.example.com/apply#","effect":"blocked"},
             {"ref":"e2","kind":"link","label":"글쓰기","effect":"blocked"},
             {"ref":"e3","kind":"link","label":"삭제","href":"https://booking.example.com/list","free_click":true,"effect":"blocked"},
             {"ref":"e4","kind":"link","label":"목록","href":"https://booking.example.com/list","free_click":true,"effect":"link:read"}]""";
        show(form);
        assertThat(click("e2").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(click("e3").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        var steps = List.of(PageStep.click("e1"), PageStep.click("e2"), PageStep.click("e3"), PageStep.click("e4"));
        assertThat(acts.act(browser(OWNER), unread(), screen(form, steps), steps, false, LOG).done()).isEqualTo(steps.size());
        var sent = service.acts.getFirst().steps();
        assertThat(sent).extracting(ActStep::action).containsExactly("click", "click", "click", "goto");
        assertThat(sent).extracting(ActStep::effect).containsExactly("write", "write", "write", "link:read");
    }


    @Test
    @DisplayName("주문서 모양의 내역 링크로 이동할 수 있고 읽기 클릭으로 쓰기 단추를 누르지는 않는다")
    void allowsCheckoutHistoryLinkAndRefusesReadOnlyWrites() {
        String history = "http://shop.example.com/checkout/history";
        String form = """
            [{"ref":"e1","kind":"button","label":"저장","free_click":true,"effect":"blocked"},
             {"ref":"e2","kind":"link","label":"내역","free_click":true,"effect":"link:read","href":"%s"}]""".formatted(history);
        show(form);

        assertThat(click("e1").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        var steps = List.of(PageStep.click("e2"));
        assertThat(acts.act(browser(OWNER), unread(), screen(form, steps), steps, false, LOG).done()).isOne();
        assertThat(service.acts).singleElement().satisfies(act -> assertThat(act.steps()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo("goto");
            assertThat(step.href()).isEqualTo(history);
        }));
    }


    @Test
    @DisplayName("비밀 칸이 생긴 양식은 일반 도구와 승인 카드 모두 쓰지 못한다")
    void cardCannotUnlockSensitivePage() {
        var steps = List.of(PageStep.type("e1", "이름"));
        String locked = ELEMENTS.replace("blocked", "locked");
        show(locked);
        assertThat(acts.act(browser(OWNER), unread(), screen(locked, steps), steps, false, LOG).done()).isZero();
        assertThat(act(locked, steps, false).done()).isZero();
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("판매처가 주문서로 지정한 평범한 주소에서는 승인한 카드와 읽기용 단추도 거절한다")
    void blocksConfiguredCheckoutPage() {
        when(checkoutPages.blocked()).thenReturn(url -> url.startsWith(URL));
        String elements = """
            [{"ref":"e1","kind":"button","effect":"expand:test","label":"더 보기","free_click":true}]""";
        show(elements);
        assertThat(act(elements, List.of(PageStep.click("e1")), false).done()).isZero();
        assertThat(click("e1").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("평범한 주소의 주문서 링크는 구매 허락이 확인한 이동으로만 열 수 있다")
    void onlyPreparedLinkCanOpenConfiguredCheckoutPage() {
        String page = "https://booking.example.com/cart/step2";
        when(checkoutPages.blocked()).thenReturn(url -> url.startsWith(page));
        String elements = """
            [{"ref":"e1","kind":"link","effect":"link:test","label":"계속","href":"https://booking.example.com/cart/step2","free_click":true}]""";
        show(elements);
        var steps = List.of(PageStep.click("e1"));
        assertThat(act(elements, steps, false).done()).isZero();
        assertThat(click("e1").status()).isEqualTo(PageClick.Status.WRITE_REQUIRED);
        assertThat(service.acts).isEmpty();
        assertThat(acts.prepareCheckout(browser(OWNER), unread(), screen(elements, steps), steps, false, URL, List.of(page), LOG).done()).isOne();
        assertThat(service.acts.getFirst().steps().getFirst().effect()).isEqualTo("checkout:test");
    }


    @Test
    @DisplayName("판매처의 주문서 주소를 확인할 수 없으면 승인 카드로도 조작하지 않고, 결제 화면이 아니라 지금 확인하지 못했다고 알린다")
    void unavailableCheckoutCatalogStopsCard() {
        when(checkoutPages.blocked()).thenThrow(new IllegalStateException("unavailable"));
        PageActResult result = act(ELEMENTS, List.of(PageStep.type("e1", "이름")), false);
        assertThat(result.done()).isZero();
        assertThat(result.block()).isEqualTo(PageActBlock.CHECKOUT_UNCHECKED);
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("파일 올리기는 화면 판정과 작업 기록을 마친 뒤 사본을 보내고 파일 번호만 담은 쓰기 조작 하나로 한다. 작업 기록에는 개수만 있고 파일 이름이 없다")
    void uploadsFilesAfterChecks() {
        UploadFile file = UploadFile.of("모임 안내.pdf", "application/pdf", new byte[] {1, 2, 3});
        List<PageStep> steps = List.of(PageStep.upload("e2", List.of(file)));

        PageActResult result = acts.act(browser(OWNER), unread(), screen(ELEMENTS, steps), steps, false, LOG);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.DONE, 1, "T1"));
        assertThat(files.copies()).containsExactly(file);
        assertThat(service.acts).singleElement().satisfies(act -> assertThat(act.steps()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo("upload");
            assertThat(step.effect()).isEqualTo("write");
            assertThat(step.files()).containsExactly(file);
        }));
        assertThat(logged).singleElement().satisfies(entry -> {
            assertThat(entry.summary()).isEqualTo("booking.example.com에서 파일을 올렸다");
            assertThat(entry.toString()).contains("upload").doesNotContain("모임 안내");
        });
    }


    @Test
    @DisplayName("승인 카드, 주문서로 지정한 주소, 비밀 칸이 있는 화면에서는 파일 사본도 보내지 않는다")
    void refusesUploadBeforeSendingCopies() {
        List<PageStep> steps = List.of(PageStep.upload("e2", List.of(UploadFile.of("a.pdf", "application/pdf", new byte[] {1}))));

        assertThat(act(ELEMENTS, steps, false).done()).as("승인 카드").isZero();
        when(checkoutPages.blocked()).thenReturn(url -> url.startsWith(URL));
        assertThat(acts.act(browser(OWNER), unread(), screen(ELEMENTS, steps), steps, false, LOG).done()).as("주문서 주소").isZero();
        when(checkoutPages.blocked()).thenReturn(url -> false);
        String locked = ELEMENTS.replace("blocked", "locked");
        show(locked);
        assertThat(acts.act(browser(OWNER), unread(), screen(locked, steps), steps, false, LOG).done()).as("비밀 칸").isZero();

        assertThat(files.copies()).isEmpty();
        assertThat(service.acts).isEmpty();
    }


    @Test
    @DisplayName("사본을 보내지 못하면 화면을 만지지 않고 보내지 못했다고 답하며 작업 기록을 실패로 채운다")
    void stopsWhenCopyIsNotSent() {
        files.breakCopies();
        List<PageStep> steps = List.of(PageStep.upload("e2", List.of(UploadFile.of("a.pdf", "application/pdf", new byte[] {1}))));

        PageActResult result = acts.act(browser(OWNER), unread(), screen(ELEMENTS, steps), steps, false, LOG);

        assertThat(result).isEqualTo(new PageActResult(PageActStatus.FILE_NOT_SENT, 0, "T1"));
        assertThat(service.acts).isEmpty();
        verify(workLogResults).settle(101L, WorkLogResult.FAILED);
    }


    @ParameterizedTest
    @CsvSource({"ACCEPT,FILE_TYPE_REFUSED,FAILED", "MULTIPLE,FILE_COUNT_REFUSED,FAILED", "NO_CHOOSER,NO_FILE_CHOOSER,UNKNOWN"})
    @DisplayName("화면이 파일을 받지 않으면 까닭마다 다른 상태로 답한다. 누른 뒤 창이 열리지 않은 것만 결과를 모르는 것으로 남긴다")
    void tellsWhyFileWasRefused(FileRefusal refusal, PageActStatus status, WorkLogResult recorded) {
        service.acting = act -> {
            Acted stopped = FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.REFUSED);
            return new BrowserScreenLink.Done<>(new Acted(stopped.tabId(), 0, stopped.stopped(), stopped.steps(), null, PageDialogs.NONE, null, refusal));
        };
        List<PageStep> steps = List.of(PageStep.upload("e2", List.of(UploadFile.of("a.pdf", "application/pdf", new byte[] {1}))));

        PageActResult result = acts.act(browser(OWNER), unread(), screen(ELEMENTS, steps), steps, false, LOG);

        assertThat(result.status()).isEqualTo(status);
        assertThat(result.done()).isZero();
        verify(workLogResults).settle(101L, recorded);
    }


    /** 넘기기 카드가 탭을 지키고, 비서가 결제 화면을 떠난 범위의 일반 조작에만 풀린다. */
    private void leavePaymentTab() {
        when(keptTabs.keptTabs(eq(OWNER), eq(NOW), any())).thenAnswer(call -> PURCHASE_SCOPE.forActs().equals(call.getArgument(2)) ? Set.of() : Set.of("T1"));
    }


    private void allowPurchaseTab() {
        when(keptTabs.protection(OWNER, "T1", NOW, PURCHASE_SCOPE)).thenReturn(BrowserTabProtection.PURCHASE);
    }


    /** 그 요소 목록의 화면에서 승인한 단계를 지금 화면에서 한다. 읽은 것이 없는 길이라 조작이 한 번 읽는다. */
    private PageActResult act(String approvedElements, List<PageStep> steps, boolean stop) {
        return acts.actApproved(browser(OWNER), unread(), screen(approvedElements, steps), steps, stop, LOG);
    }


    private PageClick click(String ref) {
        return acts.click(browser(OWNER), unread(), ref, url -> false);
    }


    private static PageActScreen unread() {
        return PageActScreen.unread("T1", List.of());
    }


    /** 지금 화면이 그 요소 목록을 보이게 한다. */
    private void show(String elements) {
        cdp.responses.put("Runtime.evaluate", read(elements));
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
