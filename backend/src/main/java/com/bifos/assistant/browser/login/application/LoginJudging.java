package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 카드의 상태를 판단 결과로 채운다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 「PR8 단계와 카드」).
 *
 * <p>카드를 읽을 때 지금 화면의 지문에 판단이 없으면 뒤에서 판단을 시작하고 {@code JUDGING} 을 돌려준다. 같은 문서에서 앞서 보인 판단이 있으면 새 판단이 끝날
 * 때까지 그 카드를 그대로 돌려 입력하던 칸이 사라지지 않게 한다(rule-69). 판단 실패와 호출 상한은 {@code UNKNOWN} 과 큰 화면 단추다. 끝({@code DONE})은
 * 판정 식이 정하고, 판단만 끝이라고 보면 승인 패널 없는 {@code SETTLED} 다. 판단을 부를 실행을 모르거나 화면 요약을 읽지 못하면 판정 식 카드를 그대로
 * 둔다. 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginJudging {

    /** 넣기 직전에 판단을 기다리는 상한이다. 판단 실행의 상한(20초)보다 조금 길다. */
    private static final Duration WAIT = Duration.ofSeconds(25);

    private final LoginElements elements;
    private final LoginJudge judge;
    private final LoginCards cards;
    private final BackgroundTasks tasks;
    private final Clock clock;


    /**
     * 판정 식으로 만든 카드({@code formState})를 그 탭의 판단으로 바꾼다.
     *
     * @param tab 판단할 탭. 로그인 탭이 없으면 멈춘 탭이다
     * @param after 넣거나 누른 뒤의 화면인가. 참이면 판정 식이 이미 화면이 그대로이기를 기다렸으니 1초를 다시 기다리지 않고 앞 카드도 돌려주지 않는다
     */
    LoginCardState card(LoginEntry entry, String tab, LoginCardState formState, boolean after) {
        if (!judgeable(entry) || entry.finished || entry.expiredBack || formState.step() == LoginStep.DONE) {
            return formState;
        }
        Optional<LoginScreenDigest> read = elements.digest(entry.userId, tab);
        if (read.isEmpty()) {
            return formState;
        }
        LoginScreenDigest digest = read.get();
        String print = digest.fingerprint();
        Optional<JudgeSlot.Result> found = entry.judges.result(print);
        if (found.isEmpty()) {
            JudgeSlot.Start start = entry.judges.begin(print, clock.instant(), !after);
            if (start == JudgeSlot.Start.STARTED) {
                startJudging(entry, digest, print);
                found = entry.judges.result(print);
            } else if (start == JudgeSlot.Start.LIMIT) {
                return unknown(entry, formState);
            }
        }
        if (found.isEmpty()) {
            JudgeSlot.Result shown = entry.shown;
            if (!after && shown != null && tab.equals(entry.shownTab) && shown.digest().timeOrigin() == digest.timeOrigin()) {
                return state(entry, tab, shown, formState);
            }
            return new LoginCardState(formState.site(), formState.siteName(), LoginStep.JUDGING, List.of(), null, formState.tab(), null, List.of(),
                formState.provider(), null, LoginCardState.SECONDARY);
        }
        entry.shown = found.get();
        entry.shownTab = tab;
        return state(entry, tab, found.get(), formState);
    }


    /**
     * 그 화면의 판단을 지금 받는다. 값을 넣기 직전에 카드가 보인 판단을 그 화면으로 옮기지 못했을 때 쓴다. 다른 판단이 돌고 있으면 끝나기를 기다린다.
     *
     * @return 판단 결과. 판단을 부를 실행을 모르거나, 호출 상한이거나, 기다림이 끝나도 없으면 빈 값이다
     */
    Optional<JudgeSlot.Result> now(LoginEntry entry, LoginScreenDigest digest) {
        String print = digest.fingerprint();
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
        try {
            judged = judge.judge(ask(entry), digest);
        } finally {
            entry.judges.end(print, new JudgeSlot.Result(judged.orElse(null), digest, clock.instant()));
        }
        return entry.judges.result(print);
    }


    /** 판단할 수 있는 기록인가. 판단을 부를 실행이 있고, 저장값을 넣은 흐름이면 카드로 받은 값이 있어야 한다({@link LoginEntry#savedFilled}). */
    private static boolean judgeable(LoginEntry entry) {
        return entry.judgeOrigin != null && (!entry.savedFilled || entry.username != null);
    }


    /** 카드에 보인 판단의 간편 로그인 선택지다. 이름은 제공자 사이트의 이름표이고, 글이 비었거나 저장 상한을 넘는 단추는 뺀다. */
    static List<LoginCardState.Option> options(JudgeSlot.Result result) {
        List<LoginCardState.Option> found = new ArrayList<>();
        LoginJudgment judgment = result == null ? null : result.judgment();
        if (judgment == null || !judgment.login()) {
            return found;
        }
        for (LoginJudgment.Provider provider : judgment.providers()) {
            result.digest().element(provider.n()).map(LoginScreenDigest.Element::label)
                .filter(label -> !label.isEmpty() && label.length() <= LoginMethod.MAX_TEXT && found.stream().noneMatch(each -> each.label().equals(label)))
                .ifPresent(label -> found.add(new LoginCardState.Option(LoginSites.name(provider.site()), label)));
        }
        return found;
    }


    /** 판단을 뒤에서 시작한다. 띄우지 못하면 그 지문을 판단 실패로 끝내 진행 중 표시가 남지 않게 한다. 카드는 {@code UNKNOWN} 이 된다. */
    private void startJudging(LoginEntry entry, LoginScreenDigest digest, String print) {
        JudgeSlot slot = entry.judges;
        try {
            LoginJudgeAsk ask = ask(entry);
            tasks.start("login-judge", () -> {
                Optional<LoginJudgment> judged = Optional.empty();
                try {
                    judged = judge.judge(ask, digest);
                } finally {
                    slot.end(print, new JudgeSlot.Result(judged.orElse(null), digest, clock.instant()));
                }
            });
        } catch (RuntimeException ex) {
            log.warn("로그인 판단을 띄우지 못했다: failure={}", ex.getClass().getSimpleName());
            slot.end(print, new JudgeSlot.Result(null, digest, clock.instant()));
        }
    }


    /** 판단의 물음과 맥락이다. 진행 기록이 쥔 아이디와 비밀번호는 요약에서 가리도록 넘긴다(스펙 REQ7). */
    private static LoginJudgeAsk ask(LoginEntry entry) {
        List<String> held = new ArrayList<>();
        for (byte[] value : new byte[][] {entry.username, entry.password}) {
            if (value != null && value.length > 0) {
                held.add(new String(value, StandardCharsets.UTF_8));
            }
        }
        boolean submitted = entry.progress.submitted().isPresent();
        String provider = entry.provider == null ? null : entry.provider.accountSite;
        return new LoginJudgeAsk(entry.userId, entry.judgeOrigin, false, submitted ? JudgeQuestion.AFTER_SUBMIT : JudgeQuestion.FIRST,
            entry.site, provider, entry.step, submitted, held);
    }


    /** 판단 하나로 카드를 만든다. 판단의 단계와 카드 단계의 대응은 설계 「PR8 판단 호출」 의 단계 표다. */
    private LoginCardState state(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState) {
        LoginJudgment judgment = result.judgment();
        if (judgment == null) {
            return unknown(entry, formState);
        }
        if (!judgment.login()) {
            return step(entry, formState, LoginStep.NOT_LOGIN, List.of(), null, null).withScreen(LoginCardState.PRIMARY);
        }
        return switch (judgment.stage()) {
            case CREDENTIALS, WRONG -> credentials(entry, judgment, result, formState);
            case CODE -> judgment.code() == null ? unknown(entry, formState) : step(entry, formState, LoginStep.CODE, List.of("code"), null, null);
            case APPROVAL -> step(entry, formState, LoginStep.SETTLED, List.of(), null, entry.approval(tab, result, clock.instant()));
            case DONE -> step(entry, formState, LoginStep.SETTLED, List.of(), null, null);
            default -> unknown(entry, formState);
        };
    }


    private LoginCardState credentials(LoginEntry entry, LoginJudgment judgment, JudgeSlot.Result result, LoginCardState formState) {
        List<String> fields = new ArrayList<>();
        if (judgment.username() != null) {
            fields.add("username");
        }
        if (judgment.password() != null) {
            fields.add("password");
        }
        List<LoginCardState.Option> options = options(result);
        if (fields.isEmpty() && options.isEmpty()) {
            return unknown(entry, formState);
        }
        boolean wrong = judgment.stage() == JudgeStage.WRONG;
        LoginCardState state = step(entry, formState, wrong ? LoginStep.WRONG : LoginStep.CREDENTIALS, fields, wrong ? "wrong" : null, null);
        if (entry.provider != null || entry.progress.submitted().isPresent()) {
            return state;
        }
        return cards.offer(entry.userId, entry.site.isEmpty() ? formState.site() : entry.site, state, result.digest().url(), options, entry.methodMissing);
    }


    private static LoginCardState unknown(LoginEntry entry, LoginCardState formState) {
        return step(entry, formState, LoginStep.UNKNOWN, List.of(), null, null).withScreen(LoginCardState.PRIMARY);
    }


    /** 판정 식 카드의 사이트, 탭, 계정 사이트를 두고 단계, 칸, 알림, 승인 화면을 바꾼 카드다. 로그인 탭이 있으면 진행 기록의 단계도 바꾼다. */
    private static LoginCardState step(LoginEntry entry, LoginCardState formState, LoginStep step, List<String> fields, String notice,
        LoginApproval approval) {
        if (entry.tab != null) {
            entry.step = step;
            entry.notice = notice;
        }
        if (approval == null) {
            entry.actions.clear();
        }
        return new LoginCardState(formState.site(), formState.siteName(), step, fields, notice, formState.tab(), approval, List.of(), formState.provider(),
            null, null);
    }
}
