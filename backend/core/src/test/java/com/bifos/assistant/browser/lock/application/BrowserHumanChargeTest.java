package com.bifos.assistant.browser.lock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 겹친 읽기가 사람 차지의 마지막 판정을 바꾸는 순서를 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「차례 줄의 바뀜」 이다. */
class BrowserHumanChargeTest {

    private static final Long USER = 7L;

    private final TestClock clock = new TestClock();
    private final UserBrowserRepository browsers = mock(UserBrowserRepository.class);
    private BrowserHumanCharge charge;
    private BrowserTurns turns;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-05T00:00:00Z"));
        charge = new BrowserHumanCharge(browsers, (userId, since, activeAt) -> false, userId -> false, mock(BrowserHumanHold.class), clock);
        BrowserTurnProperties properties = new BrowserTurnProperties(Duration.ofSeconds(20), Duration.ofMinutes(5), Duration.ofMinutes(1),
            Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofMinutes(5));
        turns = new BrowserTurns(charge, (userId, key, human) -> HolderState.ACTIVE, event -> {
        }, LiveProperties.fixed(BrowserTurnProperties.class, properties), clock, mock(BrowserScreenLifecycle.class));
    }


    @Test
    @DisplayName("가져오기 전에 시작한 읽기가 가져온 뒤에 끝나도 사람 차지를 덮지 않아 다른 일이 차례를 받지 못하고, 돌려준 뒤 다시 읽으면 받는다")
    void staleReadDoesNotHideTakeover() {
        store(browser(false));
        charge.refresh(USER);
        UserBrowser before = browser(false);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            // 탭 확인이 가져오기 전의 줄을 읽고 멈춘 사이 가져오기가 커밋되고, 그 사건이 사람 차지를 읽는다. 사람은 바로 화면에 입력한다
            store(browser(true));
            charge.refresh(USER);
            charge.humanInput(USER);
            return Optional.of(before);
        });

        charge.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(turns.holder(USER)).isEmpty();
        assertThat(charge.read(USER).activeAt()).as("버린 읽기가 사람의 입력 시각도 지우지 않는다").isEqualTo(clock.instant());

        store(browser(false));
        turns.refresh(USER);
        assertThat(turns.holder(USER)).contains("turn:1");
    }


    @Test
    @DisplayName("마지막 판정이 없을 때 읽는 사이 사람이 가져가면 버린 옛 값이 아니라 사람 차지를 답한다")
    void firstReadAnswersTakeoverSeenMeanwhile() {
        UserBrowser before = browser(false);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            store(browser(true));
            charge.refresh(USER);
            return Optional.of(before);
        });

        assertThat(charge.known(USER)).map(HumanCharge::human).contains(true);
    }


    @Test
    @DisplayName("돌려주기 전에 시작한 읽기가 돌려준 뒤의 읽기 도중에 끝나 사람 차지를 적어도, 다시 읽어 돌려준 것을 바로 알고 차례를 준다")
    void staleTakeoverDoesNotHideGiveBack() {
        store(browser(true));
        charge.refresh(USER);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            // 돌려준 뒤의 읽기가 도는 사이, 돌려주기 전의 줄을 읽고 멈췄던 탭 확인이 끝난다
            store(browser(true));
            charge.refresh(USER);
            store(browser(false));
            return Optional.of(browser(false));
        });

        charge.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(false);
        assertThat(turns.request(USER, "turn:1", null, false).granted()).isTrue();
    }


    @Test
    @DisplayName("사람 차지가 끝나기 전에 시작한 읽기가 끝난 뒤의 읽기보다 늦게 끝나도 옛 사람 차지로 덮지 않아, 넘겨받은 차례가 남는다")
    void lateHumanReadDoesNotHideRelease() {
        store(browser(true));
        turns.request(USER, "subtask:1", null, true);
        UserBrowser before = browser(true);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            // 앞 실행을 정리하는 훑기가 옛 줄을 읽고 멈춘 사이, 사람 차지가 끝나고 그 뒤의 훑기가 차례를 준다
            store(browser(false));
            turns.refresh(USER);
            return Optional.of(before);
        });

        turns.refresh(USER);

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(false);
        assertThat(turns.usable(USER, "subtask:1")).isTrue();
    }


    @Test
    @DisplayName("트랜잭션이 묶인 읽기가 사람 차지로 읽었으면 도중에 사람 없음이 적혔어도 다시 읽지 않고 사람 차지를 남긴다")
    void boundHumanReadStaysHuman() {
        store(browser(false));
        UserBrowser cached = browser(true);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            store(browser(false));
            charge.refresh(USER);
            store(cached);
            return Optional.of(cached);
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(charge.read(USER).human()).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
    }


    @Test
    @DisplayName("트랜잭션이 묶인 읽기는 다시 읽어도 같은 옛 줄을 받으므로, 도중에 사람이 가져가면 다시 읽지 않고 사람 차지를 남긴다")
    void boundReadKeepsTakeoverInsteadOfRereading() {
        store(browser(false));
        charge.refresh(USER);
        UserBrowser cached = browser(false);
        when(browsers.findByUserId(USER)).thenAnswer(call -> {
            store(browser(true));
            charge.refresh(USER);
            // 같은 영속성 컨텍스트는 다시 읽어도 처음 올린 줄을 돌려준다
            store(cached);
            return Optional.of(cached);
        });
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(charge.read(USER).human()).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(true);
        assertThat(turns.request(USER, "turn:1", null, false).reason()).isEqualTo(BrowserTurnReason.HUMAN);
    }


    @Test
    @DisplayName("돌려주면 그때까지의 화면 입력으로는 로그인 카드가 다시 사람 차지가 되지 않고 카드 기한에 쓸 시각만 남으며, 그 뒤의 새 입력은 지우지 않는다")
    void forgetsInputOnGiveBack() {
        charge = new BrowserHumanCharge(browsers, (userId, since, activeAt) -> activeAt != null, userId -> false, mock(BrowserHumanHold.class), clock);
        store(browser(true));
        charge.refresh(USER);
        charge.humanInput(USER);
        Instant seen = clock.instant();
        store(browser(false));
        assertThat(charge.read(USER).human()).as("앞의 입력 때문에 로그인 카드가 사람 차지다").isTrue();

        clock.advance(Duration.ofSeconds(1));
        charge.humanInput(USER);
        charge.forgetInput(USER, seen);
        assertThat(charge.lastKnown(USER)).as("돌려준 뒤에 들어온 입력은 남는다").map(HumanCharge::human).contains(true);

        charge.forgetInput(USER, clock.instant());
        assertThat(charge.lastKnown(USER)).map(HumanCharge::human).contains(false);
        assertThat(charge.givenBackInputAt(USER)).isEqualTo(clock.instant());
    }


    @ParameterizedTest(name = "가져오기={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("화면에 입력한 가져오기가 끝나면 그 시각을 로그인 카드의 기한에 남기고, 넘기기 카드의 사람 차지가 끝난 것이면 남기지 않는다")
    void keepsInputOnlyWhenTakeoverEnds(boolean taken) {
        AtomicBoolean card = new AtomicBoolean(!taken);
        charge = new BrowserHumanCharge(browsers, (userId, since, activeAt) -> card.get(), userId -> false, mock(BrowserHumanHold.class), clock);
        store(browser(taken));
        assertThat(charge.read(USER).human()).isTrue();
        charge.humanInput(USER);

        card.set(false);
        store(browser(false));

        assertThat(charge.read(USER).human()).isFalse();
        assertThat(charge.givenBackInputAt(USER)).isEqualTo(taken ? clock.instant() : null);
    }


    private void store(UserBrowser browser) {
        // 이미 답을 정한 자리를 다시 정할 때 앞의 답이 돌지 않게 doReturn 을 쓴다
        doReturn(Optional.of(browser)).when(browsers).findByUserId(USER);
    }


    private UserBrowser browser(boolean held) {
        UserBrowser browser = UserBrowser.create(USER, "p7", clock.instant());
        browser.beginStart(clock.instant());
        browser.markRunning("c1", clock.instant());
        ReflectionTestUtils.setField(browser, "id", 11L);
        if (held) {
            ReflectionTestUtils.setField(browser, "humanHeldAt", clock.instant());
        }
        return browser;
    }
}
