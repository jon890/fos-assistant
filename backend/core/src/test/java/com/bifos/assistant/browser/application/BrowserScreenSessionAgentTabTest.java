package com.bifos.assistant.browser.application;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static com.bifos.assistant.browser.application.RecordingScreenSink.await;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 화면이 브라우저의 주인과 Control Plane 이 쥔 탭으로 사람 입력을 막는지 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의
 * 「원격 화면의 입력」 과 「PR1 의 화면 호환」 이다.
 */
class BrowserScreenSessionAgentTabTest {

    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final Long BROWSER_ID = 7L;
    private static final Duration FAST = Duration.ofMillis(20);
    private static final Duration SLOW = Duration.ofHours(1);

    private FakeCdp cdp;
    private BrowserAgentTabs agentTabs;
    private RecordingScreenSink sink;
    private ScheduledExecutorService scheduler;
    private BrowserOwnership owners;
    /** 사람 입력이 가는 주인이 기본이다. 아무도 쓰지 않을 때의 보기 전용은 따로 본다. */
    private final AtomicReference<BrowserOwner> owner = new AtomicReference<>(BrowserOwner.HUMAN);


    @BeforeEach
    void setUp() {
        cdp = new FakeCdp();
        cdp.pages.add(new CdpTarget("T1", "첫 탭", "https://example.com/"));
        agentTabs = new BrowserAgentTabs(cdp, Clock.systemUTC());
        sink = new RecordingScreenSink();
        scheduler = Executors.newSingleThreadScheduledExecutor();
        owners = mock(BrowserOwnership.class);
        when(owners.owner(anyLong())).thenAnswer(call -> owner.get());
        when(owners.refreshed(anyLong())).thenAnswer(call -> owner.get());
        when(owners.view(anyLong())).thenAnswer(call -> new BrowserOwnerView(owner.get(),
            owner.get() == BrowserOwner.HUMAN ? BrowserOwnerView.TAKEN : null, null, 0));
        when(owners.holder(anyLong())).thenReturn(Optional.empty());
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        scheduler.shutdownNow();
        assertThat(scheduler.awaitTermination(2, TimeUnit.SECONDS)).isTrue();
    }


    @Test
    @DisplayName("Control Plane 이 쥔 탭에는 누르기, 휠, 스크롤, 키, 글자, 주소, 뒤로, 새로 고침, 확인 창 입력을 보내지 않고 탭 선택도 무시한다")
    void dropsInputsOnAgentTab() {
        cdp.pages.add(new CdpTarget("T2", "사람", "https://example.com/b"));
        BrowserUsageHandle relay = agentTabs.hold(BROWSER_ID, "T1");
        BrowserScreenSession session = open(SLOW, null);
        cdp.frame("T1", 400, 800, 1);
        int before = cdp.sent.size();

        session.input(new BrowserScreenInput(Kind.MOUSE, "down", 0.5, 0.5, 0, null, null, null, null, 0, 0));
        session.input(new BrowserScreenInput(Kind.WHEEL, null, 0.5, 0.5, -300, null, null, null, null, 0, 0));
        session.input(new BrowserScreenInput(Kind.SCROLL, "top", 0, 0, 0, null, null, null, null, 0, 0));
        session.input(input(Kind.KEY, "Enter", null, null, null));
        session.input(input(Kind.TEXT, null, "비밀", null, null));
        session.input(input(Kind.NAVIGATE, null, null, "https://example.com/x", null));
        session.input(input(Kind.BACK, null, null, null, null));
        session.input(input(Kind.RELOAD, null, null, null, null));
        session.input(new BrowserScreenInput(Kind.DIALOG, "accept", 0, 0, 0, null, null, null, null, 0, 0));

        assertThat(cdp.sent.subList(before, cdp.sent.size())).isEmpty();
        session.input(input(Kind.TAB, null, null, null, "T2"));
        assertThat(cdp.attached).containsExactly("T1");
        relay.close();
    }


    @Test
    @DisplayName("사람이 쥐었으면 사람 탭은 Control Plane 이 다른 탭을 쥔 동안에도 조작된다")
    void humanTabStillWorks() {
        BrowserUsageHandle relay = agentTabs.hold(BROWSER_ID, "AGENT");
        BrowserScreenSession session = open(SLOW, null);

        session.input(input(Kind.TEXT, null, "글자", null, null));
        session.input(input(Kind.RELOAD, null, null, null, null));

        assertThat(cdp.methods()).contains("Input.insertText", "Page.reload");
        relay.close();
    }


    @Test
    @DisplayName("주인이 비서면 비서가 쓰지 않는 사람 탭에도 누르기, 글자, 주소, 새로 고침이 가지 않고 탭 고르기도 무시한다")
    void dropsInputsOnEveryTabWhileAgentOwns() {
        cdp.pages.add(new CdpTarget("T2", "사람", "https://example.com/b"));
        owner.set(BrowserOwner.AGENT);
        BrowserScreenSession session = open(SLOW, null);
        cdp.frame("T1", 400, 800, 1);
        int before = cdp.sent.size();

        session.input(new BrowserScreenInput(Kind.MOUSE, "down", 0.5, 0.5, 0, null, null, null, null, 0, 0));
        session.input(input(Kind.TEXT, null, "비밀", null, null));
        session.input(input(Kind.NAVIGATE, null, null, "https://example.com/x", null));
        session.input(input(Kind.RELOAD, null, null, null, null));
        session.input(new BrowserScreenInput(Kind.DIALOG, "accept", 0, 0, 0, null, null, null, null, 0, 0));

        assertThat(cdp.sent.subList(before, cdp.sent.size())).isEmpty();
        session.input(input(Kind.TAB, null, null, null, "T2"));
        session.input(input(Kind.TEXT, null, "글자", null, null));
        assertThat(cdp.attached).containsExactly("T1");
        assertThat(cdp.methods()).doesNotContain("Input.insertText");
    }


    @Test
    @DisplayName("승인한 실행이 도는 동안도 입력이 가지 않고, 사람이 쥐면 간다")
    void dropsInputsWhileApprovedAndSendsWhenHuman() {
        owner.set(BrowserOwner.APPROVED);
        BrowserScreenSession session = open(SLOW, null);

        session.input(input(Kind.TEXT, null, "글자", null, null));
        assertThat(cdp.methods()).doesNotContain("Input.insertText");

        owner.set(BrowserOwner.HUMAN);
        session.input(input(Kind.TEXT, null, "글자", null, null));
        assertThat(cdp.methods()).contains("Input.insertText");
    }


    @Test
    @DisplayName("tabs 의 agent 는 주인이 비서면 모든 탭에 참이고, 주인이 바뀌면 목록을 다시 보내 거짓이 된다")
    void reportsAgentFlagFromOwner() throws InterruptedException {
        cdp.pages.add(new CdpTarget("T2", "사람", "https://example.com/b"));
        owner.set(BrowserOwner.AGENT);
        open(FAST, null);
        assertThat(agentFlags(sink.data("tabs").get(0))).containsExactly(true, true);

        owner.set(BrowserOwner.NONE);
        await(() -> sink.data("tabs").size() >= 2);

        assertThat(agentFlags(sink.data("tabs").get(1))).containsExactly(false, false);
    }


    @Test
    @DisplayName("hold 사건은 처음 붙을 때 보내고 주인이 바뀔 때만 다시 보낸다. human 은 사람 차지, approved 는 승인한 실행이다")
    void sendsHoldOnStartAndOnChange() throws InterruptedException {
        owner.set(BrowserOwner.APPROVED);
        open(FAST, null);
        assertThat(sink.data("hold")).containsExactly(Map.of("human", false, "approved", true));

        owner.set(BrowserOwner.HUMAN);
        await(() -> sink.data("hold").size() >= 2);
        Thread.sleep(100);

        assertThat(sink.data("hold")).containsExactly(Map.of("human", false, "approved", true), Map.of("human", true, "approved", false));
    }


    @Test
    @DisplayName("플러그인이 새 창을 열면 사람의 원격 화면도 그 창을 보여 준다")
    void followsAgentTab() throws InterruptedException {
        open(FAST, null);

        agentTabs.created(BROWSER_ID, "AGENT");
        cdp.pages.add(new CdpTarget("AGENT", "에이전트", "https://example.com/a"));
        await(() -> sink.data("tabs").size() >= 2);

        assertThat(cdp.attached).containsExactly("T1", "AGENT");
        assertThat(cdp.activated).contains("AGENT");
    }


    @Test
    @DisplayName("사람 탭의 팝업과 에이전트 탭을 보는 중 생긴 새 탭은 지금처럼 따라간다")
    void followsHumanPopupAndAgentTabs() throws InterruptedException {
        BrowserUsageHandle relay = agentTabs.hold(BROWSER_ID, "OTHER");
        open(FAST, null);
        cdp.pages.add(new CdpTarget("POPUP", "로그인", "https://example.com/popup"));
        await(() -> cdp.attached.contains("POPUP"));
        relay.close();

        BrowserUsageHandle watched = agentTabs.hold(BROWSER_ID, "POPUP");
        agentTabs.created(BROWSER_ID, "NEXT");
        cdp.pages.add(new CdpTarget("NEXT", "주문서", "https://example.com/order"));
        await(() -> cdp.attached.contains("NEXT"));
        watched.close();
    }


    @Test
    @DisplayName("시작 주소를 주고 열 때 주인이 비서면 주소로 가지 않고 첫 탭에 붙기만 한다")
    void ignoresStartUrlWhileAgentOwns() {
        owner.set(BrowserOwner.AGENT);

        open(SLOW, "https://example.com/login");

        assertThat(cdp.attached).containsExactly("T1");
        assertThat(cdp.sent("Page.navigate")).isEmpty();
    }


    @Test
    @DisplayName("시작 주소를 주고 열 때 사람이 쥐었으면 첫 탭에서 그 주소로 간다")
    void opensStartUrlWhenHumanOwns() {
        open(SLOW, "https://example.com/login");

        assertThat(cdp.attached).containsExactly("T1");
        assertThat(cdp.sent("Page.navigate")).extracting(FakeCdp.Sent::targetId).containsExactly("T1");
    }


    @Test
    @DisplayName("아무도 쓰지 않으면 보기 전용이라 시작 주소로 가지 않고 누르기, 글자, 주소, 새로 고침이 가지 않으며 탭 고르기도 무시한다")
    void viewOnlyWhenNobodyOwns() {
        cdp.pages.add(new CdpTarget("T2", "사람", "https://example.com/b"));
        owner.set(BrowserOwner.NONE);
        BrowserScreenSession session = open(SLOW, "https://example.com/login");
        cdp.frame("T1", 400, 800, 1);
        int before = cdp.sent.size();

        session.input(new BrowserScreenInput(Kind.MOUSE, "down", 0.5, 0.5, 0, null, null, null, null, 0, 0));
        session.input(input(Kind.TEXT, null, "글자", null, null));
        session.input(input(Kind.NAVIGATE, null, null, "https://example.com/x", null));
        session.input(input(Kind.RELOAD, null, null, null, null));

        assertThat(cdp.sent("Page.navigate")).isEmpty();
        assertThat(cdp.sent.subList(before, cdp.sent.size())).isEmpty();
        session.input(input(Kind.TAB, null, null, null, "T2"));
        assertThat(cdp.attached).containsExactly("T1");
    }


    private long refreshes() {
        return mockingDetails(owners).getInvocations().stream().filter(call -> call.getMethod().getName().equals("refreshed")).count();
    }


    @Test
    @DisplayName("owner 사건은 처음 붙을 때 보내고 주인이 바뀔 때만 다시 보낸다")
    void sendsOwnerOnStartAndOnChange() throws InterruptedException {
        owner.set(BrowserOwner.NONE);
        open(FAST, null);
        assertThat(sink.data("owner")).containsExactly(BrowserOwnerView.NOBODY);

        owner.set(BrowserOwner.HUMAN);
        await(() -> sink.data("owner").size() >= 2);
        // 탭 확인이 두 번 더 돈 뒤에도 같은 주인이면 다시 보내지 않는다. 시간 대신 판정을 다시 읽은 횟수로 기다린다
        long checks = refreshes();
        await(() -> refreshes() >= checks + 2);

        assertThat(sink.data("owner")).containsExactly(BrowserOwnerView.NOBODY,
            new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.TAKEN, null, 0));
    }


    @Test
    @DisplayName("로그인 카드처럼 주인이 사람이어도 Control Plane 이 값을 넣으려고 첫 탭을 쥐었으면 시작 주소로 가지 않고 붙기만 한다")
    void keepsControlPlaneTabOnStartUrl() {
        owner.set(BrowserOwner.HUMAN);
        BrowserUsageHandle fill = agentTabs.hold(BROWSER_ID, "T1");

        open(SLOW, "https://example.com/login");

        assertThat(cdp.attached).containsExactly("T1");
        assertThat(cdp.sent("Page.navigate")).isEmpty();
        fill.close();
    }


    @Test
    @DisplayName("쥔 탭에는 화면 크기 덮어쓰기를 보내지 않고, 놓이면 기억한 크기를 보낸다")
    void withholdsResizeOnAgentTab() throws InterruptedException {
        BrowserUsageHandle relay = agentTabs.hold(BROWSER_ID, "T1");
        BrowserScreenSession session = open(FAST, null);

        session.input(new BrowserScreenInput(Kind.RESIZE, null, 0, 0, 0, null, null, null, null, 390, 844));
        Thread.sleep(300);
        assertThat(cdp.sent("Emulation.setDeviceMetricsOverride")).isEmpty();

        relay.close();
        await(() -> !cdp.sent("Emulation.setDeviceMetricsOverride").isEmpty());
        assertThat(cdp.sent("Emulation.setDeviceMetricsOverride").get(0).params()).containsEntry("width", 390);
    }


    @Test
    @DisplayName("사람 화면 크기를 보낸 탭을 에이전트가 쥐면 지우지 않고 플러그인 탭과 같은 FHD 크기로 바꾼다")
    void switchesToAgentMetricsWhenAgentHoldsTab() throws InterruptedException {
        BrowserScreenSession session = open(FAST, null);
        session.input(new BrowserScreenInput(Kind.RESIZE, null, 0, 0, 0, null, null, null, null, 390, 844));
        await(() -> !cdp.sent("Emulation.setDeviceMetricsOverride").isEmpty());

        BrowserUsageHandle relay = agentTabs.hold(BROWSER_ID, "T1");
        await(() -> cdp.sent("Emulation.setDeviceMetricsOverride").size() == 2);
        FakeCdp.Sent held = cdp.sent("Emulation.setDeviceMetricsOverride").get(1);
        assertThat(held.targetId()).isEqualTo("T1");
        // 플러그인이 건 크기보다 늦게 와도 같은 값이라 배치가 바뀌지 않는다
        assertThat(held.params())
            .containsEntry("width", 1920)
            .containsEntry("height", 1080)
            .containsEntry("deviceScaleFactor", 1)
            .containsEntry("mobile", false);
        assertThat(cdp.sent("Emulation.clearDeviceMetricsOverride")).isEmpty();
        relay.close();
    }


    private BrowserScreenSession open(Duration tabInterval, String url) {
        BrowserScreenSession session = new BrowserScreenSession(
            BROWSER_ID, 201L, CDP, cdp, cdp, FakeBrowserScreens.relayOnly(cdp, cdp), new BrowserUsage().open(BROWSER_ID), sink, agentTabs, scheduler, closed -> {
            }, new BrowserScreenHold(owners, 201L));
        session.start(url, Duration.ofMinutes(30), tabInterval, SLOW);
        return session;
    }


    private static List<Object> agentFlags(Object tabs) {
        return ((List<?>)tabs).stream().map(tab -> ((Map<?, ?>)tab).get("agent")).map(Object.class::cast).toList();
    }


    private static BrowserScreenInput input(Kind kind, String key, String text, String url, String targetId) {
        return new BrowserScreenInput(kind, null, 0, 0, 0, key, text, url, targetId, 0, 0);
    }
}
