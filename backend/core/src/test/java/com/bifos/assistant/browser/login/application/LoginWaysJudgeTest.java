package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.port.LoginJudgeBusy;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeUse;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 단계와 칸, 로그인 방법을 두 실행에 나눠 묻고 합치는 것과 저장한 로그인의 확인이 받은 답을 카드가 이어 쓰는 것을 본다. */
@DisplayName("단계와 로그인 방법을 나눠 묻는 판단")
class LoginWaysJudgeTest {

    private static final LoginScreenDigest SCREEN = screen("아이디 로그인");
    private static final String STAGE = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1, \"passwordField\": 2, \"submit\": 3}";
    private static final String CODE = "{\"paymentScreen\": false, \"ways\": [], \"appCode\": {\"texts\": [1], \"refresh\": null}}";

    private final AtomicInteger stages = new AtomicInteger();
    private final AtomicInteger ways = new AtomicInteger();
    private volatile String stageAnswer = STAGE;
    private volatile String waysAnswer = CODE;
    private final LoginJudge judge = new LoginJudge(run -> {
        boolean asksWays = JudgeDoubles.asksWays(run);
        (asksWays ? ways : stages).incrementAndGet();
        return Optional.ofNullable(asksWays ? waysAnswer : stageAnswer);
    }, JudgeDoubles.THREADS);


    private static LoginScreenDigest screen(String title) {
        return new LoginScreenDigest("https://login.example.com/login", "로그인", 1,
            List.of(new LoginScreenDigest.Text(0, title), new LoginScreenDigest.Text(1, "1234 5678")),
            List.of(new LoginScreenDigest.Element(1, "input", "text", "", "아이디"), new LoginScreenDigest.Element(2, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(3, "button", "submit", "", "로그인")),
            List.of());
    }


    /** 카드의 물음은 저장한 로그인의 확인과 달리 사이트가 비어 있을 수 있다. */
    private static LoginJudgeAsk ask(Long user, String site, JudgeUse use) {
        return new LoginJudgeAsk(user, 11L, false, JudgeQuestion.FIRST, site, null, null, false, null, List.of()).withUse(use);
    }


    private Optional<LoginJudgment> card() {
        return judge.judge(ask(7L, null, JudgeUse.CARD), SCREEN);
    }


    private void savedLogin() {
        judge.judge(ask(7L, "example.com", JudgeUse.SAVED_LOGIN), SCREEN);
    }


    @Test
    @DisplayName("단계와 방법을 차례로 기다리지 않고 함께 묻는다")
    void asksBothAtOnce() {
        CountDownLatch both = new CountDownLatch(2);
        LoginJudge together = new LoginJudge(run -> {
            both.countDown();
            try {
                return both.await(10, TimeUnit.SECONDS) ? Optional.of(JudgeDoubles.asksWays(run) ? CODE : STAGE) : Optional.empty();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }, JudgeDoubles.THREADS);

        assertThat(together.judge(ask(7L, null, JudgeUse.CARD), SCREEN)).as("한쪽이 끝나야 다른 쪽을 물으면 빈 값이다").isPresent();
    }


    @Test
    @DisplayName("저장한 로그인을 확인하며 받은 답을 같은 화면의 카드가 이어 써서 방법만 새로 묻고, 카드가 다시 판단하면 단계도 새로 묻는다")
    void cardTakesSavedLoginAnswerOnce() {
        savedLogin();
        assertThat(card()).map(LoginJudgment::stage).contains(JudgeStage.CREDENTIALS);
        assertThat(List.of(stages.get(), ways.get())).as("단계, 방법을 물은 횟수").containsExactly(1, 1);

        card();
        assertThat(List.of(stages.get(), ways.get())).as("다시 판단한 뒤").containsExactly(2, 2);
    }


    @Test
    @DisplayName("화면의 글이 다르거나 다른 사용자이거나 앞 고르기가 막힌 까닭을 더한 물음이면 저장한 로그인의 확인이 받은 답을 쓰지 않는다")
    void doesNotTakeOtherAnswer() {
        savedLogin();
        judge.judge(ask(7L, null, JudgeUse.CARD), screen("다른 안내"));
        judge.judge(ask(8L, null, JudgeUse.CARD), SCREEN);
        judge.judge(ask(7L, null, JudgeUse.CARD).withBlocked(Map.of("reason", "element_missing")), SCREEN);

        assertThat(stages).hasValue(4);
    }


    @Test
    @DisplayName("저장한 로그인의 확인이 로그인 화면이 아니라고 답했으면 카드는 그 답을 쓰지 않고 새로 묻는다")
    void doesNotKeepNotLogin() {
        stageAnswer = "{\"login\": false}";
        savedLogin();
        stageAnswer = STAGE;

        assertThat(card()).map(LoginJudgment::login).contains(true);
        assertThat(stages).hasValue(2);
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "코드가 보입니다")
    @DisplayName("방법의 답을 받지 못했거나 그 답이 JSON 이 아니면 판단 실패로 두고, 다시 판단할 때는 받아 둔 단계의 답에 방법만 새로 물어 합친다")
    void retriesOnlyWaysAfterWaysFailure(String broken) {
        waysAnswer = broken;
        assertThat(card()).isEmpty();
        waysAnswer = CODE;

        assertThat(card()).isPresent();
        assertThat(List.of(stages.get(), ways.get())).containsExactly(1, 2);
    }


    @Test
    @DisplayName("사용자의 실행 자리가 하나만 남아 함께 물은 것 하나가 거절되면, 다른 쪽이 끝난 뒤 거절된 것을 이어서 묻는다")
    void asksInTurnWhenOnlyOneSlotIsFree() {
        AtomicInteger asked = new AtomicInteger();

        assertThat(oneSlot(asked, 0).judge(ask(7L, null, JudgeUse.CARD), SCREEN)).isPresent();
        assertThat(asked).hasValue(3);
    }


    @Test
    @DisplayName("거절된 물음을 기다리는 사이 카드를 그만뒀으면 그 물음을 새로 시작하지 않는다")
    void stoppedCardDoesNotAskAgain() {
        AtomicInteger asked = new AtomicInteger();

        assertThat(oneSlot(asked, 0).judge(ask(7L, null, JudgeUse.CARD), SCREEN, () -> true)).isEmpty();
        assertThat(asked).hasValue(2);
    }


    @Test
    @DisplayName("먼저 돌던 물음이 멈춰 답을 받지 못했으면, 카드가 닫혔다는 표시가 아직 없어도 거절된 물음을 새로 시작하지 않는다")
    void doesNotAskRefusedAfterRunningOneStopped() {
        AtomicInteger asked = new AtomicInteger();
        CountDownLatch refused = new CountDownLatch(1);
        LoginJudge stopping = new LoginJudge(run -> {
            if (asked.incrementAndGet() > 1) {
                refused.countDown();
                throw new LoginJudgeBusy();
            }
            try {
                refused.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return Optional.empty();
        }, JudgeDoubles.THREADS);

        assertThat(stopping.judge(ask(7L, null, JudgeUse.CARD), SCREEN)).isEmpty();
        assertThat(asked).hasValue(2);
    }


    @Test
    @DisplayName("거절된 물음까지 합쳐 판단 하나의 시간 상한을 넘으면 답을 기다리지 않고 판단 실패로 끝낸다")
    void asksInTurnWithinOneLimit() {
        AtomicInteger asked = new AtomicInteger();
        LoginJudge slow = oneSlot(asked, 5_000);
        slow.limit = Duration.ofMillis(300);
        long started = System.nanoTime();

        assertThat(slow.judge(ask(7L, null, JudgeUse.CARD), SCREEN)).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    }


    /** 한 번에 하나만 도는 판단이다. 함께 온 둘째는 거절하고, 거절된 뒤 다시 온 물음에는 {@code lateMs} 뒤에 답한다. */
    private static LoginJudge oneSlot(AtomicInteger asked, long lateMs) {
        Semaphore slot = new Semaphore(1);
        CountDownLatch refused = new CountDownLatch(1);
        return new LoginJudge(run -> {
            boolean again = asked.incrementAndGet() > 2;
            if (!slot.tryAcquire()) {
                refused.countDown();
                throw new LoginJudgeBusy();
            }
            try {
                refused.await(10, TimeUnit.SECONDS);
                Thread.sleep(again ? lateMs : 0);
                return Optional.of(JudgeDoubles.asksWays(run) ? CODE : STAGE);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } finally {
                slot.release();
            }
        }, JudgeDoubles.THREADS);
    }


    @Test
    @DisplayName("방법의 답이 결제 화면이면 단계의 답이 고른 이어 가기 단추를 누를 것으로 남기지 않는다")
    void paymentInWaysAnswerDropsAuto() {
        stageAnswer = "{\"login\": true, \"stage\": \"credentials\", \"buttons\": [{\"n\": 3, \"use\": \"continue\"}], \"auto\": 3}";
        waysAnswer = "{\"paymentScreen\": false, \"ways\": []}";
        assertThat(card()).map(found -> found.flow().auto()).as("결제 화면이 아니면 누를 단추가 남는다").contains(3);

        waysAnswer = "{\"paymentScreen\": true}";
        assertThat(card().orElseThrow().flow().auto()).isNull();
    }


    @Test
    @DisplayName("보이는 글과 칸이 같아도 요소 번호가 밀린 화면이면 저장한 로그인의 확인이 받은 답을 쓰지 않고 새로 묻는다")
    void doesNotTakeAnswerOfShiftedNumbers() {
        savedLogin();
        LoginScreenDigest shifted = new LoginScreenDigest(SCREEN.url(), SCREEN.title(), SCREEN.timeOrigin(), SCREEN.texts(),
            List.of(new LoginScreenDigest.Element(2, "input", "text", "", "아이디"), new LoginScreenDigest.Element(3, "input", "password", "", "비밀번호"),
                new LoginScreenDigest.Element(4, "button", "submit", "", "로그인")),
            List.of());
        assertThat(shifted.fingerprint()).as("지문은 번호가 달라도 같다").isEqualTo(SCREEN.fingerprint());

        judge.judge(ask(7L, null, JudgeUse.CARD), shifted);

        assertThat(stages).hasValue(2);
    }


    @Test
    @DisplayName("저장한 로그인의 확인이 넣을 칸도 간편 로그인 단추도 고르지 않은 답을 받았으면 카드에 넘기지 않고 카드가 새로 묻는다")
    void doesNotKeepAnswerWithNothingToShow() {
        stageAnswer = "{\"login\": true, \"stage\": \"credentials\", \"providers\": [], \"buttons\": [{\"n\": 3, \"use\": \"continue\"}]}";
        savedLogin();
        stageAnswer = "{\"login\": true, \"stage\": \"credentials\", \"providers\": [{\"n\": 3, \"site\": \"example.org\"}]}";

        assertThat(card().orElseThrow().providers()).as("새로 받은 답의 간편 로그인 단추").hasSize(1);
        assertThat(stages).hasValue(2);
    }


    @ParameterizedTest
    @ValueSource(strings = {"로그인 화면입니다", "{\"login\": true, \"stage\": \"credentials\", \"passwordField\": 3}"})
    @DisplayName("저장한 로그인의 확인이 받은 답이 깨졌거나 화면의 칸과 맞지 않으면 카드에 넘기지 않는다")
    void doesNotKeepRejectedAnswer(String rejected) {
        stageAnswer = rejected;
        savedLogin();
        stageAnswer = STAGE;

        assertThat(card()).isPresent();
        assertThat(stages).hasValue(2);
    }


    @Test
    @DisplayName("카드가 코드나 QR 을 보인 뒤에 방법의 답을 받지 못하면, 확인 단추가 남았을 수 있어 끝난 로그인이라는 답을 쓰지 않고 판단 실패로 둔다")
    void doesNotEndWithoutWaysAfterCode() {
        stageAnswer = "{\"login\": false, \"done\": true}";
        waysAnswer = null;
        LoginJudgeAsk shown = ask(7L, null, JudgeUse.CARD).withOnPhone(true);

        assertThat(judge.judge(shown, SCREEN)).isEmpty();
        assertThat(judge.judge(shown.withChosenWay(WayKind.CODE), SCREEN)).isEmpty();
        waysAnswer = "{\"paymentScreen\": false, \"ways\": []}";
        assertThat(judge.judge(shown, SCREEN)).map(found -> found.flow().done()).contains(true);
    }


    @Test
    @DisplayName("실행 자리가 하나도 없으면 되풀이하지 않고 판단 실패로 끝낸다")
    void failsWhenNoSlotIsFree() {
        AtomicInteger asked = new AtomicInteger();
        LoginJudge full = new LoginJudge(run -> {
            asked.incrementAndGet();
            throw new LoginJudgeBusy();
        }, JudgeDoubles.THREADS);

        assertThat(full.judge(ask(7L, null, JudgeUse.CARD), SCREEN)).isEmpty();
        assertThat(asked).hasValue(2);
    }


    @Test
    @DisplayName("방법의 답을 받지 못해도 로그인 화면이 아니라는 답은 쓰고, 단계의 답을 받지 못하면 판단 실패다")
    void usesNotLoginWithoutWays() {
        stageAnswer = "{\"login\": false}";
        waysAnswer = null;
        assertThat(card()).contains(LoginJudgment.notLogin());

        stageAnswer = null;
        waysAnswer = CODE;
        assertThat(card()).isEmpty();
    }
}
