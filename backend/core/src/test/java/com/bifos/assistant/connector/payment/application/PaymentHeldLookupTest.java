package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import com.bifos.assistant.connector.payment.application.support.PaymentLeftScreens;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

/** 첫 결제의 내역을 확인하는 중에 같은 대화에서 둘째 결제 화면을 넘겼을 때, 첫 확인을 언제 시키고 언제까지 기다리는지 본다. */
class PaymentHeldLookupTest {
    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 30L;
    private static final Long FIRST = 11L;
    private static final Long SECOND = 12L;
    /** 도구 결과로 일을 받은 실행과 서버가 이어 시킨 실행이다. */
    private static final Long TOLD = 41L;
    private static final Long CONTINUED = 90L;
    private static final Instant NOW = Instant.parse("2026-12-26T03:00:00Z");
    private static final Duration HOLD_LIMIT = Duration.ofMinutes(30);
    private static final Set<PaymentOrderReport.Source> ORDERS = Set.of(PaymentOrderReport.Source.ORDERS);

    private final BrowserScreens screens = mock(BrowserScreens.class);
    private final UserBrowser browser = mock(UserBrowser.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final HandoffLoginContinuation conversations = mock(HandoffLoginContinuation.class);
    private final Map<Long, UUID> lookupIds = new HashMap<>();
    /** 대화가 바빠 미룬 이어 가기다. 테스트가 답이 끝난 때를 정한다. */
    private final List<Runnable> waiting = new ArrayList<>();
    /** 실제로 연 이어 가기가 확인하는 묶음이다. */
    private final List<Long> started = new CopyOnWriteArrayList<>();
    /** 연 이어 가기의 내역 읽기 번호다. */
    private final List<UUID> startedLookups = new CopyOnWriteArrayList<>();
    /** 지금까지 만든 내역 읽기 번호의 묶음이다. */
    private final Map<UUID, Long> lookupRoots = new HashMap<>();
    private final OriginStops stops = mock(OriginStops.class);
    private boolean busy;
    private PaymentContinuations continuations;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<BrowserScreens> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(screens);
        BackgroundTasks background = mock(BackgroundTasks.class);
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(background).start(anyString(), any());
        UserBrowserRepository browsers = mock(UserBrowserRepository.class);
        BrowserKey browserKey = new BrowserKey(OWNER, "turn:payment");
        CardBrowserKeys keys = mock(CardBrowserKeys.class);
        when(keys.of(any(ConnectorAction.class))).thenReturn(browserKey);
        when(browsers.find(browserKey)).thenReturn(Optional.of(browser));
        when(browser.screenSince()).thenReturn(NOW.minusSeconds(600));
        AppUserRepository users = mock(AppUserRepository.class);
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(OWNER);
        when(users.findById(OWNER)).thenReturn(Optional.of(user));
        when(users.findByIdForUpdate(OWNER)).thenReturn(Optional.of(user));
        ServiceTimeProperties time = mock(ServiceTimeProperties.class);
        when(time.zone()).thenReturn(ZoneId.of("Asia/Seoul"));
        when(conversations.continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any())).thenAnswer(call -> {
            String text = call.getArgument(3);
            // 다시 여는 글에는 번호가 없다. 이 검사에서는 첫 결제만 다시 연다
            UUID lookupId = text.startsWith("[결제 다시 열기]") ? lookupIds.get(FIRST)
                : lookupRoots.keySet().stream().filter(id -> text.contains(id.toString())).findFirst().orElseThrow();
            BooleanSupplier ready = call.getArgument(4);
            LongConsumer opened = call.getArgument(5);
            Runnable open = () -> {
                if (ready.getAsBoolean()) {
                    started.add(lookupRoots.get(lookupId));
                    startedLookups.add(lookupId);
                    opened.accept(CONTINUED);
                }
            };
            if (busy) {
                waiting.add(open);
            } else {
                open.run();
            }
            return true;
        });
        continuations = new PaymentContinuations(actions, codec, mock(LastChoiceOffers.class), mock(OrderDoubts.class), users, conversations, mock(SubtaskScheduler.class),
            time, background, mock(SubtaskExecutionRepository.class), provider, browsers, keys, mock(PlatformTransactionManager.class),
            Clock.fixed(NOW, ZoneOffset.UTC), mock(ApplicationEventPublisher.class), new PaymentLeftScreens(), stops);
        ConnectorAction first = root(FIRST);
        ConnectorAction second = root(SECOND);
        when(actions.findPaymentRoots(OWNER, CONVERSATION)).thenReturn(List.of(second, first));
        looking(FIRST);
        handed(SECOND);
    }


    @Test
    @DisplayName("도는 답이 둘째 결제 화면을 넘기고 끝나면 첫 결제의 확인을 미루고, 둘째를 마치면 첫 결제부터 확인한 뒤 둘째를 확인한다")
    void readsFirstPaymentBeforeSecondOnceSecondIsAnswered() {
        busy = true;
        continuations.request(FIRST, ORDERS);
        answerEnds();
        assertThat(started).as("둘째 화면을 사람이 쥐어 읽지 못한다").isEmpty();

        looking(SECOND);
        continuations.request(SECOND, ORDERS);

        assertThat(started).containsExactly(FIRST, SECOND);
        verify(codec).seal(eq(actions.findById(FIRST).orElseThrow()), any(), eq(NOW));
        continuations.resumeHeld();
        assertThat(started).as("다시 시키지 않는다").hasSize(2);
    }


    @Test
    @DisplayName("둘째 결제를 마친 뒤 서버가 그 화면을 확인하는 동안에는 첫 결제의 확인을 시작하지 않는다")
    void waitsWhileServerChecksSecondScreen() {
        continuations.request(FIRST, ORDERS);
        flow(SECOND, orderSheet().checking(PaymentEntry.FINISH), closed(NOW));

        continuations.resumeHeld();
        assertThat(started).isEmpty();

        looking(SECOND);
        continuations.request(SECOND, ORDERS);
        assertThat(started).containsExactly(FIRST, SECOND);
    }


    @ParameterizedTest(name = "둘째 결제={0}")
    @EnumSource(value = PaymentPhase.class, names = {"STOPPED", "DONE", "DEFERRED", "UNKNOWN"})
    @DisplayName("둘째 결제가 내역 읽기 없이 끝나거나 할 일로 내려가도 첫 결제의 확인을 한 번 시킨다")
    void resumesFirstWhenSecondEndsWithoutLookup(PaymentPhase end) {
        continuations.request(FIRST, ORDERS);
        continuations.resumeHeldLater(CONVERSATION);
        assertThat(started).as("아직 열려 있다").isEmpty();

        flow(SECOND, orderSheet().withPhase(end), closed(NOW));
        continuations.resumeHeldLater(CONVERSATION);
        continuations.resumeHeldLater(CONVERSATION);

        assertThat(started).containsExactly(FIRST);
    }


    @Test
    @DisplayName("미룬 확인을 시킬 때 기다림 시각을 저장하지 못하면 시작하지 않고 남겨 두었다가, 다음 차례에 한 번 시킨다")
    void retriesHeldLookupWhenSavingWaitFails() {
        continuations.request(FIRST, ORDERS);
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        when(actions.findByIdForUpdate(FIRST)).thenThrow(new IllegalStateException("저장 실패")).thenReturn(Optional.of(first));

        continuations.resumeHeldLater(CONVERSATION);
        assertThat(started).as("저장하지 못함").isEmpty();

        continuations.resumeHeld();
        continuations.resumeHeld();
        assertThat(started).containsExactly(FIRST);
        verify(codec).seal(eq(first), any(), eq(NOW));
    }


    @Test
    @DisplayName("미루는 사이 첫 결제가 다른 길로 닫혔으면 둘째 결제가 끝나도 확인을 시키지 않는다")
    void forgetsFirstPaymentThatEnded() {
        continuations.request(FIRST, ORDERS);
        flow(FIRST, orderSheet().withPhase(PaymentPhase.TODO_DONE), closed(NOW));
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));

        continuations.resumeHeldLater(CONVERSATION);

        assertThat(started).isEmpty();
    }


    @Test
    @DisplayName("둘째 결제 화면이 만료돼 비서 차례면 카드가 열려 있어도 첫 결제를 확인하고, 사람이 그 화면을 보고 있으면 미룬다")
    void followsWhoHoldsExpiredSecondScreen() {
        flow(SECOND, lookup(SECOND, PaymentEntry.OPEN), open());
        when(screens.viewing(OWNER, card(SECOND))).thenReturn(true);
        continuations.request(FIRST, ORDERS);
        assertThat(started).as("사람이 보고 있다").isEmpty();

        when(screens.viewing(OWNER, card(SECOND))).thenReturn(false);
        continuations.screenClosed(SECOND);

        assertThat(started).containsExactly(FIRST, SECOND);
    }


    @Test
    @DisplayName("미룬 첫 결제의 화면을 사람이 다시 보는 중에 둘째 결제가 끝나면 확인을 시작하지 않고, 화면을 닫을 때 한 번 시킨다")
    void waitsForFirstScreenToCloseWhenSecondEnds() {
        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN), open());
        continuations.request(FIRST, ORDERS);
        assertThat(started).as("둘째 화면을 사람이 쥐었다").isEmpty();
        reopenFirst();

        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        continuations.resumeHeldLater(CONVERSATION);
        continuations.resumeHeld();
        assertThat(started).as("첫 화면을 사람이 보고 있다").isEmpty();
        verify(codec, never()).seal(any(), any(), any());

        closeFirst();
        continuations.resumeHeld();
        assertThat(started).containsExactly(FIRST);
    }


    @ParameterizedTest(name = "둘째가 끝난 알림이 먼저={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("첫 결제의 화면을 닫은 알림과 둘째 결제가 끝난 알림이 함께 오면 어느 쪽이 먼저여도 확인을 한 번만 시킨다")
    void startsOnceWhenScreenCloseMeetsSecondEnd(boolean secondFirst) {
        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN), open());
        continuations.request(FIRST, ORDERS);
        reopenFirst();
        when(screens.viewing(OWNER, card(FIRST))).thenReturn(false);
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));

        if (secondFirst) {
            continuations.resumeHeldLater(CONVERSATION);
            continuations.screenClosed(FIRST);
        } else {
            continuations.screenClosed(FIRST);
            continuations.resumeHeldLater(CONVERSATION);
        }
        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST);
    }


    @RepeatedTest(50)
    @DisplayName("화면 닫힘과 둘째 결제의 끝이 서로 다른 스레드에서 동시에 와도 확인을 한 번만 시킨다")
    void startsOnceWhenBothArriveAtSameTime() throws Exception {
        heldThenReopened();

        together(() -> continuations.screenClosed(FIRST), continuations::resumeHeld);

        assertThat(started).containsExactly(FIRST);
    }


    @RepeatedTest(50)
    @DisplayName("첫 결제의 카드를 마치는 것과 둘째 결제의 끝이 동시에 와도 확인을 한 번만 시킨다")
    void startsOnceWhenCardFinishMeetsSecondEnd() throws Exception {
        heldThenReopened();
        flow(FIRST, lookup(FIRST, PaymentEntry.FINISH), closed(NOW));
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        when(first.paymentWaitSince()).thenReturn(NOW.plusSeconds(1));

        together(() -> continuations.finishedWhileReading(FIRST, NOW), continuations::resumeHeld);

        assertThat(started).containsExactly(FIRST);
    }


    @RepeatedTest(50)
    @DisplayName("첫 결제의 인증을 그만둬 새 내역 읽기가 시작되는 것과 둘째 결제의 끝이 동시에 와도 새 읽기를 한 번만 시킨다")
    void startsNewLookupOnceWhenStopMeetsSecondEnd() throws Exception {
        heldThenReopened();
        lookupIds.remove(FIRST);
        looking(FIRST);

        together(() -> continuations.request(FIRST, ORDERS), continuations::resumeHeld);

        assertThat(started).containsExactly(FIRST);
    }


    @Test
    @DisplayName("도는 답이 끝나기를 기다리는 사이 새 내역 읽기로 바뀌면 옛 읽기는 열지 않고 새 읽기만 한 번 연다")
    void opensOnlyNewestLookupAfterAnswerEnds() {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        busy = true;
        continuations.request(FIRST, ORDERS);
        UUID old = lookupIds.remove(FIRST);
        looking(FIRST);
        continuations.request(FIRST, ORDERS);

        answerEnds();

        assertThat(started).containsExactly(FIRST);
        assertThat(startedLookups).containsExactly(lookupIds.get(FIRST)).doesNotContain(old);
    }


    @Test
    @DisplayName("비서에게 주문 시각을 되물은 뒤 사람이 결제를 마치면 내역 읽기를 실제로 한 번 더 열고, 늦게 온 앞 알림으로는 또 열지 않는다")
    void opensSecondReadWhenFinishedAfterAskingTime() {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN), open());
        continuations.request(FIRST, ORDERS);
        assertThat(started).containsExactly(FIRST);
        busy = true;
        continuations.wrapUp(FIRST);

        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN).askedTime(List.of(), ZoneOffset.UTC).finishedWhileChecking(), closed(NOW));
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        when(first.paymentWaitSince()).thenReturn(NOW.plusSeconds(5));
        continuations.finishedWhileReading(FIRST, NOW.plusSeconds(3));
        List<Runnable> late = List.copyOf(waiting);
        answerEnds();
        late.forEach(Runnable::run);
        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST, FIRST);
    }


    @Test
    @DisplayName("브라우저가 꺼졌다 켜지기 전에 넘긴 둘째 결제 카드는 열려 있어도 첫 결제의 확인을 막지 않는다")
    void ignoresCardOfEarlierBrowser() {
        when(browser.screenSince()).thenReturn(NOW.minusSeconds(100));

        continuations.request(FIRST, ORDERS);

        assertThat(started).containsExactly(FIRST);
        assertThat(held(actions.findById(FIRST).orElseThrow(), NOW.plusSeconds(1))).as("시간 제한도 늘리지 않는다").isFalse();
    }


    @Test
    @DisplayName("도구 결과로 받은 첫 결제의 확인을 하지 않고 둘째 결제 화면을 넘긴 채 답이 끝나면, 둘째가 끝난 뒤 첫 결제를 한 번 이어 확인한다")
    void resumesLookupToldByToolAfterSecondEnds() {
        continuations.told(FIRST, lookup(FIRST, PaymentEntry.OPEN), TOLD);
        continuations.resumeHeld();
        assertThat(started).as("둘째 화면을 사람이 쥐었다").isEmpty();

        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        continuations.resumeHeldLater(CONVERSATION);
        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST);
    }


    @ParameterizedTest(name = "도는 답이 끝나기 전에 일정이 돎={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("도구 결과로 받은 확인을 그 답 안에서 마쳤으면 둘째 결제가 끝나도 다시 시키지 않는다")
    void doesNotResumeLookupFinishedInAnswer(boolean scheduled) {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        busy = true;
        continuations.told(FIRST, lookup(FIRST, PaymentEntry.OPEN), TOLD);
        if (scheduled) {
            continuations.resumeHeld();
        }

        flow(FIRST, orderSheet().withPhase(PaymentPhase.DONE), closed(NOW));
        answerEnds();
        continuations.resumeHeldLater(CONVERSATION);
        continuations.resumeHeld();

        assertThat(started).isEmpty();
    }


    @Test
    @DisplayName("다른 주문이라는 답을 받고 다시 열라는 일을 하지 않고 끝내면 모두 두 번까지만 이어 시키고, 다른 카드가 열려 있는 동안은 기다린다")
    void reopensTwiceAtMost() {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        PaymentFlow reopening = reopening(41L);
        flow(FIRST, reopening, open());
        when(actions.mayHaveHandedSince(OWNER, FIRST, NOW)).thenReturn(true);
        continuations.told(FIRST, reopening, TOLD);
        continuations.resumeHeld();
        assertThat(started).as("로그인처럼 사람에게 넘긴 다른 카드가 열려 있다").isEmpty();

        when(actions.mayHaveHandedSince(OWNER, FIRST, NOW)).thenReturn(false);
        for (int i = 0; i < 4; i++) {
            continuations.resumeHeld();
        }

        assertThat(started).containsExactly(FIRST, FIRST);
    }


    @Test
    @DisplayName("이어 시킨 답이 주문서를 넘겼으면 다시 열라고 한 번 더 시키지 않는다")
    void doesNotReopenAgainOnceHanded() {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        PaymentFlow reopening = reopening(41L);
        flow(FIRST, reopening, open());
        continuations.told(FIRST, reopening, TOLD);
        continuations.resumeHeld();

        flow(FIRST, reopening.handed(null), open());
        continuations.resumeHeld();
        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST);
    }


    @Test
    @DisplayName("도구 결과로 일을 받은 답을 사용자가 멈췄으면, 그 뒤 다른 메시지를 보내 새 답이 끝났어도 이어 시키지 않는다")
    void doesNotContinueStoppedAnswer() {
        reopeningFirst();
        when(stops.stopped(TOLD)).thenReturn(true);

        // 새 답이 도는 동안 일정이 돌고, 그 답은 멈추지 않고 끝난다
        busy = true;
        continuations.resumeHeld();
        answerEnds();
        continuations.resumeHeld();

        assertThat(started).isEmpty();
    }


    @Test
    @DisplayName("일을 받은 답은 하지 않고 끝났고 그 뒤 다른 답을 사용자가 멈췄으면, 남은 일을 이어 시킨다")
    void continuesWhenOtherAnswerWasStopped() {
        reopeningFirst();
        when(stops.stopped(TOLD + 1)).thenReturn(true);

        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST);
    }


    @Test
    @DisplayName("이어 시킨 실행을 사용자가 멈췄으면 한 번 더 시키지 않는다")
    void doesNotRepeatStoppedContinuation() {
        reopeningFirst();
        continuations.resumeHeld();
        when(stops.stopped(CONTINUED)).thenReturn(true);

        continuations.resumeHeld();
        continuations.resumeHeld();

        assertThat(started).containsExactly(FIRST);
    }


    /** 도구 결과로 첫 결제의 주문서를 다시 열라고 받은 답이 하지 않고 끝났다. 둘째 결제는 이미 끝났다. */
    private void reopeningFirst() {
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        PaymentFlow reopening = reopening(41L);
        flow(FIRST, reopening, open());
        continuations.told(FIRST, reopening, TOLD);
    }


    /** 그 실행이 다른 주문이라는 답을 받아 내역을 새로 확인했고, 이제 주문서를 다시 연다. */
    private PaymentFlow reopening(Long answerId) {
        lookup(FIRST, PaymentEntry.OPEN);
        return orderSheet().recheckingOrders(new PaymentFlow.Lookup(lookupIds.get(FIRST), ORDERS, PaymentEntry.OPEN, NOW, false, answerId))
            .retrying(PaymentPhase.REOPENING);
    }


    /** 첫 결제의 확인을 미룬 뒤 사람이 그 화면을 다시 열었다가 막 닫았고, 둘째 결제도 끝났다. */
    private void heldThenReopened() {
        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN), open());
        continuations.request(FIRST, ORDERS);
        reopenFirst();
        when(screens.viewing(OWNER, card(FIRST))).thenReturn(false);
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
    }


    /** 두 알림을 다른 스레드에서 동시에 부르고, 끝난 뒤 일정이 한 번 더 돈다. */
    private void together(Runnable one, Runnable other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            List<Future<?>> running = new ArrayList<>();
            for (Runnable each : List.of(one, other)) {
                running.add(threads.submit(() -> {
                    barrier.await();
                    each.run();
                    return null;
                }));
            }
            for (Future<?> each : running) {
                each.get();
            }
        }
        continuations.resumeHeld();
    }


    @Test
    @DisplayName("도는 답이 끝나기를 기다리는 사이 사람이 첫 결제의 화면을 다시 열면 확인을 시작하지 않고, 화면을 닫을 때 한 번 시킨다")
    void waitsWhenFirstScreenOpensBeforeAnswerEnds() {
        flow(FIRST, lookup(FIRST, PaymentEntry.OPEN), open());
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        busy = true;
        continuations.request(FIRST, ORDERS);
        reopenFirst();
        answerEnds();
        assertThat(started).as("첫 화면을 사람이 보고 있다").isEmpty();

        closeFirst();
        continuations.resumeHeld();
        assertThat(started).containsExactly(FIRST);
    }


    @Test
    @DisplayName("첫 결제의 시간 제한은 둘째 결제 화면이 열려 있는 동안 세지 않고, 닫히거나 내역 읽기로 넘어간 때부터 다시 센다")
    void countsLimitFromSecondScreenEnd() {
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        assertThat(held(first, NOW)).as("열려 있음").isTrue();

        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), closed(NOW));
        assertThat(held(first, NOW)).as("방금 닫힘").isTrue();
        assertThat(held(first, NOW.plusSeconds(1))).as("닫힌 지 시간 제한이 지남").isFalse();

        flow(SECOND, lookup(SECOND, PaymentEntry.OPEN), open());
        ConnectorAction second = actions.findById(SECOND).orElseThrow();
        when(second.paymentWaitSince()).thenReturn(NOW);
        assertThat(held(first, NOW)).as("방금 비서 차례가 됨").isTrue();
        assertThat(held(first, NOW.plusSeconds(1))).as("비서 차례가 된 지 시간 제한이 지남").isFalse();
    }


    @Test
    @DisplayName("둘째 화면이 계속 열려 있어도 미루기 시작한 때부터 상한이 지나면 끝난 것으로 보고, 다른 화면을 더 넘겨도 상한은 늘지 않는다")
    void stopsHoldingAfterLimit() {
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        Instant ends = NOW.plusSeconds(60).plus(HOLD_LIMIT);
        flow(SECOND, orderSheet(), ActionHandoff.open(HandoffNeed.PAYMENT, "TAB", NOW.plusSeconds(60)));
        assertThat(held(first, ends)).as("상한까지").isTrue();
        assertThat(held(first, ends.plusSeconds(1))).as("상한이 지남").isFalse();

        ActionHandoff ended = closed(ends);
        when(ended.at()).thenReturn(NOW.plusSeconds(60));
        flow(SECOND, orderSheet().withPhase(PaymentPhase.STOPPED), ended);
        ConnectorAction second = actions.findById(SECOND).orElseThrow();
        ConnectorAction third = root(13L);
        when(actions.findPaymentRoots(OWNER, CONVERSATION)).thenReturn(List.of(third, second, first));
        flow(13L, orderSheet(), ActionHandoff.open(HandoffNeed.PAYMENT, "TAB", ends));
        assertThat(held(first, ends.plusSeconds(1))).as("화면을 하나 더 넘김").isFalse();
    }


    /** 화면을 열면 내역 읽기를 새로 시작해 기다림 시각도 새로 적는다({@link PaymentFlows#screenOpened}). */
    private void reopenFirst() {
        ConnectorAction first = actions.findById(FIRST).orElseThrow();
        when(first.paymentWaitSince()).thenReturn(NOW);
        when(screens.viewing(OWNER, card(FIRST))).thenReturn(true);
    }


    private void closeFirst() {
        when(screens.viewing(OWNER, card(FIRST))).thenReturn(false);
        continuations.screenClosed(FIRST);
    }


    private boolean held(ConnectorAction first, Instant before) {
        return continuations.lookupHeldSince(first, NOW, before, HOLD_LIMIT);
    }


    private void answerEnds() {
        busy = false;
        List.copyOf(waiting).forEach(Runnable::run);
        waiting.clear();
    }


    private ConnectorAction root(Long id) {
        ConnectorAction row = mock(ConnectorAction.class);
        UUID publicId = card(id);
        when(row.id()).thenReturn(id);
        when(row.userId()).thenReturn(OWNER);
        when(row.conversationId()).thenReturn(CONVERSATION);
        when(row.paymentRootId()).thenReturn(id);
        when(row.publicId()).thenReturn(publicId);
        when(row.productOfferId()).thenReturn(null);
        when(row.paymentWaitSince()).thenReturn(NOW.minusSeconds(60));
        when(actions.findById(id)).thenReturn(Optional.of(row));
        when(actions.findUserIdById(id)).thenReturn(Optional.of(OWNER));
        when(actions.findByIdForUpdate(id)).thenReturn(Optional.of(row));
        when(actions.findByPaymentRootIdOrderByIdAsc(id)).thenReturn(List.of(row));
        return row;
    }


    private static UUID card(Long id) {
        return new UUID(0, id);
    }


    private void handed(Long id) {
        flow(id, orderSheet(), open());
    }


    /** 사람이 마쳐 카드가 닫히고 비서가 내역을 읽을 차례다. */
    private void looking(Long id) {
        flow(id, lookup(id, PaymentEntry.FINISH), closed(NOW.minusSeconds(60)));
    }


    private PaymentFlow lookup(Long id, PaymentEntry entry) {
        UUID lookupId = lookupIds.computeIfAbsent(id, unused -> UUID.randomUUID());
        lookupRoots.put(lookupId, id);
        return orderSheet().lookingUp(new PaymentFlow.Lookup(lookupId, ORDERS, entry, NOW, false));
    }


    private void flow(Long id, PaymentFlow flow, ActionHandoff handoff) {
        ConnectorAction row = actions.findById(id).orElseThrow();
        when(row.handoff()).thenReturn(handoff);
        when(codec.open(row)).thenReturn(Optional.of(flow));
    }


    private static PaymentFlow orderSheet() {
        return PaymentFlow.orderSheet(new PaymentFlow.Scope(null, CONVERSATION), NOW, null);
    }


    private static ActionHandoff open() {
        return ActionHandoff.open(HandoffNeed.PAYMENT, "TAB", NOW.minusSeconds(120));
    }


    private static ActionHandoff closed(Instant at) {
        ActionHandoff handoff = mock(ActionHandoff.class);
        when(handoff.need()).thenReturn(HandoffNeed.PAYMENT);
        when(handoff.closedAt()).thenReturn(at);
        when(handoff.at()).thenReturn(NOW.minusSeconds(120));
        return handoff;
    }
}
