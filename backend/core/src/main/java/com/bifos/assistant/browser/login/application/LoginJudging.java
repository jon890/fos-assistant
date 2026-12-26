package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.domain.ConsentWords;
import com.bifos.assistant.browser.login.domain.JudgeKeys;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.AccountItems;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.JudgeUse;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 카드의 상태를 판단 결과로 채운다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 「PR8 단계와 카드」).
 *
 * <p>카드를 읽을 때 지금 화면의 지문에 판단이 없으면 뒤에서 판단을 시작하고 {@code JUDGING} 을 돌려준다. 같은 문서에서 앞서 보인 판단이 있으면 새 판단이 끝날
 * 때까지 그 카드를 그대로 돌려 입력하던 칸이 사라지지 않게 한다(rule-61). 판단 실패와 호출 상한은 {@code UNKNOWN} 과 큰 화면 단추다. 다음 칸은
 * 판단의 상태({@link JudgeStatus})로만 고른다. 로그인이 끝났는지도 판단만 정하고, 주소나 입력 칸 수로 다시 판정하지 않는다(docs/features/browser/
 * in-chat-login/flow.md 의 「로그인 고리」). 뒤 따라가기({@link #cardNow})는 앞서 시작한 판단의 답을 지금 화면에 적용할지만 정한다. 탭이나 문서가 바뀌었거나
 * 로그인에 쓰는 칸이 새로 생겼으면 답을 버리고 다시 판단한다. 나머지 버리는 조건과 끝이라는 답을 한 번 더 확인하는 조건은 design.md 의 "뒤 따라가기" 표가
 * 갖는다({@link #applyFollowed}). 판단을 부를 실행을 모르거나 화면 요약을 읽지 못하면 판정 식 카드를 그대로 둔다. 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginJudging {

    /** 동의 카드에 보일 항목 글의 상한이다. */
    private static final int MAX_CONSENT_ITEMS = 10;
    /** 판단이 화면이 넘어가는 중이라고 연달아 답할 때 기다리는 상한이다. */
    static final Duration MOVING_LIMIT = Duration.ofSeconds(15);
    /** 넣기 직전에 판단을 기다리는 상한이다. 판단 실행의 상한(30초)보다 조금 길다. */
    private static final Duration WAIT = Duration.ofSeconds(32);

    private final LoginScreens elements;
    private final LoginJudge judge;
    private final LoginCards cards;
    private final BackgroundTasks tasks;
    private final AccountPicks picks;
    private final BrowserLoginDriver driver;
    private final Clock clock;


    /**
     * 판정 식으로 만든 카드({@code formState})를 그 탭의 판단으로 바꾼다. 광고처럼 글이 계속 바뀌는 화면에서도 카드가 서도록, 판단하는 사이 지문이 바뀌었어도 앞서
     * 시작한 판단의 답을 {@link #applyFollowed} 의 확인을 거쳐 쓴다. 보인 카드가 지금 화면에도 맞으면 지문이 1초 그대로일 때만 다시 판단한다. 호출 상한에
     * 닿아도 보인 카드의 입력 칸이 지금 화면에 있으면 그 카드를 남긴다.
     *
     * @param tab 판단할 탭. 로그인 탭이 없으면 멈춘 탭이다
     * @param form 판정 식이 읽은 화면. 읽지 못했으면 null 이다
     * @param after 넣거나 누른 뒤의 화면인가. 참이면 판정 식이 이미 화면이 그대로이기를 기다렸으니 1초를 다시 기다리지 않고 앞 카드도 돌려주지 않는다
     */
    LoginCardState card(LoginEntry entry, String tab, LoginForm form, LoginCardState formState, boolean after) {
        return judged(entry, tab, form, formState, digest -> judgedCard(entry, tab, digest, formState, after));
    }


    /** 판정 식으로 읽은 화면이 없는 {@link #card(LoginEntry, String, LoginForm, LoginCardState, boolean)} 이다. */
    LoginCardState card(LoginEntry entry, String tab, LoginCardState formState, boolean after) {
        return card(entry, tab, null, formState, after);
    }


    /** 새로 판단하지 않고 판정 식이 읽은 화면({@code form})의 칸을 그대로 보일 카드다. 옮겨 간 다른 사이트의 칸은 {@link #card} 와 같이 가린다. */
    LoginCardState formCard(LoginEntry entry, LoginForm form, LoginCardState formState) {
        return unjudged(entry, form.host(), formState);
    }


    /** 판단하지 못한 화면의 판정 식 카드다. 값을 받으면 안 되는 계정 화면이면 칸 대신 화면 열기를 보인다. */
    private static LoginCardState unjudged(LoginEntry entry, String host, LoginCardState formState) {
        boolean hidden = entry.provider != null && !entry.finished && !formState.fields().isEmpty() && entry.provider.notFresh();
        return LoginCards.movedAway(entry, host, hidden ? unknown(entry, formState) : formState);
    }


    /**
     * 화면 요약을 읽어 {@code judge} 로 카드를 만든다. 카드에 보일 화면의 칸은 모두 여기나 {@link #formCard} 를 거치므로, 옮겨 간 다른 사이트의 칸을 가리는 비교
     * ({@link LoginCards#movedAway})도 이 클래스에서만 한다. 칸을 정한 화면의 호스트로 비교하고, 요약을 읽지 않았으면 판정 식이 읽은 화면의 호스트로 한다.
     */
    private LoginCardState judged(LoginEntry entry, String tab, LoginForm form, LoginCardState formState,
        Function<LoginScreenDigest, LoginCardState> judge) {
        String formHost = form == null ? null : form.host();
        if (!judgeable(entry) || entry.finished || formState.step() == LoginStep.DONE) {
            return unjudged(entry, formHost, formState);
        }
        if (entry.dialogOpen) {
            // 닫지 않은 확인 창이 떠 있다. 사람이 고를 답이 있어 요약을 읽지 않고 원격 화면으로 보인다
            return LoginCards.movedAway(entry, formHost, unknown(entry, formState));
        }
        Optional<LoginScreenDigest> read = elements.digest(entry.browserKey, tab);
        if (read.isEmpty()) {
            return unjudged(entry, formHost, formState);
        }
        LoginScreenDigest digest = entry.withDialog(read.get());
        entry.ways.live = digest;
        try {
            return LoginCards.movedAway(entry, digest.host(), judge.apply(digest));
        } finally {
            entry.ways.live = null;
        }
    }


    private LoginCardState judgedCard(LoginEntry entry, String tab, LoginScreenDigest digest, LoginCardState formState, boolean after) {
        String print = printOf(entry, digest);
        // 앞서 실패한 화면이면 다시 판단한다. 정한 횟수까지 실패했으면 그 실패가 남아 큰 화면 열기다
        entry.judges.retry(print);
        Optional<JudgeSlot.Result> found = entry.judges.result(print);
        if (found.isEmpty() && !after) {
            Optional<LoginCardState> earlier = earlier(entry, digest, tab, formState);
            if (earlier.isPresent()) {
                return earlier.get();
            }
        }
        if (found.isEmpty() && LoginWayChoices.narrow(entry)) {
            print = printOf(entry, digest);
            found = entry.judges.result(print);
        }
        if (found.isEmpty()) {
            Instant now = clock.instant();
            JudgeSlot.Start start = after ? entry.judges.begin(print, now, false)
                : entry.judges.beginChanging(print, shownFits(entry, digest, tab) ? null : digest.formPrint(), shownSame(entry, digest, tab), now);
            if (start == JudgeSlot.Start.STARTED) {
                startJudging(entry, tab, digest, print);
                entry.started = new LoginEntry.StartedJudging(print, entry.presses, tab);
                found = entry.judges.result(print);
            } else if (start == JudgeSlot.Start.LIMIT) {
                return !after && shownInputsKept(entry, digest, tab) ? state(entry, tab, entry.shown, formState) : failed(entry, formState);
            }
        }
        if (found.isEmpty()) {
            JudgeSlot.Result shown = entry.shown;
            // 판단에 실패해 다시 판단하는 동안에는 이미 지나간 화면의 카드를 더 보이지 않는다
            if (!after && shown != null && !entry.judges.failedBefore(print) && tab.equals(entry.shownTab)
                && shown.digest().timeOrigin() == digest.timeOrigin()) {
                return state(entry, tab, shown, formState);
            }
            return judgingState(formState);
        }
        if (entry.started != null && entry.started.print().equals(print)) {
            entry.started = null;
        }
        if (!after && found.get().judgment() == null && entry.judges.limited() && shownInputsKept(entry, digest, tab)) {
            // 상한을 채운 판단이 실패했다. 다시 판단할 수 없으니 실패로 덮지 않고 입력하던 칸을 남긴다
            return state(entry, tab, entry.shown, formState);
        }
        return apply(entry, tab, found.get(), formState);
    }


    /**
     * 앞서 뒤에서 시작한 판단이 끝났고 그사이 지문이 바뀌었으면, 그 답을 지금 화면에 맞춰 본 카드다. 답은 한 번만 본다. 쓸 답이 없거나 버렸으면 빈 값이고, 부르는
     * 쪽이 지금 화면의 판단을 이어서 시작한다.
     */
    private Optional<LoginCardState> earlier(LoginEntry entry, LoginScreenDigest digest, String tab, LoginCardState formState) {
        LoginEntry.StartedJudging started = entry.started;
        if (started == null) {
            return Optional.empty();
        }
        Optional<JudgeSlot.Result> result = entry.judges.result(started.print());
        if (result.isEmpty()) {
            return Optional.empty();
        }
        entry.started = null;
        if (started.presses() != entry.presses || !started.tab().equals(tab) || !sameDocument(result.get().digest(), digest)) {
            return Optional.empty();
        }
        JudgeSlot.Result shown = entry.shown;
        LoginJudgment judgment = result.get().judgment();
        if (judgment == null && shownInputsKept(entry, digest, tab)) {
            // 지나간 지문의 판단이 실패했다. 입력하던 칸을 실패로 덮지 않는다
            return Optional.empty();
        }
        if (judgment != null && LoginJudgment.statusOf(judgment, mayEnd(entry)) == JudgeStatus.MOVING && shownFits(entry, digest, tab)) {
            // 넘어가는 중이 길어 큰 화면 열기로 둔 사이 끝난 판단이다. 같은 답이라 기다림을 처음부터 다시 세지 않는다
            return Optional.empty();
        }
        LoginCardState card = applyFollowed(entry, digest, tab, started.print(), result.get(), formState);
        // 답을 쓰지 않았으면 보이던 카드를 판단 중으로 덮지 않는다
        return entry.shown == shown ? Optional.empty() : Optional.of(card);
    }


    /**
     * 카드에 보인 판단이 지금 화면에도 맞는가. 같은 탭의 같은 문서이고 로그인에 쓰는 칸과 판단이 고른 칸, 누를 곳이 그대로일 때다. 참이면 글과 광고만 바뀐 것이라
     * 지문이 1초 그대로일 때만 다시 판단한다. 넘어가는 중이라는 답은 다시 물어야 하므로 {@link #MOVING_LIMIT} 이 지난 뒤에만, 판단 실패는 정한 횟수를 다 쓴 뒤에만 맞는 것으로 본다.
     */
    private boolean shownFits(LoginEntry entry, LoginScreenDigest digest, String tab) {
        JudgeSlot.Result shown = entry.shown;
        if (shown == null || !tab.equals(entry.shownTab) || !sameDocument(shown.digest(), digest) || digest.hasNewLoginInput(shown.digest())) {
            return false;
        }
        LoginJudgment judgment = shown.judgment();
        if (judgment == null) {
            return entry.followFailures >= JudgeSlot.MAX_FAILURES;
        }
        if (LoginJudgment.statusOf(judgment, mayEnd(entry)) == JudgeStatus.MOVING) {
            return printOf(entry, shown.digest()).equals(entry.movingStuck);
        }
        return digest.keepsInputs(shown.digest(), chosenInputs(judgment)) && digest.keepsElements(shown.digest(), chosenTargets(judgment));
    }


    /**
     * 카드에 보인 판단이 같은 탭의 같은 문서의 것이고 그 문서의 로그인에 쓰는 칸이 그대로인가. {@link #shownFits} 와 달리 누를 곳의 번호가 밀린 것은 보지 않는다.
     * 판단이 없거나 넘어가는 중인 카드는 거짓이다.
     */
    private static boolean shownSame(LoginEntry entry, LoginScreenDigest digest, String tab) {
        JudgeSlot.Result shown = entry.shown;
        return shown != null && shown.judgment() != null && tab.equals(entry.shownTab) && sameDocument(shown.digest(), digest)
            && LoginJudgment.statusOf(shown.judgment(), mayEnd(entry)) != JudgeStatus.MOVING && !digest.hasNewLoginInput(shown.digest())
            && digest.keepsInputs(shown.digest(), chosenInputs(shown.judgment()));
    }


    /**
     * 카드에 보인 입력 칸이 지금 화면에 그대로 있어, 더 판단하지 못해도 그 카드를 남겨도 되는가. 누르거나 넣을 때 그 요소를 화면에서 다시 확인하므로 단추 번호가
     * 밀린 것은 보지 않는다. 휴대폰 승인이나 계정 고르기처럼 입력 칸이 없는 카드는 화면이 넘어갔는지 알 수 없어 거짓이다.
     */
    private static boolean shownInputsKept(LoginEntry entry, LoginScreenDigest digest, String tab) {
        return shownSame(entry, digest, tab) && !chosenInputs(entry.shown.judgment()).isEmpty();
    }


    /**
     * 로그인을 낸 뒤의 따라가기가 보는 카드다. 판단은 {@link #card} 처럼 뒤에서 돌려 잠금을 쥔 채 모델을 기다리지 않는다. 대신 앞서 시작한 판단의 결과를
     * 화면 글이 그사이 바뀌었어도 적용한다. 지문이 같은 결과만 쓰면 판단하는 동안 글이 바뀌는 화면에서는 끝내 적용되지 않는다. 어느 답이든 누르기 차례와 탭이 같고
     * 지금도 같은 주소의 같은 문서일 때만 적용한다. 아니면 버리고 지금 화면을 다시 판단한다. 같은 문서 안의 확인은 {@link #applyFollowed} 가 한다.
     */
    LoginCardState cardNow(LoginEntry entry, String tab, LoginForm form, LoginCardState formState) {
        return judged(entry, tab, form, formState, digest -> followedCard(entry, tab, digest, formState));
    }


    private LoginCardState followedCard(LoginEntry entry, String tab, LoginScreenDigest digest, LoginCardState formState) {
        LoginEntry.StartedJudging started = entry.started;
        if (started != null && started.presses() == entry.presses && started.tab().equals(tab)) {
            Optional<JudgeSlot.Result> earlier = entry.judges.result(started.print());
            if (earlier.isPresent()) {
                entry.started = null;
                if (sameDocument(earlier.get().digest(), digest)) {
                    return applyFollowed(entry, digest, tab, started.print(), earlier.get(), formState);
                }
            } else if (entry.judges.running()) {
                return judgingState(formState);
            }
        }
        String print = printOf(entry, digest);
        entry.judges.retry(print);
        Optional<JudgeSlot.Result> found = entry.judges.result(print);
        if (found.isEmpty()) {
            JudgeSlot.Start start = entry.judges.begin(print, clock.instant(), false);
            if (start == JudgeSlot.Start.LIMIT) {
                return failed(entry, formState);
            }
            if (start == JudgeSlot.Start.STARTED) {
                startJudging(entry, tab, digest, print);
                entry.started = new LoginEntry.StartedJudging(print, entry.presses, tab);
                found = entry.judges.result(print);
            }
        }
        if (found.isEmpty()) {
            return judgingState(formState);
        }
        entry.started = null;
        return applyFollowed(entry, digest, tab, print, found.get(), formState);
    }


    /**
     * 뒤 따라가기가 찾은 판단을 적용한다. 부르는 쪽이 같은 탭과 누르기 차례의 같은 문서인지 이미 봤다. 같은 문서 안에서도 단계가 넘어갈 수 있어 어떤 답을 언제
     * 버리는지는 docs/features/browser/in-chat-login/design.md 의 「PR11 접힌 줄과 서버 단계」 표가 갖는다.
     */
    private LoginCardState applyFollowed(LoginEntry entry, LoginScreenDigest now, String tab, String print, JudgeSlot.Result result,
        LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        if (entry.failurePresses != entry.presses) {
            entry.failurePresses = entry.presses;
            entry.followFailures = 0;
            entry.doneDocument = null;
        }
        if (judgment == null) {
            if (++entry.followFailures < JudgeSlot.MAX_FAILURES && !entry.judges.limited()) {
                return judgingState(formState);
            }
            return apply(entry, tab, result, formState);
        }
        entry.followFailures = 0;
        LoginScreenDigest judged = result.digest();
        String doneBefore = entry.doneDocument;
        entry.doneDocument = null;
        if (now.hasNewLoginInput(judged)) {
            return discard(entry, print, formState);
        }
        if (LoginJudgment.statusOf(judgment, mayEnd(entry)) != JudgeStatus.DONE) {
            return now.keepsInputs(judged, chosenInputs(judgment)) && now.keepsElements(judged, chosenTargets(judgment))
                ? apply(entry, tab, result, formState) : discard(entry, print, formState);
        }
        String document = tab + "|" + now.url() + "|" + now.timeOrigin();
        if (!document.equals(doneBefore) && !now.fingerprint().equals(judged.fingerprint())) {
            entry.doneDocument = document;
            return judgingState(formState);
        }
        return apply(entry, tab, result, formState);
    }


    /**
     * 답을 버리고 지금 화면을 다시 판단하게 한다. 지문은 숫자와 요소 번호를 빼므로 화면이 달라도 같을 수 있어, 저장한 답을 지우지 않으면 같은 답을 꺼내 또
     * 버린다.
     */
    private LoginCardState discard(LoginEntry entry, String print, LoginCardState formState) {
        entry.judges.forget(print);
        return judgingState(formState);
    }


    /** 답이 실제로 고른 입력 칸의 번호다. */
    private static List<Integer> chosenInputs(LoginJudgment judgment) {
        return Stream.of(judgment.username(), judgment.password(), judgment.code(), judgment.answer(),
            judgment.captcha() == null ? null : judgment.captcha().field()).filter(Objects::nonNull).toList();
    }


    /**
     * 답이 고른, 누를 요소와 그림 요소의 번호다. 누를 때 다시 찾는 유지 선택({@code keep})과 간편 로그인({@code providers}), 값을 넣기 직전에 다시 찾는 제출
     * 단추는 뺀다. 다시 보내기는 {@code resend} 로 고른 번호만 뺀다. 같은 단추를 {@code buttons} 나 {@code codeRequests} 로도 골랐으면 비교한다.
     */
    private static List<Integer> chosenTargets(LoginJudgment judgment) {
        List<Integer> targets = new ArrayList<>(judgment.codeRequests());
        targets.add(judgment.flow().auto());
        targets.addAll(judgment.accounts());
        judgment.buttons().forEach(button -> targets.add(button.n()));
        if (judgment.consent() != null) {
            targets.add(judgment.consent().allow());
        }
        if (judgment.captcha() != null) {
            targets.add(judgment.captcha().image());
            targets.add(judgment.captcha().refresh());
        }
        judgment.ways().options().forEach(option -> targets.add(option.press()));
        targets.add(judgment.ways().refresh());
        targets.add(judgment.ways().qr());
        if (judgment.ways().confirm() != null) {
            targets.add(judgment.ways().confirm().n());
        }
        return targets;
    }


    private static boolean sameDocument(LoginScreenDigest judged, LoginScreenDigest now) {
        return judged.url().equals(now.url()) && judged.timeOrigin() == now.timeOrigin();
    }


    private LoginCardState apply(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        entry.shown = result;
        entry.shownTab = tab;
        // 사람이 풀어야 하는 화면이면 같은 탭에 새 카드가 설 때 아이디 칸 대신 이 화면을 먼저 알린다(사용자 결정 2026-12-16)
        cards.judged(entry.browserKey, tab, result.judgment());
        return state(entry, tab, result, formState);
    }


    /** 그 탭의 화면 요약을 읽어 {@link #now} 로 판단한다. 요약을 읽지 못하면 빈 값이다. */
    Optional<JudgeSlot.Result> nowOn(LoginEntry entry, String tab) {
        return elements.digest(entry.browserKey, tab).flatMap(digest -> {
            Optional<JudgeSlot.Result> result = now(entry, digest);
            result.map(JudgeSlot.Result::judgment).ifPresent(found -> note(entry, tab, digest, found));
            return result;
        });
    }


    /**
     * 그 화면의 판단을 지금 받는다. 값을 넣기 직전에 카드가 보인 판단을 그 화면으로 옮기지 못했을 때 쓴다. 다른 판단이 돌고 있으면 끝나기를 기다린다.
     *
     * @return 판단 결과. 판단을 부를 실행을 모르거나, 호출 상한이거나, 기다림이 끝나도 없으면 빈 값이다
     */
    Optional<JudgeSlot.Result> now(LoginEntry entry, LoginScreenDigest read) {
        LoginScreenDigest digest = entry.withDialog(read);
        String print = printOf(entry, digest);
        if (judgeable(entry)) {
            entry.judges.retry(print);
        }
        Optional<JudgeSlot.Result> found = entry.judges.result(print);
        if (found.isPresent() || !judgeable(entry)) {
            return found;
        }
        try {
            if (entry.judges.begin(print, clock.instant(), false) != JudgeSlot.Start.STARTED) {
                entry.judges.await(print, WAIT);
                if (entry.judges.begin(print, clock.instant(), false) != JudgeSlot.Start.STARTED) {
                    return entry.judges.result(print);
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        Optional<LoginJudgment> judged = Optional.empty();
        LoginJudgeAsk ask = ask(entry, digest);
        logScreen(entry, ask, print);
        try {
            judged = judge(entry, ask, digest);
        } finally {
            entry.judges.end(print, new JudgeSlot.Result(judged.orElse(null), digest, clock.instant(), digest.masked(ask.held())));
        }
        return entry.judges.result(print);
    }


    /**
     * 판단이 고른 칸에 값을 넣지 못해 그 까닭을 맥락으로 더해 지금 화면을 다시 판단한다. 다른 판단과 같은 판단 자리에서 호출 수를 세어 진행 기록의 상한(설계
     * DECISION36)을 넘지 않고, 도는 판단이 있으면 끝나기를 기다린다. 결과는 막힌 까닭을 붙인 따로 된 열쇠에 두어 같은 화면의 앞 판단을 덮지 않는다. 값을 넣기
     * 전의 다시 고르기라 제출 횟수는 늘지 않는다.
     *
     * @param blocked 앞 고르기가 막힌 까닭. 값과 화면 글이 없는 짧은 칸만 담는다
     * @param typed 이번 누르기에서 받은 값. 진행 기록이 아직 쥐지 않았으므로 화면 요약에서 함께 가린다
     * @return 판단 결과. 판단을 부를 실행을 모르거나, 호출 상한이거나, 판단이 실패하면 빈 값이다
     */
    Optional<JudgeSlot.Result> again(LoginEntry entry, LoginScreenDigest read, Map<String, Object> blocked, List<String> typed) {
        if (!judgeable(entry)) {
            return Optional.empty();
        }
        LoginScreenDigest digest = entry.withDialog(read);
        String print = printOf(entry, digest) + "#again:" + blocked;
        try {
            JudgeSlot.Start start = entry.judges.begin(print, clock.instant(), false);
            if (start == JudgeSlot.Start.RUNNING) {
                entry.judges.await(print, WAIT);
                start = entry.judges.begin(print, clock.instant(), false);
            }
            if (start != JudgeSlot.Start.STARTED) {
                return start == JudgeSlot.Start.DONE ? entry.judges.result(print).filter(result -> result.judgment() != null) : Optional.empty();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        List<String> held = new ArrayList<>(held(entry));
        held.addAll(typed);
        LoginJudgeAsk ask = ask(entry, digest).withHeld(held).withBlocked(blocked);
        Optional<LoginJudgment> judged = Optional.empty();
        try {
            judged = judge(entry, ask, digest);
        } finally {
            entry.judges.end(print, new JudgeSlot.Result(judged.orElse(null), digest, clock.instant(), digest.masked(ask.held())));
        }
        return entry.judges.result(print).filter(result -> result.judgment() != null);
    }


    /** 모델에게 묻는다. 카드의 모든 판단이 여기를 지난다. 화면이 그사이 바뀌어 카드에 보이지 않을 답이라도 사이트가 막았다는 판단은 남긴다. */
    private Optional<LoginJudgment> judge(LoginEntry entry, LoginJudgeAsk ask, LoginScreenDigest digest) {
        Instant asked = clock.instant();
        Optional<LoginJudgment> judged = judge.judge(ask, digest, () -> entry.ended);
        judged.ifPresent(judgment -> entry.judgedPassword(judgment, digest, asked));
        if (judged.filter(judgment -> judgment.login() && judgment.blocked()).isPresent()) {
            cards.siteBlocked(entry);
        }
        return judged;
    }


    /** 판단할 수 있는 기록인가. 판단을 부를 실행이 있어야 한다. 저장값을 넣은 흐름도 넣은 아이디를 가려 판단한다({@link LoginEntry#savedUsername}). */
    private static boolean judgeable(LoginEntry entry) {
        return entry.judgeOrigin != null;
    }


    /** 카드에 보인 판단의 간편 로그인 선택지다. {@link #offered} 의 카드 선택지다. */
    static List<LoginCardState.Choice> providers(LoginEntry entry, JudgeSlot.Result result) {
        return offered(entry, result).stream().map(OfferedProvider::choice).toList();
    }


    /**
     * 판단의 간편 로그인 단추와 판단이 그 단추에 정한 제공자 등록 도메인이다. 이름은 제공자 사이트의 이름표이고, 글이 비었거나 저장 상한을 넘는 단추는
     * 뺀다. 번호는 그 판단을 보인 탭과 문서, 요소로 만들어 고를 때 이 목록에서만 찾는다.
     */
    static List<OfferedProvider> offered(LoginEntry entry, JudgeSlot.Result result) {
        List<OfferedProvider> found = new ArrayList<>();
        LoginJudgment judgment = result == null ? null : result.judgment();
        if (judgment == null || !judgment.login()) {
            return found;
        }
        LoginScreenDigest digest = result.digest();
        for (LoginJudgment.Provider provider : judgment.providers()) {
            digest.element(provider.n()).map(LoginScreenDigest.Element::label)
                .filter(label -> !label.isEmpty() && label.length() <= LoginMethod.MAX_TEXT
                    && found.stream().noneMatch(each -> each.choice().label().equals(label)))
                .ifPresent(label -> found.add(new OfferedProvider(new LoginCardState.Choice(entry.elementId("provider", entry.shownTab, digest.timeOrigin(),
                    provider.n(), label), LoginSites.name(provider.site()), label, provider.site()), provider.site())));
        }
        return found;
    }


    /**
     * 사람이 원격 화면을 연 탭을 뒤에서 한 번 판단한다. 화면을 연 동안에는 카드를 읽지 않아 다른 판단이 돌지 않으므로, 사람이 거기서 낸 비밀번호가 로그인 비밀번호인지 이
     * 답으로 안다. 화면 요약만 읽고 판단은 기다리지 않는다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     *
     * @param first 이 로그인에서 원격 화면을 처음 여는가. 화면을 열면 확인 창 받기를 멈춰 사람이 창을 닫아도 {@link LoginEntry#dialogOpen} 이 남으므로, 처음 열 때만
     * 그 표시를 믿는다
     */
    void judgeOpened(LoginEntry entry, boolean first) {
        String tab = entry.working().tab();
        // 닫지 않은 확인 창이 떠 있으면 요약을 읽지 못한다
        if (!judgeable(entry) || (first && entry.dialogOpen) || entry.judges.running()) {
            return;
        }
        elements.digest(entry.browserKey, tab).map(entry::withDialog).filter(entry::needsJudging).ifPresent(digest -> {
            String print = printOf(entry, digest);
            if (entry.judges.begin(print, clock.instant(), false) == JudgeSlot.Start.STARTED) {
                startJudging(entry, tab, digest, print);
            }
        });
    }


    /** 판단을 뒤에서 시작한다. 띄우지 못하면 그 지문을 판단 실패로 끝내 진행 중 표시가 남지 않게 한다. 카드는 {@code UNKNOWN} 이 된다. */
    private void startJudging(LoginEntry entry, String tab, LoginScreenDigest digest, String print) {
        JudgeSlot slot = entry.judges;
        try {
            LoginJudgeAsk ask = ask(entry, digest);
            logScreen(entry, ask, print);
            tasks.start("login-judge", () -> {
                Optional<LoginJudgment> judged = Optional.empty();
                try {
                    judged = judge(entry, ask, digest);
                } finally {
                    slot.end(print, new JudgeSlot.Result(judged.orElse(null), digest, clock.instant(), digest.masked(ask.held())));
                    judged.ifPresent(found -> note(entry, tab, digest, found));
                }
            });
        } catch (RuntimeException ex) {
            log.warn("로그인 판단을 띄우지 못했다: cause={}", FailureCause.trace(ex));
            slot.end(print, new JudgeSlot.Result(null, digest, clock.instant()));
        }
    }


    /** 판단을 시작하는 화면이 앞서 판단한 화면과 다른지만 남긴다. 화면 글과 주소와 입력값은 남기지 않는다. */
    private static void logScreen(LoginEntry entry, LoginJudgeAsk ask, String print) {
        String before = entry.judgedPrint;
        entry.judgedPrint = print;
        log.info("로그인 판단 화면: site={}, question={}, changed={}", ask.site(), ask.question(), before == null ? "first" : !before.equals(print));
    }


    /** 그 판단이 로그인 화면으로 본 문서면 공개 표시 읽기를 예약한다. 입력 칸이 없어도 읽는다. */
    private void note(LoginEntry entry, String tab, LoginScreenDigest digest, LoginJudgment judgment) {
        if (digest == null || !digest.https() || !LoginPages.readable(judgment)) {
            return;
        }
        String site = entry.site == null || entry.site.isBlank() ? LoginSites.site(digest.host()).orElse(digest.host()) : entry.site;
        driver.noteJudgedScreen(entry.browserKey, tab, site, digest.host(), judgment);
    }


    /**
     * 판단의 물음과 맥락이다. 간편 로그인이 원래 사이트로 돌아온 뒤면 돌아온 화면의 물음이고, 아니면 이 흐름에서 값을 넣었거나 사람이 무언가 했는지로
     * 정한다. 제공자 화면이면 사용자가 전에 고른 계정의 요소 번호를 사실로 더한다. 그 계정을 누를지는 판단이 정한다.
     */
    private LoginJudgeAsk ask(LoginEntry entry, LoginScreenDigest digest) {
        return ask(entry, question(entry), digest.host()).withRememberedAccount(picks.remembered(entry, digest).orElse(null));
    }


    /** 지금 진행 기록의 물음 종류다. 간편 로그인이 원래 사이트로 돌아온 뒤면 돌아온 화면의 물음이다. */
    static JudgeQuestion question(LoginEntry entry) {
        if (entry.provider != null && entry.provider.returned != null) {
            return JudgeQuestion.PROVIDER_RETURN;
        }
        return acted(entry) ? JudgeQuestion.AFTER_SUBMIT : JudgeQuestion.FIRST;
    }


    /**
     * 그 요약을 지금 진행 기록의 누르기 차례와 물음에서 판단한 결과의 키다. 물음, 비서의 로그인 요청, 기억한 간편 로그인, 간편 로그인의 계정 사이트와 누른 단추를
     * 알렸는지, 사람이 화면을 돌려준 횟수, 골라서 연 앱 방법이 다르면 같은 화면도 다시 판단한다. 사람이 펼친 것이 지문에 드러나지 않는 화면이 있기 때문이다.
     */
    static String printOf(LoginEntry entry, LoginScreenDigest digest) {
        ProviderStage stage = entry.provider;
        return JudgeKeys.of(digest, entry.presses, question(entry)) + (entry.loginRequested ? "#requested" : "")
            + (rememberedProvider(entry) == null ? "" : "#remembered") + (stage == null || stage.accountSite == null ? "" : "#account:" + stage.accountSite)
            + (stage == null || stage.pressed(entry.site, digest.host()) == null ? "" : "#pressed") + (entry.handedBack == 0 ? "" : "#back" + entry.handedBack)
            + (entry.ways.opened == null ? "" : "#way:" + entry.ways.opened.wire());
    }


    /** 판단에 알릴 기억한 간편 로그인 단추의 글이다. 간편 로그인 단추를 누른 뒤에는 알리지 않는다. */
    private static String rememberedProvider(LoginEntry entry) {
        return entry.provider == null ? entry.remembered : null;
    }


    /** 이 흐름에서 값을 넣고 제출했거나, 서버나 사람이 화면에서 무언가 눌렀거나, 사람이 원격 화면을 열었는가. 판단이 로그인 화면이 아니라고 보면 끝인지 정한다. */
    static boolean acted(LoginEntry entry) {
        return entry.progress.submitted().isPresent() || entry.presses > 0 || entry.watch != null;
    }


    /** 판단이 로그인됐다고 보면 이 흐름을 끝내도 되는가. 무언가 했거나, 판단 전 카드의 첫 제출을 받았을 때다. 물음 종류({@link #question})는 바꾸지 않는다. */
    private static boolean mayEnd(LoginEntry entry) {
        return acted(entry) || entry.firstReceived || entry.ways.onPhone != null;
    }


    /**
     * 사람이 마쳤다고 했다. 그 탭의 지금 화면에 저장된 답이 끝이 아니면 지워 한 번 새로 판단하게 한다. 모델은 같은 화면에도 답이 달라져, 지우지 않으면 다시 눌러도
     * 같은 답만 나온다. 호출 상한에 닿았으면 새로 판단하지 못하므로 앞선 답을 둔다.
     */
    void forgetUnfinished(LoginEntry entry, String tab) {
        entry.movingStuck = null;
        if (entry.judges.limited()) {
            return;
        }
        elements.digest(entry.browserKey, tab).map(read -> printOf(entry, entry.withDialog(read)))
            .filter(print -> entry.judges.result(print)
                .filter(result -> result.judgment() == null || LoginJudgment.statusOf(result.judgment(), true) != JudgeStatus.DONE).isPresent())
            .ifPresent(entry.judges::forget);
    }


    /**
     * 그 탭의 지금 화면을 판단해 상태를 돌려준다. 사람이 카드나 원격 화면에서 「다 했어요」 를 누른 뒤 고리의 판단 칸을 다시 돈다. 판단하지 못하면 빈 값이다.
     * 진행 기록의 잠금을 쥔 쪽이 부른다. 앞선 답을 다시 쓰지 않으려면 먼저 {@link #forgetUnfinished} 를 부른다.
     */
    Optional<JudgeStatus> statusOn(LoginEntry entry, String tab) {
        return nowOn(entry, tab).filter(result -> result.judgment() != null).map(result -> {
            // 사람이 마쳤다고 했다. 이 흐름에서 값을 내지 않았어도 판단이 로그인됐다고 보면 끝이다
            JudgeStatus status = LoginJudgment.statusOf(result.judgment(), true);
            entry.doneScreen = status == JudgeStatus.DONE ? result.digest() : null;
            entry.unclearHuman = status == JudgeStatus.HUMAN && result.judgment().unclearHuman();
            return status;
        });
    }


    /** 로그인이 끝났다. 끝을 본 화면을 알려, 이어 가는 실행이 같은 화면을 처음 본 화면으로 다시 판단하지 않게 한다. */
    void ended(LoginEntry entry) {
        if (entry.doneScreen != null) {
            elements.ended(entry.userId, entry.doneScreen, clock.instant());
        }
    }


    /**
     * 판단의 물음과 맥락이다. 진행 기록이 쥔 아이디와 비밀번호, 넣은 저장 아이디, 이번 요청에서 넣은 한 번 쓰는 값은 요약에서 가리도록 넘긴다(스펙 REQ7,
     * REQ34).
     *
     * @param host 지금 판단하는 화면의 호스트. 누른 간편 로그인 단추를 알릴지 정한다
     */
    static LoginJudgeAsk ask(LoginEntry entry, JudgeQuestion question, String host) {
        List<String> held = held(entry);
        // 계정 탭에 값을 내고 따라가는 동안은 진행 기록을 아직 바꾸지 않았다. 모델에는 냈다고 알린다
        boolean submitted = entry.progress.submitted().isPresent() || entry.following;
        String provider = entry.provider == null ? null : entry.provider.accountSite;
        return new LoginJudgeAsk(entry.userId, entry.judgeOrigin, entry.child, question, entry.site, provider, entry.step, submitted, rememberedProvider(entry),
            held).withProviderReturned(entry.provider != null && entry.provider.returned != null)
                .withLoginRequested(entry.loginRequested)
                .withUse(entry.savedLoginCheck ? JudgeUse.SAVED_LOGIN : JudgeUse.CARD)
                .withSavedSiteLogin(entry.savedSiteLogin && entry.provider == null && !submitted)
                .withPressedProvider(entry.provider == null ? null : entry.provider.pressed(entry.site, host))
                .withChosenWay(entry.provider == null && !submitted ? entry.ways.opened : null)
                .withOnPhone(entry.ways.opened != null || entry.ways.onPhone != null);
    }


    /** 진행 기록이 쥔 값이다. 판단 요약과 사이트 문구에서 가린다(스펙 REQ7). */
    static List<String> held(LoginEntry entry) {
        List<String> held = new ArrayList<>();
        List<byte[]> values = new ArrayList<>(entry.oneTime);
        values.add(entry.savedUsername);
        values.addAll(entry.receivedToMask());
        for (byte[] value : values) {
            if (value != null && value.length > 0) {
                held.add(new String(value, StandardCharsets.UTF_8));
            }
        }
        return held;
    }


    /**
     * 판단 하나로 카드를 만든다. 다음 칸은 판단의 상태로 고르고, 값을 받는 칸의 모양만 판단의 단계로 정한다(docs/features/browser/in-chat-login/flow.md 의
     * 「로그인 고리」). 간편 로그인은 원래 사이트로 돌아오기 전까지 계정 로그인 탭의 판단이 끝이어도 원래 사이트의 끝이 아니므로, 사람이 마쳤다고 할 때까지
     * 사람 할 일로 둔다. 돌아온 뒤에는 그 사이트 화면의 판단이 끝을 정한다({@link ProviderSteps}).
     */
    private LoginCardState state(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginCardState card = judgedState(entry, tab, result, formState);
        if (card.step() == LoginStep.REJECTED || card.step() == LoginStep.UNKNOWN) {
            // 받지 않았거나 모르는 화면의 까닭을 남긴다. 주소는 호스트와 경로만, 문구는 카드에 보이는 넣은 값으로 가린 글에서 숫자열과 가림 표시 토막을 지워 남긴다
            LoginJudgment judgment = result.judgment();
            log.info("login card {} site={}, stage={}, url={}, message={}", card.step(), entry.site,
                judgment == null ? "" : judgment.login() ? judgment.stage() : "not_login", LoginScreenDigest.pathOnly(result.digest().url()),
                LoginJudge.logSafe(card.siteMessage()));
        }
        return LoginWayChoices.withBack(entry, card);
    }


    private LoginCardState judgedState(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        ProviderSteps.judged(entry, result);
        if (judgment == null) {
            return onScreen(entry, failed(entry, formState));
        }
        // 전에 판단해 둔 답을 다시 쓰는 화면도 지금 보이는 화면이다. 그 뒤에 받은 값은 다른 화면의 것일 수 있어 지우지 않는다
        entry.judgedPassword(judgment, result.digest(), Instant.MAX);
        JudgeStatus status = LoginJudgment.statusOf(judgment, mayEnd(entry));
        if (status != JudgeStatus.MOVING) {
            entry.movingSince = null;
        }
        entry.doneScreen = status == JudgeStatus.DONE ? result.digest() : null;
        if (pressedStale(entry, tab, result)) {
            // 사람이 방금 고른 계정이나 동의 단추의 화면이 아직 넘어가지 않았다. 지나간 화면의 카드를 다시 열지 않고 바뀐 화면을 다시 판단한다
            entry.judges.again(printOf(entry, result.digest()));
            entry.actions.clear();
            return judgingState(formState);
        }
        boolean waited = entry.provider != null && entry.provider.found != null;
        if (status != JudgeStatus.MOVING && ProviderSteps.found(entry, tab, result)) {
            // 아직 계정 로그인 탭으로 두지 않은 제공자 화면이다. 다음 카드 읽기가 지금 열린 주소로 탭을 정한 뒤 다시 판단한다. 한 번 더 읽어도 정하지 못했으면
            // 어느 사이트의 값인지 모르므로 값 칸 없이 실제 도메인과 화면 열기만 보인다
            entry.actions.clear();
            return (waited ? unknown(entry, formState) : judgingState(formState)).withProvider(entry.provider.shown(entry.site));
        }
        if (status != JudgeStatus.MOVING && status != JudgeStatus.DONE && ProviderSteps.seen(entry, tab, result, driver)) {
            // 간편 로그인이 원래 사이트로 처음 돌아왔다. 돌아온 화면 물음으로 다시 판단한다
            return judgingState(formState);
        }
        if (ProviderSteps.unverified(entry, result)) {
            // 서버가 주소를 확인하지 못했거나 값을 받으면 안 되는 화면이다. 그 화면의 단추와 칸을 올리지 않고 실제 도메인과 화면 열기만 보인다. 판단이 쓴 확인 부탁은 그대로 보인다
            LoginCardState shown = judgment.stage() == JudgeStage.HUMAN
                ? human(entry, tab, result, formState).withChoices(List.of()).withScreen(LoginCardState.PRIMARY) : unknown(entry, formState);
            entry.actions.clear();
            return shown.withProvider(entry.provider.opened(entry.site, result.digest().host()));
        }
        if (status != JudgeStatus.MOVING && status != JudgeStatus.DONE) {
            if (LoginWayChoices.ready(entry, tab, result) && confirm(entry, tab, result) == PressOutcome.PRESSED) {
                // 화면이 앱 승인이 끝났다고 알려 서버가 확인 단추를 눌렀다. 바뀐 화면을 새로 판단한다
                entry.actions.clear();
                return judgingState(formState);
            }
            Optional<LoginCardState> way = LoginWayChoices.card(entry, tab, result, formState, elements, cards, clock.instant());
            if (way.isPresent()) {
                return way.get();
            }
            if (entry.ways.fields) {
                return credentials(entry, judgment, result, formState);
            }
        }
        if (tabOf(entry, tab).map(found -> autoPress(entry, found, result)).orElse(AutoPressResult.NONE) != AutoPressResult.NONE) {
            // 앞서 사람에게 보인 단추 번호가 남지 않게 한다. 바뀐 화면은 오른 누르기 차례로 새로 판단한다
            entry.actions.clear();
            return judgingState(formState);
        }
        return switch (status) {
            case MOVING -> moving(entry, result, formState);
            // 로그인 화면이 아니라는 답에도 판단이 쓴 물음을 보인다
            case NOT_LOGIN -> step(entry, formState, LoginStep.NOT_LOGIN, List.of(), null, null).withScreen(LoginCardState.PRIMARY)
                .withSite(siteMessage(entry, result, judgment.message()), entry.savedMark());
            case DONE -> done(entry, formState);
            case HUMAN -> human(entry, tab, result, formState);
            case NEEDS_VALUES, WRONG_VALUES -> switch (judgment.stage()) {
                case CREDENTIALS, WRONG -> credentials(entry, judgment, result, formState);
                case CODE -> code(entry, tab, result, formState);
                case QUESTION -> question(entry, result, formState);
                // 그림 보안문자는 판단이 옮긴 물음 한 줄을 카드 머리에 보인다. 글자 그림인지 그림에 대한 질문인지는 그 글이 알린다
                case CAPTCHA -> captcha(entry, tab, result, step(entry, formState, LoginStep.CAPTCHA, List.of("captcha"), null, null)
                    .withSite(siteMessage(entry, result, result.judgment().message()), entry.savedMark()), formState);
                case CONSENT -> consent(entry, tab, result, formState);
                case ACCOUNT -> account(entry, tab, result, formState);
                case REJECTED -> rejected(entry, result, formState);
                default -> unknown(entry, formState);
            };
        };
    }


    /** 카드의 계정 사이트를 방금 판단한 화면의 주소로 맞춘다. 판정 식 카드는 판단하기 전에 만들어 앞 화면의 계정 사이트를 들고 있을 수 있다. */
    private static LoginCardState onScreen(LoginEntry entry, LoginCardState card) {
        return entry.provider == null ? card : card.withProvider(entry.provider.shown(entry.site));
    }


    /**
     * 사람이 할 일이 남은 화면의 카드다. 판단이 쓴 안내 한 줄을 넣은 값으로 가려 보이고, 원격 화면 단추를 둔다. 승인을 기다리는 화면이면 기기 기억을 켜고 승인
     * 패널(남은 시간, 다시 요청)을 더한다. 끌어 맞추는 퍼즐처럼 화면에서만 할 수 있는 일이면 원격 화면 단추를 크게 보인다.
     */
    private LoginCardState human(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        LoginApproval approval = null;
        if (judgment.login() && judgment.stage() == JudgeStage.APPROVAL) {
            keep(entry, tab, result);
            approval = entry.approval(tab, result, clock.instant());
        }
        // 로그인 비밀번호를 낸 뒤 다른 비밀번호를 묻는 화면이면 사이트가 낸 값을 받아들였다
        entry.secondPasswordSeen |= judgment.flow() != null && judgment.flow().secondPassword()
            && (entry.hasPassword() || entry.savedValuesSite != null);
        String message = siteMessage(entry, result, judgment.message());
        // 제목은 판단이 고른 화면 글을 넣은 값으로 가려 그대로 보인다. 서버와 웹은 단계 문구를 짓지 않는다(flow.md 「로그인 고리」)
        String title = result.masked().text(judgment.title()).map(LoginScreenDigest.Text::text)
            .flatMap(text -> LoginScreenDigest.siteMessage(text, held(entry))).orElse(null);
        if (message == null || title == null) {
            // 카드가 판단의 물음이나 제목 없이 나가는 까닭을 남긴다. 판단이 비워 답했는지(none), 넣은 값이 든 글이라
            // 서버가 뺐는지(masked)다. 잘못된 번호나 형식은 판단 로그의 dropped 에 남긴다.
            log.info("login human card text site={}, stage={}, message={}, title={}, buttons={}", entry.site, judgment.stage(),
                message != null ? "shown" : judgment.message() == null ? "none" : "masked",
                title != null ? "shown" : judgment.title() == null ? "none" : "masked",
                judgment.pressable().size());
        }
        LoginCardState state = step(entry, formState, LoginStep.HUMAN, List.of(), null, approval).withSite(message, entry.savedMark())
            .withHumanMethod(LoginScreenDigest.siteMessage(judgment.method(), held(entry)).orElse(null)).withHumanTitle(title);
        if (approval != null) {
            return state;
        }
        // 승인 화면 밖의 사람 할 일은 판단이 고른 화면 단추를 사람이 고를 단추로 보인다. 고를 단추가 없으면 화면 열기가 큰 단추다
        List<LoginApproval.Action> choices = entry.choices(tab, result);
        return state.withChoices(choices).withScreen(choices.isEmpty() ? LoginCardState.PRIMARY : LoginCardState.SECONDARY);
    }


    /**
     * 승인 화면의 기기 기억 선택을 그 탭에서 켠다(login-keep 설계 「길마다 켜는 자리」). 값을 넣는 탭이고 이 흐름에서 우리가 값을 제출한 뒤일 때만 한다(설계
     * 「켜고 누르는 경계」 5). 서버가 눌러 켰으면 켠 사이트에 넣은 화면의 등록 도메인을 더한다. 던지지 않는다.
     */
    KeepPress keep(LoginEntry entry, String tab, JudgeSlot.Result result) {
        // 사람이 원격 화면을 쥔 동안에는 서버가 아무것도 누르지 않는다(login-keep 스펙 REQ4)
        if (!entry.submittedInFlow() || entry.screenHeld) {
            return KeepPress.NONE;
        }
        return press(entry, tab, result, false);
    }


    /**
     * 사람이 원격 화면에서 「다 했어요」 를 누른 뒤 판단할 탭을 한 번 판단해, 판단이 스스로 누를 단추(유지 질문의 유지 단추 등)를 골랐으면 누르고 화면이 바뀌기를
     * 기다린다(login-keep 설계 「원격 화면」, 스펙 REQ4). 판단이나 누르기가 실패하면 아무것도 하지 않는다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    void autoAfterScreen(LoginEntry entry) {
        LoginTab tab = entry.judgedTab();
        try {
            if (nowOn(entry, tab.tab()).map(result -> autoPress(entry, tab, result, true)).filter(pressed -> pressed != AutoPressResult.NONE).isPresent()) {
                driver.settle(entry.browserKey, tab.tab());
            }
        } catch (RuntimeException ex) {
            log.info("login auto press after screen skipped cause={}", FailureCause.trace(ex));
        }
    }


    private KeepPress press(LoginEntry entry, String tab, JudgeSlot.Result result, boolean dialog) {
        if (!tab.equals(entry.working().tab())) {
            return KeepPress.NONE;
        }
        KeepPress keep;
        try {
            keep = driver.keep(entry, result, dialog);
        } catch (RuntimeException ex) {
            log.info("login keep failed cause={}", FailureCause.trace(ex));
            return KeepPress.NONE;
        }
        if (keep == KeepPress.PRESSED) {
            entry.keptSites.add(entry.workingSite());
        }
        return keep;
    }


    /**
     * 사이트가 로그인을 받지 않은 화면의 카드다(설계 「PR11 사이트 거부의 판단」). 값을 넣고 제출한 뒤의 판단에서만 {@code REJECTED} 이고, 제출 전 물음의
     * {@code rejected} 는 넣은 값이 없어 거절이라 할 수 없으므로 {@code UNKNOWN} 이다. 문구는 판단이 고른 오류 글 번호의 글이고, 번호가 없거나 맞지 않거나
     * 넣은 값이 든 글이면 문구 없이 보인다.
     */
    private LoginCardState rejected(LoginEntry entry, JudgeSlot.Result result, LoginCardState formState) {
        if (entry.progress.submitted().isEmpty()) {
            return unknown(entry, formState);
        }
        String message = siteMessage(entry, result, result.masked().text(result.judgment().error()).map(LoginScreenDigest.Text::text).orElse(null));
        // 문구를 값으로 가린 뒤에 값을 남길지 정한다. 지운 뒤에 문구를 만들면 넣은 값을 가리지 못한다
        cards.keepRejected(entry);
        return step(entry, formState, LoginStep.REJECTED, List.of(), null, null).withSite(message, entry.savedMark());
    }


    /**
     * 그 판단의 사이트 문구다. 판단을 시작할 때 가린 요약의 글을 받고, 진행 기록이 지금 쥔 값으로도 가려 넣은 값이 든 글이면 null 이다. 한 판단의 문구는 한 번 정해 기록에 둔다. 쥔 값이 뒤에 지워져도 같은 카드가
     * 같은 문구를 보이고, 지운 뒤에 다시 만든 문구로 넣은 값이 새지 않게 하려는 것이다.
     */
    static String siteMessage(LoginEntry entry, JudgeSlot.Result result, String text) {
        if (entry.messageFor != result) {
            entry.messageFor = result;
            entry.message = LoginScreenDigest.siteMessage(text, held(entry)).orElse(null);
        }
        return entry.message;
    }


    /**
     * 판단이 화면이 아직 넘어가는 중이라고 본 카드다. 그 판단을 지워 다음 읽기(1초 뒤)에 다시 판단하고, 그동안은 판단 중이다. 연달아 {@link #MOVING_LIMIT}
     * 넘게 넘어가는 중이면 끝인지 모르므로 큰 화면 열기다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」 의 경로 표). 그 화면이 그대로인 동안은
     * 판단을 더 부르지 않고 큰 화면 열기를 유지한다. 화면이나 누르기 차례가 바뀌거나 사람이 마쳤다고 하면({@link #statusOn}) 새로 본다.
     */
    private LoginCardState moving(LoginEntry entry, JudgeSlot.Result result, LoginCardState formState) {
        String print = printOf(entry, result.digest());
        if (print.equals(entry.movingStuck)) {
            return unknown(entry, formState);
        }
        Instant now = clock.instant();
        entry.movingSince = entry.movingSince == null ? now : entry.movingSince;
        if (Duration.between(entry.movingSince, now).compareTo(MOVING_LIMIT) > 0) {
            entry.movingSince = null;
            entry.movingStuck = print;
            return unknown(entry, formState);
        }
        entry.judges.again(print);
        return judgingState(formState);
    }


    /**
     * 사람이 카드에서 계정 항목이나 동의 단추를 누른 화면이 아직 그대로인가. 같은 탭의 같은 문서이고, 판단이 같은 단계에서 누른 요소를 다시 고를 거리로
     * 골랐으며, 누른 지 {@link #MOVING_LIMIT} 안일 때다. 그동안의 판단은 화면이 넘어가는 순간의 것이라 카드로 열지 않는다(docs/features/browser/
     * in-chat-login/flow.md 의 「로그인 고리」). 화면이 바뀌었거나 시간이 지났으면 누른 기록을 지우고 거짓이다. 시간이 지나도 그대로면 누르기가 듣지 않은
     * 것이라 그 화면의 카드를 다시 보인다.
     */
    static boolean pressedStale(LoginEntry entry, String tab, JudgeSlot.Result result) {
        LoginEntry.Pressed pressed = entry.humanPressed;
        if (pressed == null) {
            return false;
        }
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        boolean offered = judgment != null && judgment.login() && (judgment.stage() == JudgeStage.ACCOUNT || judgment.stage() == JudgeStage.CONSENT)
            && (judgment.accounts().contains(pressed.n()) || (judgment.consent() != null && Integer.valueOf(pressed.n()).equals(judgment.consent().allow())));
        boolean same = pressed.tab().equals(tab) && digest.timeOrigin() == pressed.origin()
            && digest.element(pressed.n()).filter(element -> element.label().equals(pressed.label())).isPresent();
        if (offered && same && System.nanoTime() - pressed.at() < MOVING_LIMIT.toNanos()) {
            return true;
        }
        entry.humanPressed = null;
        return false;
    }


    /** 판단 중 카드다. 다음 읽기가 바뀐 화면을 판단한다. */
    static LoginCardState judgingState(LoginCardState formState) {
        return new LoginCardState(formState.site(), formState.siteName(), LoginStep.JUDGING, List.of(), null, formState.tab(), null, List.of(),
            formState.provider(), null, LoginCardState.SECONDARY);
    }


    /**
     * 판단이 고른 스스로 누를 단추({@code auto})를 그 탭에서 누른다. 서버가 사람 없이 누르는 화면 단추는 이 길 하나다(docs/features/browser/in-chat-login/flow.md 의
     * 「로그인 고리」). 무엇을 누를지는 판단이 정하고, 여기서는 아래 경계만 본다. 결과는 {@link AutoPressResult} 다. 누르기 요청을 보내지 못한 것이 분명하면
     * 같은 문서의 같은 단추를 한 번만 다시 판단해 누르고, 눌렸는지 모르면 누른 것으로 세어 다시 누르지 않는다(인증번호 요청은 요청한 것으로 적는다). 던지지 않는다.
     *
     * <ul>
     * <li>쓰임이 이어 가기이거나, 인증번호 화면의 하나뿐인 요청 단추다(판단 읽기가 본다. 다시 보내기는 받지 않는다). 동의 안내가 함께 있는 화면은 누르는 것이 동의일 수 있어 누르지 않는다</li>
     * <li>단추의 글과 단추 안의 글에 동의 낱말({@link ConsentWords})이 없다. 판단이 동의 화면을 다른 단계로 잘못 봐도 동의 단추가 눌리지 않는다(스펙
     * DECISION80)</li>
     * <li>제공자 화면이면 유지 질문, 전에 고른 계정, 인증번호 요청만이다. 그 밖의 "계속" 은 단추 밖에만 동의 글이 있는 동의 화면일 수 있어 카드로 묻는다(스펙
     * DECISION80)</li>
     * <li>쓸 수 있는 단추이거나 같은 호스트로 가는 링크이고, 그 문서에서 같은 단추를 처음 누른다</li>
     * <li>사람이 브라우저를 가져갔거나 원격 화면을 쥔 동안이 아니다(login-keep 스펙 REQ4)</li>
     * <li>유지 질문이면 판단이 고른 유지 단추이고, 이 흐름에서 우리가 값을 제출한 뒤이거나 「다 했어요」 뒤다. 유지 길이 대화 상자의 글도 본다(REQ7)</li>
     * <li>계정 고르기면 사용자가 전에 고른 계정이고, 판단한 뒤 글이 바뀌지 않았다(스펙 DECISION81)</li>
     * <li>판단이 간편 로그인 단추로도 고른 번호가 아니다. 기억하지 않은 제공자의 단추를 사람 없이 누르지 않는다(스펙 REQ30)</li>
     * <li>인증번호 화면이면 {@link #requestBlock} 에 걸리지 않는다. 문자가 거듭 가지 않게 한다</li>
     * </ul>
     */
    AutoPressResult autoPress(LoginEntry entry, LoginTab tab, JudgeSlot.Result result) {
        if (entry.screenHeld) {
            if (result.judgment() != null && result.judgment().flow().auto() != null) {
                skipped(entry, tab, result, "screen_held");
            }
            return AutoPressResult.NONE;
        }
        return autoPress(entry, tab, result, false);
    }


    /** @param afterScreen 사람이 「다 했어요」 로 원격 화면을 막 돌려준 뒤인가 */
    private AutoPressResult autoPress(LoginEntry entry, LoginTab tab, JudgeSlot.Result result, boolean afterScreen) {
        Optional<LoginScreenDigest.Element> chosen = autoButton(entry, tab, result, afterScreen);
        if (chosen.isEmpty()) {
            return AutoPressResult.NONE;
        }
        if (!entry.autoPressed.add(autoKey(tab, result))) {
            skipped(entry, tab, result, "already");
            return AutoPressResult.NONE;
        }
        LoginJudgment judgment = result.judgment();
        PressOutcome outcome;
        try {
            if (judgment.stage() == JudgeStage.KEEP_ASK) {
                return pressKeepAsk(entry, tab, result) ? logPressed(entry, judgment) : AutoPressResult.NONE;
            }
            outcome = pressAuto(entry, tab, judgment, result.digest(), chosen.get());
        } catch (RuntimeException ex) {
            log.info("login auto press failed site={} cause={}", entry.site, FailureCause.trace(ex));
            outcome = PressOutcome.UNKNOWN;
        }
        if (outcome != PressOutcome.PRESSED && judgment.stage() == JudgeStage.ACCOUNT) {
            // 판단 뒤 계정 글이나 문서가 바뀌었다. 같은 문서의 같은 단추는 다시 누르지 않고 새 판단만 받는다.
            entry.judges.again(printOf(entry, result.digest()));
            return AutoPressResult.REJUDGE;
        }
        if (outcome == PressOutcome.NOT_SENT) {
            boolean first = entry.autoMissed.add(autoKey(tab, result));
            skipped(entry, tab, result, first ? "press_not_sent" : "press_not_sent_again");
            if (!first) {
                return AutoPressResult.NONE;
            }
            // 눌리지 않은 것이 분명하다. 누르기 차례가 올라 지금 화면을 새로 판단하므로, 그 판단이 고르면 한 번 더 누른다
            entry.autoPressed.remove(autoKey(tab, result));
            return AutoPressResult.REJUDGE;
        }
        if (codeRequest(judgment)) {
            // 눌렸는지 모르는 때도 요청한 것으로 적는다. 문자가 두 번 가지 않게 하고, 카드는 "다시 보내기" 를 사람이 누르게 보인다
            entry.requestedAt = entry.submits;
            entry.requestedLabel = chosen.get().label();
        }
        if (outcome == PressOutcome.UNKNOWN) {
            skipped(entry, tab, result, "press_unknown");
            return AutoPressResult.NONE;
        }
        return logPressed(entry, judgment);
    }


    /**
     * 앱에서 마친 뒤의 확인 단추를 카드가 보던 그 탭에서 누르고 화면이 자리 잡기를 기다린다. 누르기 차례가 올라 그 뒤의 화면은 새로 판단한다. 사이트가 아직
     * 승인되지 않았다고 하면 새 판단이 코드와 단추를 다시 보인다. 누를 수 있는 화면인지는 {@link LoginWayChoices#confirmer} 가 본다.
     */
    PressOutcome confirm(LoginEntry entry, String tab, JudgeSlot.Result result) {
        LoginScreenDigest digest = result.digest();
        Optional<LoginScreenDigest.Element> element = LoginWayChoices.confirmer(entry, result);
        if (element.isEmpty()) {
            return PressOutcome.NOT_SENT;
        }
        entry.confirmed.add(confirmKey(tab, result));
        // 이미 고른 방법의 다음 화면이다. 방법 목록을 다시 묻지 않아 판단이 빨리 끝난다
        entry.ways.opened = entry.ways.onPhone;
        entry.pressed();
        PressOutcome outcome;
        try {
            outcome = digest.docOf(element.get()).map(doc -> elements.confirm(entry.browserKey, tab, doc, element.get())).orElse(PressOutcome.NOT_SENT);
            driver.settle(entry.browserKey, tab);
        } catch (RuntimeException ex) {
            log.info("login confirm press failed site={} cause={}", entry.site, FailureCause.trace(ex));
            outcome = PressOutcome.UNKNOWN;
        }
        log.info("login confirm pressed site={} ready={} outcome={}", entry.site, result.judgment().ways().confirm().ready(), outcome);
        return outcome;
    }


    /** 그 문서의 그 확인 단추다. 서버가 스스로 누르는 것은 같은 문서에서 한 번뿐이다. */
    static String confirmKey(String tab, JudgeSlot.Result result) {
        return tab + "@" + result.digest().timeOrigin() + "#" + result.judgment().ways().confirm().n();
    }


    private static AutoPressResult logPressed(LoginEntry entry, LoginJudgment judgment) {
        log.info("login auto pressed site={} stage={}", entry.site, judgment.stage());
        return AutoPressResult.PRESSED;
    }


    /** 자동 누르기를 건너뛴 까닭을 남긴다. 단추 글, 화면 글, 값은 남기지 않고 까닭의 이름만 적는다. 같은 문서의 같은 까닭은 한 번만 적는다. */
    private static void skipped(LoginEntry entry, LoginTab tab, JudgeSlot.Result result, String reason) {
        JudgeStage stage = result.judgment().stage();
        if (entry.autoSkipLogged.add(tab.tab() + "@" + result.digest().timeOrigin() + "#" + stage + ":" + reason)) {
            log.info("login auto press skipped site={} stage={} reason={}", entry.site, stage, reason);
        }
    }


    /** 판단이 고른 스스로 누를 단추 가운데 {@link #autoPress(LoginEntry, LoginTab, JudgeSlot.Result)} 의 경계를 지난 것이다. 아니면 빈 값이다. */
    private Optional<LoginScreenDigest.Element> autoButton(LoginEntry entry, LoginTab tab, JudgeSlot.Result result, boolean afterScreen) {
        LoginJudgment judgment = result.judgment();
        if (judgment == null) {
            return Optional.empty();
        }
        Integer auto = judgment.flow().auto();
        if (auto == null) {
            if (judgment.flow().autoDropped()) {
                // 모델은 번호를 골랐지만 이어 가기 단추가 아니어서 판단 읽기가 버렸다
                skipped(entry, tab, result, "dropped");
            } else if (judgment.stage() == JudgeStage.CODE) {
                skipped(entry, tab, result, "none");
            }
            return Optional.empty();
        }
        LoginScreenDigest digest = result.digest();
        Optional<LoginScreenDigest.Element> element = digest.element(auto);
        String blocked = autoBlock(entry, tab, result, element.orElse(null), auto, afterScreen);
        if (blocked != null) {
            skipped(entry, tab, result, "blocked:" + blocked);
            return Optional.empty();
        }
        return element;
    }


    /** 판단이 그 번호를 간편 로그인 단추로도 골랐는가. */
    static boolean providerButton(LoginJudgment judgment, Integer n) {
        return judgment.providers().stream().anyMatch(provider -> n.equals(provider.n()));
    }


    /** 스스로 누를 단추를 막는 조건의 이름이다. 막는 것이 없으면 null 이다. */
    private String autoBlock(LoginEntry entry, LoginTab tab, JudgeSlot.Result result, LoginScreenDigest.Element element, Integer auto,
        boolean afterScreen) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        if (judgment.consent() != null || judgment.stage() == JudgeStage.CONSENT) {
            return "consent";
        }
        if (ProviderSteps.unverified(entry, result)) {
            return "address";
        }
        if (providerButton(judgment, auto)) {
            // 간편 로그인 단추는 기억한 제공자인지 확인하는 길(ProviderSteps)로만 누른다
            return "provider_button";
        }
        if (entry.taken.getAsBoolean()) {
            return "taken";
        }
        boolean keepAsk = judgment.stage() == JudgeStage.KEEP_ASK;
        JudgeStatus status = LoginJudgment.statusOf(judgment, true);
        if (status == JudgeStatus.MOVING || (status == JudgeStatus.DONE && !keepAsk)) {
            return "moving_or_done";
        }
        if (keepAsk && (!auto.equals(judgment.keep()) || (!afterScreen && !entry.submittedInFlow()))) {
            return "keep_ask";
        }
        if (!keepAsk && judgment.stage() != JudgeStage.ACCOUNT && !codeRequest(judgment) && providerScreen(entry, judgment, digest)) {
            return "provider_screen";
        }
        if (judgment.stage() == JudgeStage.ACCOUNT && picks.remembered(entry, digest).filter(auto::equals).isEmpty()) {
            // 처음 쓰는 조합이거나 다른 계정이다. 사용자가 카드에서 고른다
            return "account_not_remembered";
        }
        if (element == null) {
            return "no_element";
        }
        if (judgment.entrance() && !LoginSites.belongs(digest.host(), entry.site)) {
            // 카드의 사이트를 벗어난 화면이다. 다른 등록 도메인의 로그인 입구로 들어가지 않는다
            return "other_site";
        }
        if (!LoginEntry.pressable(element, digest) && !(judgment.entrance() && sameSiteLink(element, digest))) {
            return "not_pressable";
        }
        if (mentionsConsent(digest, element, judgment.entrance())) {
            return "consent_words";
        }
        return codeRequest(judgment) ? requestBlock(entry, tab.tab(), digest, element) : null;
    }


    /** 로그인 입구인 링크가 같은 등록 도메인으로 가는가. 로그인 화면은 다른 하위 호스트에 있는 일이 많다. */
    private static boolean sameSiteLink(LoginScreenDigest.Element element, LoginScreenDigest digest) {
        return !element.disabled() && element.link() && digest.docOf(element).isPresent()
            && LoginSites.site(element.href()).filter(site -> LoginSites.belongs(digest.hostOf(element), site)).isPresent();
    }


    /**
     * 간편 로그인 제공자의 화면인가. 판단이 제공자라고 했거나, 간편 로그인 중인데 화면이 원래 사이트의 등록 도메인과 이름표의 서비스 도메인
     * ({@link LoginSites#cookieDomain}) 밖이면 제공자로 본다. 판단이 어느 서비스의 화면인지 잘못 봐도 제공자의 동의 단추가 눌리지 않게 하려는 것이다.
     */
    private static boolean providerScreen(LoginEntry entry, LoginJudgment judgment, LoginScreenDigest digest) {
        return judgment.flow().service() == LoginJudgment.Service.PROVIDER
            || (entry.provider != null && !entry.provider.sameSite && !LoginSites.cookieDomain(entry.site, digest.host()));
    }


    /** 스스로 누를 단추가 인증번호 요청인가. 인증번호 화면의 단추는 판단이 요청으로 적지 않았어도 모두 요청으로 본다. */
    private static boolean codeRequest(LoginJudgment judgment) {
        return judgment.stage() == JudgeStage.CODE || judgment.codeRequests().contains(judgment.flow().auto());
    }


    /**
     * 그 단추의 글이나 단추 안의 글 덩어리에 동의 낱말이 들었는가. 누르는 것이 곧 동의가 되는 글이다. 로그인 입구({@code entrance})에서는 "광고 닫기" 처럼 가린
     * 안내 창을 닫는 글이면 창의 이름일 뿐인 낱말을 보지 않는다.
     */
    static boolean mentionsConsent(LoginScreenDigest digest, LoginScreenDigest.Element element, boolean entrance) {
        Predicate<String> mentions = entrance ? ConsentWords::mentionsUnlessClosing : ConsentWords::mentions;
        return mentions.test(element.label()) || digest.texts().stream().anyMatch(text -> text.within() == element.n() && mentions.test(text.text()));
    }


    /** 이 판단의 스스로 누를 단추를 그 문서에서 이미 눌러 보았는가. 누른 뒤 화면이 아직 바뀌지 않은 동안의 판단이다. */
    static boolean autoPressed(LoginEntry entry, LoginTab tab, JudgeSlot.Result result) {
        return result.judgment() != null && result.judgment().flow().auto() != null && entry.autoPressed.contains(autoKey(tab, result));
    }


    private static String autoKey(LoginTab tab, JudgeSlot.Result result) {
        Integer auto = result.judgment().flow().auto();
        String button = tab.tab() + "@" + result.digest().timeOrigin() + "#" + auto;
        // 안내 창을 닫으면 같은 문서의 번호가 당겨진다. 입구 단추는 글까지 같아야 같은 단추로 본다
        return result.judgment().entrance() ? button + ":" + result.digest().element(auto).map(LoginScreenDigest.Element::label).orElse("") : button;
    }


    /** 유지 질문의 유지 단추는 동의 낱말과 등록 도메인을 보는 유지 길로 누른다. 눌렀으면 누르기 차례를 올린다. */
    private boolean pressKeepAsk(LoginEntry entry, LoginTab tab, JudgeSlot.Result result) {
        boolean pressed = press(entry, tab.tab(), result, true) == KeepPress.PRESSED;
        if (pressed) {
            entry.pressed();
        }
        return pressed;
    }


    private PressOutcome pressAuto(LoginEntry entry, LoginTab tab, LoginJudgment judgment, LoginScreenDigest digest,
        LoginScreenDigest.Element element) {
        boolean account = judgment.stage() == JudgeStage.ACCOUNT;
        if (account && !picks.unchanged(entry, tab.tab(), digest, element.n())) {
            log.info("login account changed before auto press site={}", entry.site);
            return PressOutcome.NOT_SENT;
        }
        entry.pressed();
        PressOutcome outcome = digest.docOf(element).map(doc -> elements.attempt(entry.browserKey, tab, doc, element))
            .orElse(PressOutcome.NOT_SENT);
        if (outcome == PressOutcome.PRESSED && account) {
            picks.chosen(entry, AccountItems.of(digest, List.of(element.n()), null).chunks(element.n()));
        }
        return outcome;
    }


    /** 그 탭 번호의 진행 기록 탭이다. 판단할 탭, 값을 넣는 탭, 로그인 탭 가운데 같은 번호다. */
    private static Optional<LoginTab> tabOf(LoginEntry entry, String tab) {
        if (entry.tab == null) {
            return Optional.empty();
        }
        return Stream.of(entry.judgedTab(), entry.working(), entry.tab).filter(each -> each.tab().equals(tab)).findFirst();
    }


    /** 판단이 끝이라고 본 화면의 카드다. 끝 확인을 다시 하지 않는다. 부르는 쪽이 받은 값의 저장을 확정하고 기억한 작업 주소로 돌아간다. */
    private static LoginCardState done(LoginEntry entry, LoginCardState formState) {
        return step(entry, formState, LoginStep.DONE, List.of(), null, null);
    }


    /** 마지막으로 넣고 제출한 사이트가 그 칸을 그대로 다시 묻는 화면인가. 아이디를 먼저 받는 사이트의 다음 비밀번호 칸처럼 아직 내지 않은 칸이 있으면 거짓이다. */
    private static boolean cameBack(LoginEntry entry, List<String> fields) {
        List<String> asked = credentialFields(fields);
        return entry.progress.submitted().isPresent() && entry.submittedHere() && !asked.isEmpty() && entry.lastFilled.containsAll(asked);
    }


    private static List<String> credentialFields(List<String> fields) {
        return fields.stream().filter(field -> !"captcha".equals(field)).toList();
    }


    private LoginCardState credentials(LoginEntry entry, LoginJudgment judgment, JudgeSlot.Result result, LoginCardState formState) {
        List<String> fields = new ArrayList<>();
        if (judgment.username() != null) {
            fields.add("username");
        }
        if (judgment.password() != null) {
            fields.add("password");
        }
        // 방법 목록에서 아이디를 골랐으면 칸만 보인다. 간편 로그인은 "다른 방법" 의 목록에 있다
        List<LoginCardState.Choice> providers = entry.ways.fields ? List.of() : providers(entry, result);
        if (fields.isEmpty() && providers.isEmpty()) {
            return unknown(entry, formState);
        }
        // 넣은 칸이 다시 보여도 서버가 글 없이 돌아옴으로 판정하거나 다시 넣지 않는다. 판단이 고른 칸을 다시 물어 사람이 친다(flow.md 「로그인 고리」)
        boolean wrong = judgment.stage() == JudgeStage.WRONG;
        if (!wrong && judgment.captcha() != null && entry.canJoin(fields, () -> cards.savedRefillable(entry)) && onWorkingTab(entry, entry.shownTab)) {
            // 앞서 넣은 아이디, 비밀번호 칸이 보안문자와 함께 다시 보인다. 쥔 값은 답을 넣을 때 같은 제출로 함께 넣으므로 카드는 답만 묻는다
            return captcha(entry, entry.shownTab, result, step(entry, formState, LoginStep.CAPTCHA, List.of("captcha"), null, null)
                .withSite(siteMessage(entry, result, judgment.message()), entry.savedMark()), formState);
        }
        // 그림 글자는 값을 넣을 탭의 그림이어야 한다. 멈춘 탭의 그림은 새로 연 로그인 탭의 그림과 달라 칸만 보이고, 제출 뒤 로그인 탭에서 다시 묻는다
        if (judgment.captcha() != null && !fields.isEmpty() && onWorkingTab(entry, entry.shownTab)) {
            fields.add("captcha");
        }
        // 원격 화면을 연 뒤면 카드로 낸 값의 결과인지 알 수 없어, 나중에 저장할 값을 버리지 않는다
        if (!entry.screenUsed && entry.progress.submitted().isPresent()) {
            boolean returned = entry.returned(credentialFields(fields));
            if (wrong || returned && result.digest().timeOrigin() != entry.progress.submittedOrigin()) {
                entry.wrong();
            } else if (returned) {
                // 제출한 문서가 그대로면 응답이 느려 앞 화면을 다시 본 것일 수 있다
                entry.returnedInPlace();
            }
        }
        LoginCardState state = step(entry, formState, wrong ? LoginStep.WRONG : LoginStep.CREDENTIALS, fields, wrong ? "wrong" : null, null);
        if (!wrong && entry.retryMessage != null) {
            // 사이트 거부 카드에서 다시 해 볼 값이 없어 칸을 다시 보인다. 거부 문구를 칸 위에 그대로 둔다(스펙 DECISION117)
            state = state.withSite(entry.retryMessage, entry.savedMark());
        } else if (wrong || cameBack(entry, fields)) {
            // 낸 칸으로 돌아왔다. 판단이 옮긴 사이트 안내를 칸 위에 보이고, 안내가 없으면 다음 할 일을 알린다
            String reason = siteMessage(entry, result, judgment.message() != null ? judgment.message()
                : result.masked().text(judgment.error()).map(LoginScreenDigest.Text::text).orElse(null));
            log.info("login card came back site={}, stage={}, reason={}", entry.site, judgment.stage(), reason == null ? "none" : "shown");
            state = state.withSite(reason, entry.savedMark());
            if (!wrong && reason == null && !entry.screenUsed) {
                // 원격 화면을 연 뒤면 카드로 낸 값의 결과인지 알 수 없어 달지 않는다. 화면에서 아무것도 내지 않고 돌아온 때도 그렇다
                state = state.withHint(LoginCardMarks.NOT_ACCEPTED).withScreen(LoginCardState.PRIMARY);
            }
        }
        if (fields.contains("captcha")) {
            // 아이디, 비밀번호와 함께 받는 그림 글자다. 그림을 자르지 못하면 카드로 할 수 없는 화면이다
            state = captcha(entry, entry.shownTab, result, state, formState);
            if (state.step() == LoginStep.UNKNOWN) {
                return state;
            }
        }
        if (entry.provider != null || entry.progress.submitted().isPresent() || entry.ways.fields) {
            return state;
        }
        LoginCardState offered = cards.offer(entry.browserKey, entry.site.isEmpty() ? formState.site() : entry.site, state, result.digest().url(), providers,
            entry.methodMissing);
        return state.siteMessage() == null ? offered : offered.withSite(state.siteMessage(), state.saved());
    }


    /**
     * 2단계 인증 화면의 카드다. 요청 단추를 카드에 올려 사람이 고르거나 다시 보내게 한다. 이 흐름에서 이미 누른 단추는 "다시 보내기" 로 보인다. 칸도 요청 단추도
     * 없으면 카드로 할 수 없는 화면이다. 요청 단추가 뻔한 이어 가기면 판단의 {@code auto} 로 {@link #autoPress} 가 먼저 누른다.
     */
    private LoginCardState code(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        List<LoginScreenDigest.Element> requests = judgment.codeRequests().stream().map(digest::element).flatMap(Optional::stream)
            .filter(element -> LoginEntry.pressable(element, digest) && !element.label().isEmpty()).toList();
        if (judgment.code() == null && requests.isEmpty()) {
            return unknown(entry, formState);
        }
        LoginCardState state = step(entry, formState, LoginStep.CODE, judgment.code() == null ? List.of() : List.of("code"), null, null);
        List<LoginCardState.CodeRequest> shown = new ArrayList<>();
        for (LoginScreenDigest.Element element : requests) {
            boolean resend = entry.requestedAt == entry.submits && element.label().equals(entry.requestedLabel);
            String id = entry.elementId("code-request", tab, digest.timeOrigin(), element.n(), element.label());
            entry.actions.put(id, new LoginEntry.Pick(element, digest.docOf(element).orElseThrow(), resend));
            shown.add(new LoginCardState.CodeRequest(id, element.label(), resend));
        }
        return state.withSteps(shown, null, null);
    }


    /**
     * 인증번호 요청을 사람 없이 눌러도 되면 null 이고, 아니면 막는 조건의 이름이다. 값을 넣을 탭이고, 그 흐름에서 우리가 값을 제출한 뒤이며, 그 탭의 로그인
     * 호스트와 같은 등록 도메인의 {@code https} 화면이고, 요청 단추와 같은 문서에 글자 칸이 있으며, 그 제출 뒤 서버도 사람도 아직 요청하지 않았을 때만 누른다.
     * 글자 칸 조건은 동의 화면을 인증번호 화면으로 잘못 본 판단이 허용 단추를 누르지 않게 한다(설계 DECISION39).
     */
    private static String requestBlock(LoginEntry entry, String tab, LoginScreenDigest digest, LoginScreenDigest.Element request) {
        if (entry.following) {
            // 낸 값을 따라가는 중이라 제출 횟수가 아직 오르지 않았다. 지금 누르면 옛 횟수로 적혀 다음 판단이 한 번 더 누른다. 횟수가 오른 카드 판단에서 누른다
            return "following";
        }
        if (!onWorkingTab(entry, tab)) {
            return "not_working_tab";
        }
        if (entry.progress.submitted().isEmpty() || entry.submits == 0) {
            return "not_submitted";
        }
        if (!digest.https()) {
            return "not_https";
        }
        if (entry.requestedAt == entry.submits) {
            return "already_requested";
        }
        if (entry.provider != null && !entry.submittedHere()) {
            // 제공자에 값을 낸 뒤 원래 사이트로 돌아왔거나 다른 도메인으로 옮겨 갔다. 지금 사이트에는 낸 값이 없으므로 요청할지 사람이 정한다
            return "submitted_elsewhere";
        }
        Optional<String> site = LoginSites.site(digest.host());
        if (site.isEmpty() || !site.equals(LoginSites.site(entry.working().loginHost()))) {
            return "other_site";
        }
        // 글자 칸은 요청 단추와 같은 문서(최상위나 같은 끼워진 화면)에서만 센다
        boolean typed = digest.elements().stream().anyMatch(element -> element.tag().equals("input") && LoginFill.CODE_TYPES.contains(element.type())
            && !element.disabled() && !Boolean.TRUE.equals(element.readonly()) && element.frame() == request.frame());
        return typed ? null : "no_code_field";
    }


    /** 그 탭이 값을 넣을 탭(로그인 탭이나 계정 로그인 탭)인가. */
    private static boolean onWorkingTab(LoginEntry entry, String tab) {
        return entry.tab != null && entry.working().tab().equals(tab);
    }


    /** 보안 질문의 카드다. 질문 글과 답 칸이 없으면 카드로 할 수 없는 화면이다. */
    private LoginCardState question(LoginEntry entry, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        // 질문 글은 쥔 값으로 가린 요약에서 꺼내고, 넣은 값이 든 글이면 내지 않는다. 사이트가 아이디를 되풀이한 글이 카드 응답으로 나가지 않게 한다(스펙 REQ7)
        Optional<String> asked = judgment.question() == null ? Optional.empty()
            : result.masked().text(judgment.question()).flatMap(text -> LoginScreenDigest.shownText(text.text(), held(entry), LoginScreenDigest.MAX_SCREEN_QUESTION));
        if (asked.isEmpty() || judgment.answer() == null) {
            return unknown(entry, formState);
        }
        return step(entry, formState, LoginStep.QUESTION, List.of("answer"), null, null).withSteps(List.of(), asked.get(), null);
    }


    /**
     * 그림 글자를 더한 카드다. 판단이 고른 그림 요소만 잘라 응답에 넣고, 화면의 "다른 그림" 단추는 카드에서 누르게 올린다. 그림은 모델과 진행 기록에 두지
     * 않는다(설계 DECISION52). 그림이 없거나 자르지 못하면(화면 넓이의 절반 이상) 카드로 할 수 없는 화면이다.
     */
    private LoginCardState captcha(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState state, LoginCardState formState) {
        LoginJudgment.Captcha picked = result.judgment().captcha();
        LoginScreenDigest digest = result.digest();
        Optional<String> image = picked == null || !onWorkingTab(entry, tab) ? Optional.empty()
            : digest.element(picked.image()).flatMap(element -> elements.capture(entry.browserKey, tab, digest.timeOrigin(), element));
        if (image.isEmpty()) {
            return unknown(entry, formState);
        }
        String refresh = null;
        Optional<LoginScreenDigest.Element> other = digest.element(picked.refresh()).filter(element -> LoginEntry.pressable(element, digest));
        if (other.isPresent()) {
            refresh = entry.elementId("captcha-refresh", tab, digest.timeOrigin(), other.get().n(), other.get().label());
            entry.actions.put(refresh, new LoginEntry.Pick(other.get(), digest.docOf(other.get()).orElseThrow(), false));
        }
        return state.withSteps(List.of(), null, new LoginCardState.Captcha(image.get(), refresh));
    }


    /**
     * 제공자의 정보 제공 동의 화면의 카드다(설계 「PR9 동의와 계정 고르기」). 항목 글과 허용 단추 번호를 보이고, 허용 단추는 사람이 "동의하고 계속" 을 누를 때
     * {@code action} 입구로만 누른다. 서버가 저절로 누르는 길은 없다. 값을 넣을 탭이 아니거나 누를 수 있는 허용 단추가 없으면 카드로 할 수 없는 화면이다.
     * 웹이 동의 카드를 그리기 전까지 "화면 열기" 를 크게 보이도록 화면 단추는 {@code primary} 다.
     */
    private LoginCardState consent(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment.Consent consent = result.judgment().consent();
        LoginScreenDigest digest = result.digest();
        Optional<LoginScreenDigest.Element> allow = consent == null ? Optional.empty()
            : digest.element(consent.allow()).filter(element -> LoginEntry.pressable(element, digest) && !element.label().isEmpty());
        if (allow.isEmpty() || !onWorkingTab(entry, tab)) {
            return unknown(entry, formState);
        }
        LoginCardState state = step(entry, formState, LoginStep.CONSENT, List.of(), null, null).withScreen(LoginCardState.PRIMARY);
        LoginScreenDigest.Element button = allow.get();
        String id = entry.elementId("consent-allow", tab, digest.timeOrigin(), button.n(), button.label());
        entry.actions.put(id, new LoginEntry.Pick(button, digest.docOf(button).orElseThrow(), false));
        return state.withConsent(new LoginCardState.Consent(consentItems(digest, consent), id), List.of());
    }


    /**
     * 제공자의 계정 고르기 화면의 카드다(설계 「PR9 동의와 계정 고르기」). 화면의 계정 항목을 보이고 사람이 고른 항목을 {@code action} 입구로 누른다. 동의
     * 안내가 함께 있으면 항목을 누르는 것이 곧 동의라 그 안내도 보인다. 허용 단추 번호는 항목에서 뺀다. 값을 넣을 탭이 아니거나 누를 수 있는 항목이 없으면
     * 카드로 할 수 없는 화면이다. 화면 단추는 동의 카드와 같은 까닭으로 {@code primary} 다.
     */
    private LoginCardState account(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        LoginJudgment.Consent consent = judgment.consent();
        AccountItems items = AccountItems.of(digest, judgment.accounts(), consent == null ? null : consent.allow());
        List<LoginScreenDigest.Element> pressable = items.items().stream().filter(element -> LoginEntry.pressable(element, digest)).toList();
        if (pressable.isEmpty() || !onWorkingTab(entry, tab)) {
            return unknown(entry, formState);
        }
        LoginCardState state = step(entry, formState, LoginStep.ACCOUNT, List.of(), null, null).withScreen(LoginCardState.PRIMARY);
        List<LoginCardState.Account> shown = new ArrayList<>();
        for (LoginScreenDigest.Element element : pressable) {
            List<String> chunks = items.chunks(element.n());
            String id = entry.elementId("account", tab, digest.timeOrigin(), element.n(), element.label());
            entry.actions.put(id, new LoginEntry.Pick(element, digest.docOf(element).orElseThrow(), false, chunks));
            shown.add(new LoginCardState.Account(id, chunks));
        }
        boolean informed = consent != null && !consent.items().isEmpty();
        return state.withConsent(informed ? new LoginCardState.Consent(consentItems(digest, consent), null) : null, shown);
    }


    /** 동의 안내의 항목 글이다. 판단이 고른 글 덩어리 번호의 화면 글이고 {@value #MAX_CONSENT_ITEMS}개까지다. */
    private static List<String> consentItems(LoginScreenDigest digest, LoginJudgment.Consent consent) {
        return consent.items().stream().flatMap(n -> digest.texts().stream().filter(text -> text.n() == n).findFirst().stream())
            .map(LoginScreenDigest.Text::text).limit(MAX_CONSENT_ITEMS).toList();
    }


    /** 판단이 실패했거나 호출 상한인 화면의 카드다. 끝인지 모르므로 큰 화면 단추로 사람이 화면에서 확인하게 한다. */
    private static LoginCardState failed(LoginEntry entry, LoginCardState formState) {
        return unknown(entry, formState);
    }


    private static LoginCardState unknown(LoginEntry entry, LoginCardState formState) {
        return step(entry, formState, LoginStep.UNKNOWN, List.of(), null, null).withScreen(LoginCardState.PRIMARY);
    }


    /** 판정 식 카드의 사이트, 탭, 계정 사이트를 두고 단계, 칸, 알림, 승인 화면을 바꾼 카드다. 로그인 탭이 있으면 진행 기록의 단계도 바꾼다. */
    static LoginCardState step(LoginEntry entry, LoginCardState formState, LoginStep step, List<String> fields, String notice,
        LoginApproval approval) {
        if (entry.tab != null) {
            entry.step = step;
            entry.notice = notice;
            entry.passOnceAccepted();
        }
        if (approval == null) {
            entry.actions.clear();
        }
        return new LoginCardState(formState.site(), formState.siteName(), step, fields, notice, formState.tab(), approval, List.of(), formState.provider(),
            null, null);
    }
}
