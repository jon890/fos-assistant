package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.port.LoginJudgeBusy;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeUse;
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
        Semaphore slot = new Semaphore(1);
        CountDownLatch refused = new CountDownLatch(1);
        AtomicInteger asked = new AtomicInteger();
        LoginJudge narrow = new LoginJudge(run -> {
            asked.incrementAndGet();
            if (!slot.tryAcquire()) {
                refused.countDown();
                throw new LoginJudgeBusy();
            }
            try {
                refused.await(10, TimeUnit.SECONDS);
                return Optional.of(JudgeDoubles.asksWays(run) ? CODE : STAGE);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } finally {
                slot.release();
            }
        }, JudgeDoubles.THREADS);

        assertThat(narrow.judge(ask(7L, null, JudgeUse.CARD), SCREEN)).isPresent();
        assertThat(asked).hasValue(3);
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
        assertThat(asked).hasValue(4);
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
