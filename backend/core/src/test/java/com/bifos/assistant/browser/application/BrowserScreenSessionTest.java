package com.bifos.assistant.browser.application;

import static org.mockito.ArgumentMatchers.any;
import static com.bifos.assistant.browser.application.RecordingScreenSink.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.UUID;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.port.BrowserScreenWatch;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.FutureTask;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class BrowserScreenSessionTest {
    private static final Target TARGET = new Target(new BrowserRef("test"));
    private static final String URL = "https://example.org/";
    private final FakeRemoteScreen remote = new FakeRemoteScreen();
    private final BrowserAgentTabs tabs = new BrowserAgentTabs();
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private volatile BrowserOwner currentOwner;
    private final BrowserUsage usage = new BrowserUsage();
    private final RecordingScreenSink sink = new RecordingScreenSink();
    private Duration timeout = Duration.ofMinutes(1);
    private final BrowserScreens screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), usage, tabs, owners,
        () -> timeout, Duration.ofMillis(25));


    @AfterEach
    void tearDown() {
        if (sink.gate != null) {
            sink.gate.countDown();
        }
        screens.close();
    }


    private static final UUID CARD = UUID.fromString("0190f5b4-0000-7000-8000-0000000000ab");


    @BeforeEach
    void observeOwner() {
        // 화면이 주인을 갱신하는 동안 대역을 다시 설정하지 않고, 모든 조회가 같은 주인을 보게 한다.
        when(owners.owner(any(BrowserSeat.class))).thenAnswer(ignored -> currentOwner);
        when(owners.refreshed(any(BrowserSeat.class))).thenAnswer(ignored -> currentOwner);
        when(owners.view(any(BrowserSeat.class))).thenAnswer(ignored -> new BrowserOwnerView(currentOwner, null, null, 0));
    }


    private void open() {
        screens.open(1L, new BrowserSeat(2L, 1), CARD, TARGET, sink);
    }


    private void input(Kind kind) {
        screens.input(1L, 2L, CARD, new BrowserScreenInput(kind, "accept", 0, 0, 0, "Enter", "합성", URL, 400, 800));
    }


    @Test
    @DisplayName("카드의 화면을 열고 닫거나 다른 화면으로 바꾸면 알리고, 같은 카드를 다시 열면 닫혔다고 하지 않으며 카드 없는 화면은 알리지 않는다")
    void tellsCardScreens() {
        currentOwner = BrowserOwner.HUMAN;
        UUID card = UUID.randomUUID();
        List<String> told = new CopyOnWriteArrayList<>();
        screens.watch(new BrowserScreenWatch() {
            @Override
            public void opened(Long userId, UUID opened) {
                told.add("열림 " + userId + " " + opened.equals(card));
            }


            @Override
            public void closed(Long userId, UUID closed) {
                told.add("닫힘 " + userId + " " + closed.equals(card));
            }
        });
        screens.open(1L, new BrowserSeat(2L, 1), card, TARGET, sink);
        screens.open(1L, new BrowserSeat(2L, 1), card, TARGET, new RecordingScreenSink());
        assertThat(told).containsExactly("열림 2 true", "열림 2 true");
        assertThat(screens.viewing(2L, card)).isTrue();

        screens.open(1L, new BrowserSeat(2L, 1), null, TARGET, new RecordingScreenSink());
        assertThat(told).last().isEqualTo("닫힘 2 true");
        assertThat(screens.viewing(2L, card)).isFalse();
        screens.close(1L);
        assertThat(told).hasSize(3);

        screens.open(1L, new BrowserSeat(2L, 1), card, TARGET, new RecordingScreenSink());
        screens.close(1L);
        assertThat(told).last().isEqualTo("닫힘 2 true");
    }


    @Test
    @DisplayName("카드의 화면을 여는 알림이 실패하면 탭에 붙지 않고 화면을 닫아 열지 못했다고 답하며, 닫는 알림이 실패하면 화면만 닫는다")
    void opensNoScreenWhenWatchFails() {
        currentOwner = BrowserOwner.HUMAN;
        UUID card = UUID.randomUUID();
        AtomicBoolean failsOpened = new AtomicBoolean(true);
        screens.watch(new BrowserScreenWatch() {
            @Override
            public void opened(Long userId, UUID opened) {
                if (failsOpened.get()) {
                    throw new IllegalStateException("여는 처리 실패");
                }
            }


            @Override
            public void closed(Long userId, UUID closed) {
                throw new IllegalStateException("닫는 처리 실패");
            }
        });

        assertThatThrownBy(() -> screens.open(1L, new BrowserSeat(2L, 1), card, TARGET, sink))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(remote.connected).isNull();
        assertThat(sink.completed).isTrue();
        assertThat(screens.isOpen(1L)).isFalse();
        assertThat(screens.viewing(2L, card)).isFalse();

        failsOpened.set(false);
        screens.open(1L, new BrowserSeat(2L, 1), card, TARGET, new RecordingScreenSink());
        assertThat(screens.viewing(2L, card)).isTrue();
        screens.close(1L);
        assertThat(screens.isOpen(1L)).isFalse();
    }


    @ParameterizedTest
    @EnumSource(value = BrowserOwner.class, names = {"NONE", "AGENT", "APPROVED"})
    @DisplayName("주인이 사람이 아니면 시작 주소와 조작은 보내지 않고 크기만 보낸다")
    void allowsOnlyResize(BrowserOwner owner) {
        currentOwner = owner;
        open();
        for (Kind kind : Kind.values()) {
            input(kind);
        }
        assertThat(remote.messages("input")).hasSize(1);
        assertThat(remote.inputs("resize")).hasSize(1);
        verify(owners, never()).humanInput(new BrowserSeat(2L, 1));
    }


    @Test
    @DisplayName("로그인 카드 만료 중에는 크기만 받고, 만료 뒤의 사람 입력은 활동 기록까지 마치고 자리를 놓는다")
    void excludesCardExpiryDuringInput() {
        currentOwner = BrowserOwner.HUMAN;
        when(owners.rejectInput(2L)).thenReturn(true, false);
        open();
        input(Kind.KEY);
        input(Kind.RESIZE);
        assertThat(remote.inputs("key")).isEmpty();
        assertThat(remote.inputs("resize")).hasSize(1);
        verify(owners, never()).finishInput(2L);
        input(Kind.KEY);
        assertThat(remote.inputs("key")).hasSize(1);
        var order = inOrder(owners);
        order.verify(owners).humanInput(new BrowserSeat(2L, 1));
        order.verify(owners).finishInput(2L);
    }


    @Test
    @DisplayName("로그인 칸을 채우는 탭에는 시작 주소와 크기도 보내지 않고 놓은 즉시 사람 입력을 받는다")
    void blocksHeldTab() {
        currentOwner = BrowserOwner.HUMAN;
        try (var ignored = tabs.hold(1L, "T1")) {
            open();
            for (Kind kind : Kind.values()) {
                input(kind);
            }
            screens.input(1L, 2L, CARD, new BrowserScreenInput(Kind.RESIZE, null, 0, 0, 0, null, null, null, 520, 900));
            assertThat(remote.messages("input")).isEmpty();
        }
        assertThat(remote.inputs("resize")).singleElement().satisfies(size -> {
            assertThat(size.path("width").asInt()).isEqualTo(520);
            assertThat(size.path("height").asInt()).isEqualTo(900);
        });
        input(Kind.TEXT);
        verify(owners).humanInput(new BrowserSeat(2L, 1));
        assertThat(remote.inputs("text")).hasSize(1);
        assertThat(remote.messages("claim")).extracting(m -> m.path("claimed").asBoolean()).containsExactly(true, false);
    }


    @Test
    @DisplayName("로그인 탭의 손자 팝업에 처음부터 입력과 크기를 막고, 탭을 놓으면 기억한 크기를 적용한다")
    void blocksPopupOfHeldAncestor() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        try (var ignored = tabs.hold(1L, "LOGIN")) {
            popup("attached", List.of("PARENT", "LOGIN"));
            assertThat(remote.messages("claim").getLast().path("claimed").asBoolean()).isTrue();
            input(Kind.KEY);
            input(Kind.RESIZE);
            assertThat(remote.messages("input")).isEmpty();
            await(() -> sink.data("screen").stream().anyMatch(value -> value.toString().contains("팝업")));
            assertThat(sink.data("screen").toString()).doesNotContain("LOGIN", "PARENT", "openerTabIds");
        }
        input(Kind.KEY);
        assertThat(remote.inputs("resize")).hasSize(1);
        assertThat(remote.inputs("key")).hasSize(1);
    }


    @Test
    @DisplayName("관계없는 탭을 쥐어도 사람 팝업을 허용하고 같은 세대의 부모 갱신과 차지 변경을 즉시 따른다")
    void refreshesPopupAncestors() {
        currentOwner = BrowserOwner.HUMAN;
        open();
        try (var ignored = tabs.hold(1L, "OTHER")) {
            popup("attached", List.of("PARENT"));
            input(Kind.KEY);
            try (var parent = tabs.hold(1L, "PARENT")) {
                input(Kind.KEY);
                assertThat(remote.inputs("key")).hasSize(1);
            }
            input(Kind.KEY);
            popup("screen", List.of("OTHER"));
            input(Kind.KEY);
            assertThat(remote.inputs("key")).hasSize(2);
        }
    }


    @Test
    @DisplayName("부모 목록이 없는 옛 이미지의 팝업은 마지막 쥔 탭을 놓을 때까지 사람 입력과 크기를 막는다")
    void guardsLegacyPopup() {
        currentOwner = BrowserOwner.HUMAN;
        open();
        try (var first = tabs.hold(1L, "FIRST")) {
            input(Kind.KEY);
            try (var second = tabs.hold(1L, "SECOND")) {
                remote.attach(2, "POPUP");
                input(Kind.RESIZE);
                input(Kind.KEY);
            }
            input(Kind.KEY);
            assertThat(remote.inputs("resize")).isEmpty();
            assertThat(remote.inputs("key")).hasSize(1);
        }
        input(Kind.KEY);
        assertThat(remote.inputs("resize")).hasSize(1);
        assertThat(remote.inputs("key")).hasSize(2);
    }


    private void popup(String type, List<String> openers) {
        remote.emit(Map.of("type", type, "generation", 2, "tabId", "POPUP", "title", "팝업", "url", URL, "popup", true,
            "openerTabIds", openers));
    }


    @Test
    @DisplayName("주인이 바뀌면 화면 알림 전에 입력을 차단하고 바뀐 주인만 전달한다")
    void refreshesOwner() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        currentOwner = BrowserOwner.AGENT;
        input(Kind.RELOAD);
        assertThat(remote.inputs("reload")).isEmpty();
        await(() -> sink.data("owner").size() == 2);
        assertThat(sink.data("hold")).isEmpty();
        assertThat(remote.messages("tabs")).isEmpty();
    }


    @Test
    @DisplayName("사람 차례가 아니면 넘긴 화면이 이미 없는 카드인지 주인보다 먼저 알리고, 바뀌었을 때만 다시 알린다")
    void tellsPassedCardBeforeOwner() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        await(() -> !sink.data("owner").isEmpty());
        assertThat(sink.data("card")).as("사람 차례에는 알리지 않는다").isEmpty();

        when(owners.screenPassed(new BrowserSeat(2L, 1), CARD)).thenReturn(true);
        currentOwner = BrowserOwner.AGENT;
        await(() -> sink.data("owner").size() == 2);
        assertThat(sink.data("card")).containsExactly(Map.of("passed", true));

        currentOwner = BrowserOwner.NONE;
        await(() -> sink.data("owner").size() == 3);
        assertThat(sink.data("card")).hasSize(1);
    }


    @Test
    @DisplayName("팝업에 붙으면 앞 창의 확인 창을 거두고 늦은 그림과 확인 창을 버린다")
    void switchesGeneration() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        Map<String, Object> dialog = Map.of("type", "dialog", "generation", 1, "open", true, "kind", "alert", "message", "확인");
        remote.emit(dialog);
        await(() -> !sink.data("dialog").isEmpty());
        remote.attach(2, "T2");
        remote.frame(1, "old");
        remote.emit(dialog);
        remote.frame(2, "new");
        input(Kind.KEY);
        await(() -> !sink.data("frame").isEmpty());
        assertThat(sink.data("frame")).containsExactly(Map.of("width", 640, "height", 480, "data", "new"));
        assertThat(sink.data("dialog")).containsExactly(Map.of("open", true, "type", "alert", "message", "확인"), Map.of("open", false));
        assertThat(sink.data("screen").getLast()).isEqualTo(Map.of("title", "첫 탭", "url", "https://example.com/", "attached", true, "site", "example.com"));
        assertThat(remote.messages("input")).extracting(m -> m.path("generation").asLong()).containsExactly(2L);
    }


    @ParameterizedTest
    @ValueSource(strings = {"accept", "dismiss"})
    @DisplayName("사람 입력 전에 열린 확인 창도 첫 그림을 기다리지 않고 보이며 사람이 고른 답만 보낸다")
    void forwardsPreexistingDialog(String action) throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        remote.emit(Map.of("type", "dialog", "generation", 1, "open", true, "kind", "confirm", "message", "선택할까요?"));
        await(() -> !sink.data("dialog").isEmpty());
        assertThat(sink.data("dialog")).containsExactly(Map.of("open", true, "type", "confirm", "message", "선택할까요?"));
        assertThat(sink.data("frame")).isEmpty();
        assertThat(remote.messages("input")).isEmpty();

        screens.input(1L, 2L, CARD, new BrowserScreenInput(Kind.DIALOG, action, 0, 0, 0, null, null, null, 0, 0));
        assertThat(remote.inputs("dialog")).singleElement().satisfies(answer -> {
            assertThat(answer.path("action").asString()).isEqualTo(action);
        });
        remote.emit(Map.of("type", "dialog", "generation", 1, "open", false));
        await(() -> sink.data("dialog").size() == 2);
        assertThat(sink.data("dialog").getLast()).isEqualTo(Map.of("open", false));
    }


    @Test
    @DisplayName("느린 화면에 그림은 최신 한 장만 대기하고 뒤늦게 끝난 앞 입력까지 확인해야 차지한다")
    void drainsOutOfOrderWithoutWaitingForSse() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        var first = Map.of("width", 640, "height", 480, "data", "first");
        var writingFirst = new CountDownLatch(1);
        var slowSink = mock(BrowserScreenSink.class, delegatesTo(sink));
        doAnswer(invocation -> {
            // 초기 화면 알림이 먼저 쓰이더라도 첫 그림을 꺼낸 뒤에만 쓰기를 막는다.
            sink.gate = new CountDownLatch(1);
            writingFirst.countDown();
            return sink.send("frame", first);
        }).when(slowSink).send("frame", first);
        screens.open(1L, new BrowserSeat(2L, 1), CARD, TARGET, slowSink);
        remote.frame(1, "first");
        assertThat(writingFirst.await(5, TimeUnit.SECONDS)).isTrue();
        for (int i = 0; i < 200; i++) {
            remote.frame(1, "image" + i);
        }
        input(Kind.TEXT);
        input(Kind.DIALOG);
        remote.ack(2, "done");
        var taking = CompletableFuture.supplyAsync(() -> tabs.hold(1L, "T1"));
        await(() -> remote.messages("claim").size() == 2);
        input(Kind.TEXT);
        assertThat(remote.inputs("text")).hasSize(1);
        assertThat(taking).isNotDone();
        remote.ack(1, "discarded");
        taking.get(1, TimeUnit.SECONDS).close();
        sink.gate.countDown();
        await(() -> sink.data("frame").size() >= 2);
        assertThat(sink.data("frame")).containsExactly(first, Map.of("width", 640, "height", 480, "data", "image199"));
        assertThat(remote.messages("nextFrame")).isEmpty();
    }


    @Test
    @DisplayName("그림을 쓰는 동안에도 입력을 확인하고 탭을 바꾸되 쓰기가 끝나야 다음 그림을 한 번 요청한다")
    void requestsAfterWriteAcrossTabs() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.framePull = true;
        open();
        assertThat(remote.messages("open").getFirst().path("framePull").asInt()).isEqualTo(1);
        await(() -> !sink.data("owner").isEmpty());
        sink.gate = new CountDownLatch(1);
        remote.frame(1, "first");
        await(() -> sink.writing);
        input(Kind.TEXT);
        screens.awaitInputsOf(1L);
        assertThat(remote.inputs("text")).hasSize(1);
        remote.attach(2, "T2");
        assertThat(remote.messages("nextFrame")).isEmpty();
        sink.gate.countDown();
        await(() -> remote.messages("nextFrame").size() == 1);
        remote.frame(2, "second");
        await(() -> remote.messages("nextFrame").size() == 2);
        assertThat(sink.data("frame")).hasSize(2);
    }


    @Test
    @DisplayName("탭 교체로 대기 그림을 버리면 쓰기 중인 화면 정보와 무관하게 새 탭 그림을 한 번 요청한다")
    void requestsAfterDiscard() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.framePull = true;
        sink.gate = new CountDownLatch(1);
        open();
        await(() -> sink.writing);
        remote.frame(1, "old");
        remote.attach(2, "T2");
        remote.attach(3, "T3");
        assertThat(remote.messages("nextFrame")).hasSize(1);
        remote.frame(3, "new");
        sink.gate.countDown();
        await(() -> remote.messages("nextFrame").size() == 2);
        assertThat(sink.data("frame")).containsExactly(Map.of("width", 640, "height", 480, "data", "new"));
    }


    @Test
    @DisplayName("그림을 웹에 쓰지 못하면 다음 그림을 요청하지 않고 연결을 닫는다")
    void stopsOnFailedFrame() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.framePull = true;
        open();
        await(() -> !sink.data("owner").isEmpty());
        sink.failing = true;
        remote.frame(1, "failed");
        await(() -> sink.completed);
        assertThat(remote.closed.get()).isOne();
        assertThat(remote.messages("nextFrame")).isEmpty();
    }


    @Test
    @DisplayName("로그인 잠금 안에서 앞서 확인하지 못한 입력이 생기면 잠금을 쥔 채로 기다리지 않는다")
    void rejectsNewPendingInputInsideLoginLock() {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        screens.awaitInputsOf(1L);
        var login = BrowserHolds.login();
        login.withScreen(BrowserKeys.browser(2L), () -> {
            input(Kind.RESIZE);
            assertThatThrownBy(() -> screens.awaitInputsOf(1L)).isInstanceOf(ApiException.class);
            return null;
        });
        remote.ack(1, "done");
        screens.awaitInputsOf(1L);
    }


    @Test
    @DisplayName("입력 확인 마감이 지나면 탭 차지를 돌려주고 사람이 확인 창에 답한 뒤 다음 차례를 받는다")
    void releasesOnTimeout() {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.KEY);
        assertThatThrownBy(() -> tabs.hold(1L, "T1")).isInstanceOf(ApiException.class);
        assertThat(tabs.held(1L, "T1")).isFalse();
        input(Kind.DIALOG);
        assertThat(remote.inputs("dialog")).hasSize(1);
        remote.ack(2, "done");
        remote.ack(1, "done");
        tabs.hold(1L, "T1").close();
    }


    @Test
    @DisplayName("카드가 끝나면 사람이 보낸 마지막 입력의 처리 확인을 기다린 뒤 화면을 닫고, 열린 카드의 화면은 닫지 않는다")
    void waitsForLastInputBeforeClosingFinishedCard() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.KEY);
        screens.closeFinished(2L, card -> true);
        assertThat(sink.data("closed")).isEmpty();

        var closing = new FutureTask<Void>(() -> screens.closeFinished(2L, card -> false), null);
        Thread.ofVirtual().start(closing);
        assertThatThrownBy(() -> closing.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        remote.ack(1, "done");

        closing.get(2, TimeUnit.SECONDS);
        assertThat(sink.data("closed")).hasSize(1);
    }


    @Test
    @DisplayName("확인 창이 떠 마지막 입력의 확인이 오지 않아도 카드가 끝나면 화면을 닫는다")
    void closesFinishedCardEvenWithoutAck() {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.KEY);

        screens.closeFinished(2L, card -> false);

        assertThat(sink.data("closed")).hasSize(1);
    }


    @Test
    @DisplayName("주인이 바뀐 뒤 도착한 확인 창도 앞 입력이 남아 있는 동안 웹에서 답할 수 있고 그 뒤에는 보기 전용이다")
    void restoresDialogUntilInputFinishes() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.KEY);
        currentOwner = BrowserOwner.AGENT;
        await(() -> sink.data("owner").size() == 2);
        input(Kind.DIALOG);
        assertThat(remote.inputs("dialog")).isEmpty();
        remote.emit(Map.of("type", "dialog", "generation", 1, "open", true, "kind", "confirm", "message", "확인"));
        await(() -> sink.data("owner").size() == 3);
        assertThat(((BrowserOwnerView)sink.data("owner").getLast()).owner()).isEqualTo(BrowserOwner.HUMAN);
        input(Kind.TEXT);
        input(Kind.DIALOG);
        assertThat(remote.inputs("text")).isEmpty();
        assertThat(remote.inputs("dialog")).hasSize(1);
        remote.ack(1, "done");
        input(Kind.DIALOG);
        assertThat(remote.inputs("dialog")).hasSize(1);
        remote.ack(2, "done");
        await(() -> sink.data("owner").size() == 4);
        assertThat(((BrowserOwnerView)sink.data("owner").getLast()).owner()).isEqualTo(BrowserOwner.AGENT);
    }


    @Test
    @DisplayName("옛 탭의 미처리 입력과 새 탭의 크기 변경으로는 비서 탭의 확인 창에 답할 수 없다")
    void excludesResizeAndOldTabFromDialog() {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.KEY);
        currentOwner = BrowserOwner.APPROVED;
        remote.attach(2, "T2");
        input(Kind.RESIZE);
        remote.emit(Map.of("type", "dialog", "generation", 2, "open", true, "kind", "alert", "message", "확인"));
        input(Kind.DIALOG);
        assertThat(remote.inputs("dialog")).isEmpty();
    }


    @Test
    @DisplayName("미확인 입력 없이 닫힘을 쓰는 중인 화면은 다음 차례를 막지 않는다")
    void allowsTurnWhileWritingClose() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        open();
        await(() -> !sink.data("owner").isEmpty());
        sink.gate = new CountDownLatch(1);
        var closing = CompletableFuture.runAsync(() -> screens.close(1L));
        await(() -> sink.writing);
        screens.awaitInputsOf(1L);
        sink.gate.countDown();
        closing.get(1, TimeUnit.SECONDS);
    }


    @Test
    @DisplayName("차지 도중 연결이 끊기면 조작을 거절하고 닫힘 사건과 재전송 없이 새 화면으로 복구한다")
    void interruptsClaimOnDisconnect() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        remote.autoAck = false;
        open();
        input(Kind.DIALOG);
        var taking = CompletableFuture.supplyAsync(() -> tabs.hold(1L, "T1"));
        await(() -> remote.messages("claim").size() == 2);
        Runnable late = remote.lost;
        late.run();
        assertThatThrownBy(() -> taking.get(1, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
        assertThat(sink.data("closed")).isEmpty();
        assertThat(usage.inUse(1L)).isFalse();
        screens.open(1L, new BrowserSeat(2L, 1), CARD, TARGET, new RecordingScreenSink());
        late.run();
        assertThat(screens.isOpen(1L)).isTrue();
        assertThat(remote.messages("input")).hasSize(1);
        assertThat(remote.closed.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("수락 전에 탭이 오면 웹에 아무것도 보내지 않고 연결과 사용 핸들을 정리한다")
    void rejectsMissingAcceptance() {
        remote.skipAccept = true;
        assertThatThrownBy(() -> open()).isInstanceOf(ApiException.class);
        assertThat(sink.events).isEmpty();
        assertThat(remote.closed.get()).isEqualTo(1);
        assertThat(usage.inUse(1L)).isFalse();
    }


    @Test
    @DisplayName("마감과 웹 끊김, 서비스 종료가 겹쳐도 닫힘과 사용 핸들 정리는 한 번이다")
    void closesOnce() throws Exception {
        currentOwner = BrowserOwner.HUMAN;
        timeout = Duration.ofMillis(100);
        open();
        await(() -> !usage.inUse(1L));
        sink.disconnect();
        remote.lost.run();
        assertThat(sink.data("closed")).containsExactly(Map.of("reason", "timeout"));
        assertThat(remote.closed.get()).isEqualTo(1);
        assertThat(screens.isOpen(1L)).isFalse();
    }
}
