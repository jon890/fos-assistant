package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 넘기기마다 하나인 카드 로그인 진행 기록이다(in-chat-login 설계 「PR1 카드 API」). 끝나면 저장하고 로그인 탭과 잠금을 놓는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserLogins {

    /** 받은 값과 마지막 요청 뒤 로그인 탭을 두는 시간이다. */
    static final Duration LIFETIME = Duration.ofMinutes(10);
    /**
     * 작업 탭 확인이 거절된 뒤 같은 로그인 화면이면 카드 읽기와 판단이 작업 탭을 다시 열지 않는 동안이다. 카드 읽기가 되풀이될 때마다 작업 탭에서 사이트를
     * 다시 열면 사이트가 자동 접근으로 막을 수 있다. 지나면 사람이 로그인 탭 밖(휴대폰 앱 등)에서 마쳤을 수 있어 한 번 더 본다. 사람이 누른 마침은 이 동안과
     * 상관없이 한 번 본다.
     */
    static final Duration WORK_RECHECK = Duration.ofMinutes(1);
    private static final Set<String> ALL_FIELDS = Set.of("username", "password", "code");
    /** 제출에 한 번 쓰고 저장 후보에 넣지 않는 칸이다(설계 DECISION51). */
    private static final List<String> ONE_TIME = List.of("code", "answer", "captcha");
    /** 사람이 보낸 값을 사이트에 넣지 못한 카드의 안내다. 웹이 "값을 넣지 못했어요" 를 보인다. */
    static final String UNFILLED = "unfilled";
    /** 원격 화면을 넘기기 전에 유지 선택을 켜는 판단 단계다. 사이트가 카드 제출을 받지 않아 원격 화면으로 가는 흔한 경우가 거절과 틀림이다. */
    private static final Set<JudgeStage> SCREEN_KEEP_STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.WRONG, JudgeStage.REJECTED);

    private final BrowserLoginDriver driver;
    private final LoginJudging judging;
    private final LoginFill loginFill;
    private final LoginSubmitWatch watcher;
    private final LoginKeepRecords keepRecords;
    private final LoginCards cards;
    private final ProviderSteps steps;
    private final Clock clock;
    private final Map<UUID, LoginEntry> entries = new ConcurrentHashMap<>();
    /** 카드가 닫힌 넘기기와 닫힌 때다. 닫힌 뒤 늦게 온 요청이 기록을 다시 만들지 못하게 하고, {@link #LIFETIME} 뒤에 뺀다. */
    private final Map<UUID, Instant> closed = new ConcurrentHashMap<>();
    /** 다시 로그인이 카드에 넘기려고 맡긴 진행 기록이다. 로그인 탭 번호가 열쇠이고 {@link #adopt} 나 {@link #dispose} 가 꺼낸다. */
    private final Map<String, LoginEntry> parked = new ConcurrentHashMap<>();
    /** 닫기를 확인하지 못한 로그인 탭이다. 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    private final LoginTabCleanup cleanup = new LoginTabCleanup();


    /** 비서가 로그인 주소로 알렸고 저장한 로그인이 없어 판단 없이 적은 넘기기다. {@link LoginCards#markUnjudged} 를 본다. */
    public void unjudged(UUID key, Long userId, String site) {
        cards.markUnjudged(key, userId, site);
    }


    /** 판단을 부를 실행 없이 카드를 읽는다. 판정 식 카드다. */
    public LoginCardState view(Long userId, UUID key, String stuckTab) {
        return view(userId, key, stuckTab, null);
    }


    /**
     * 카드의 지금 상태다. 진행 기록에 로그인 탭이 있으면 그 탭을, 없으면 멈춘 탭을 판정하고 판단으로 카드를 채운다(설계 「PR8 단계와 카드」). 카드가 열린 동안
     * 웹이 되풀이해 부르고, 그사이 로그인이 끝났으면 저장한 뒤 끝을 돌려준다.
     *
     * @param key 넘기기 공개 번호
     * @param stuckTab 넘기기가 남긴 탭
     * @param origin 그 넘기기를 낸 실행. 판단을 그 실행으로 돌린다. 없으면 판단하지 않는다
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState view(Long userId, UUID key, String stuckTab, Long origin) {
        Optional<LoginCardState> basic = cards.unjudgedCard(userId, key, stuckTab, closed.containsKey(key), entries.get(key));
        if (basic.isPresent()) {
            return basic.get();
        }
        LoginEntry entry = origin == null || closed.containsKey(key) ? entries.get(key)
            : entries.computeIfAbsent(key, ignored -> new LoginEntry(userId, clock.instant()));
        if (entry == null || !Objects.equals(entry.userId, userId)) {
            return cards.fresh(userId, stuckTab);
        }
        String pressed = entry.pressedKind;
        if (pressed != null && !entry.ended && !closed.containsKey(key)) {
            // 접힌 동안은 뒤 따라가기만 잠금을 잡는다. 웹의 읽기는 잠금 없이 접힌 상태를 받아 같은 기록을 두고 겨루지 않는다
            return LoginCards.state(entry, null).asWorking(pressed);
        }
        if (!entry.lock.tryLock()) {
            // 요청이 잠금을 쥔 동안의 읽기는 오류 대신 마지막으로 알던 단계를 돌려준다. 사람이 보낸 값을 판단하고 넣는 중이면 판단 중이다
            if (closed.containsKey(key)) {
                throw busy();
            }
            return Optional.ofNullable(LoginCards.lastKnown(entry)).or(() -> LoginCards.submitting(entry)).orElseThrow(BrowserLogins::busy);
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
            if (entry.finished || entry.tab == null) {
                return entry.finished ? LoginCards.state(entry, null)
                    : cards.watched(entry, judging.card(entry, stuckTab, cards.fresh(userId, stuckTab), false));
            }
            if (entry.stalled) {
                // 누른 뒤 상한 안에 정해지지 않아 펼친 카드다. 다음 누르기까지 같은 단계를 돌려준다
                return LoginCards.state(entry, null).withScreen(LoginCardState.PRIMARY);
            }
            if (entry.reenter) {
                // 다시 넣어 달라는 동안은 화면을 다시 판정하지 않고 같은 칸을 돌려준다. 카드를 새로 그려도 칸이 남는다
                return LoginCards.reenter(entry);
            }
            return viewTab(entry, userId);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 로그인 탭을 판정하고 판단으로 카드를 채운다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    LoginCardState viewTab(LoginEntry entry, Long userId) {
        int checks = entry.workChecks;
        if (entry.dialogOpen) {
            // 닫지 않은 확인 창이 떠 있으면 탭의 스크립트가 멈춰 화면을 읽지 못한다. 사람이 원격 화면에서 답을 고른다
            entry.step = LoginStep.UNKNOWN;
            return LoginCards.state(entry, null).withScreen(LoginCardState.PRIMARY);
        }
        Judged judged = steps.settle(entry, driver.judge(userId, entry.working(), entry.progress));
        // 승인을 기다리는 사이 새 비밀번호 화면을 거쳤으면 끝나도 저장하지 않는다
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        LoginCardState state = LoginCards.state(entry, judged.form(), settle(entry, judged));
        if (entry.finished) {
            return state;
        }
        boolean offer = entry.provider == null && entry.progress.submitted().isEmpty() && judged.form() != null;
        state = judging.card(entry, entry.working().tab(), offer ? cards.offer(userId, entry.site, state, judged.form(), false, List.of(),
            entry.methodMissing) : state, false);
        return unfilled(entry, judgedEnd(entry, state, judged.form(), checks));
    }


    /**
     * 사람이 보낸 값을 넣지 못한 뒤의 카드면 {@code unfilled} 안내를 달고 "화면에서 직접 할게요" 를 큰 단추로 둔다. 다음 넣기까지 칸을 보이는 카드 읽기마다
     * 단다. 끝났거나 칸이 없는 단계(승인 기다림, 동의)로 바뀌면 안내를 지운다. 판단 중과 알 수 없음이면 다음 읽기까지 둔다.
     */
    static LoginCardState unfilled(LoginEntry entry, LoginCardState state) {
        if (!entry.unfilled) {
            return state;
        }
        if (entry.finished || state.step() == LoginStep.DONE || (state.fields().isEmpty() && state.step() != LoginStep.JUDGING
            && state.step() != LoginStep.UNKNOWN)) {
            entry.unfilled = false;
            return state;
        }
        return state.withNotice(UNFILLED).withScreen(LoginCardState.PRIMARY);
    }


    /**
     * 판단과 끝 확인이 끝이라고 본 카드는 작업 탭에서 로그인 화면이 사라졌는지 확인한 뒤에만 끝으로 돌려준다(설계 「PR8 로그인 끝」). 로그인 탭이 로그인
     * 호스트를 떠난 것만으로 끝을 본 경우에도 실제 세션은 작업 탭이 확인한다. 확인하지 못하면 승인 기다림으로 두어 카드가 끝 안내를 보인 뒤 서버의 마침
     * 확인에서 거절되는 모순을 만들지 않는다. 값 넣기, 단추 누르기, 다시 요청도 같은 확인을 거친다. {@code checks} 는 요청을 시작할 때의
     * {@link LoginEntry#workChecks} 다. 그 요청 안에서 작업 탭 확인이 이미 거절됐으면 사이트 화면의 지문이 바뀌었어도 다시 열지 않는다. 진행 기록의
     * 잠금을 쥔 쪽이 부른다.
     */
    LoginCardState judgedEnd(LoginEntry entry, LoginCardState state, LoginForm form, int checks) {
        if (state.step() != LoginStep.DONE || entry.finished || "reenter".equals(state.notice())) {
            return state;
        }
        if (entry.workChecks != checks) {
            entry.step = LoginStep.SETTLED;
            return LoginCards.state(entry, form);
        }
        return finishWithWork(entry, false) ? LoginCards.state(entry, null) : LoginCards.state(entry, form);
    }


    /** 받은 값을 칸에 넣고 제출한 뒤 다음 단계를 돌려주고 값을 지운다. 처음이면 새 로그인 탭을 연다. 겹치거나 사람이 쥐고 있으면 {@link ApiException} 이다. */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values) {
        return submit(userId, key, stuckTab, values, null);
    }


    /** 판단을 그 넘기기를 낸 실행({@code origin})으로 돌리는 제출이다. "판단 전" 넘기기의 첫 제출은 이 실행으로 로그인 탭을 판단한다. */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values, Long origin) {
        try {
            // 카드가 닫힌 뒤 늦게 온 요청이면 다시 만든 기록을 빼고 새 로그인 탭을 열지 않는다
            LoginEntry entry = lockedLoginEntry(userId, key);
            try {
                entry.submitting = true;
                entry.touchedAt = clock.instant();
                // 한 번 쓰는 값은 이 요청 안에서 시작한 판단의 요약에서만 가리고, 요청이 끝나면 놓는다(설계 DECISION51)
                entry.oneTime = ONE_TIME.stream().map(values::get).flatMap(Optional::stream).toList();
                Optional<String> shown = entry.tab == null && !entry.finished && !entry.reenter ? cards.takeUnjudged(key, userId) : Optional.empty();
                if (shown.isPresent()) {
                    entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
                    entry.valuesAt = entry.valuesAt == null ? clock.instant() : entry.valuesAt;
                    int before = entry.presses;
                    return collapse(entry, before, pressedKind(values), cards.firstSubmit(this, judging, entry, userId, stuckTab, values, shown.get()));
                }
                int before = entry.presses;
                return collapse(entry, before, pressedKind(values), submitLocked(entry, userId, stuckTab, values));
            } finally {
                entry.oneTime = List.of();
                entry.submitting = false;
                entry.lock.unlock();
            }
        } finally {
            values.wipe();
        }
    }


    private LoginCardState submitLocked(LoginEntry entry, Long userId, String stuckTab, LoginValues values) {
        if (entry.finished) {
            return LoginCards.state(entry, null);
        }
        if (entry.reenter) {
            // 원격 화면으로 끝난 로그인의 값을 다시 받았다. 사이트에 넣지 않고 저장한다
            values.get("username").ifPresent(value -> entry.username = LoginEntry.replace(entry.username, value));
            values.get("password").ifPresent(entry::usePassword);
            finish(entry);
            return LoginCards.state(entry, null);
        }
        if (entry.tab == null && !cards.openTab(entry, userId, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        return fillAndApply(entry, userId, values);
    }


    /** 받은 값을 넣고 제출한 뒤의 판정으로 단계를 정한다. 실제로 넣고 제출한 아이디와 비밀번호만 저장 후보로 둔다. */
    LoginCardState fillAndApply(LoginEntry entry, Long userId, LoginValues values) {
        // 앞서 보인 판단은 넣을 칸을 찾는 데 쓰고 넣은 뒤에 잊는다
        pressing(entry, false);
        Judged filled = loginFill.fill(entry, values).orElseGet(() -> driver.fill(userId, entry.working(), entry.progress, values));
        entry.shown = null;
        Judged judged = steps.afterFill(entry, filled);
        // 값을 넣지 못했으면 카드를 접지 않고 칸과 안내를 그대로 보인다(collapse). 까닭은 LoginFill 이 로그에 남긴다
        entry.unfilled = !judged.submitted();
        if (judged.submitted()) {
            // 실제로 칸에 넣고 제출한 값만 저장 후보로 삼는다. 새로 제출했으니 앞선 승인 화면은 잊는다
            values.get("username").ifPresent(value -> entry.username = LoginEntry.replace(entry.username, value));
            values.get("password").ifPresent(entry::usePassword);
            entry.valuesAt = entry.valuesAt == null ? clock.instant() : entry.valuesAt;
            // 인증번호나 답만 넣은 제출은 세지 않는다. 세면 틀린 인증번호 뒤에 서버가 요청 단추를 다시 눌러 앞 번호가 무효가 된다
            if (values.get("username").isPresent() || values.get("password").isPresent()) {
                entry.submits++;
                // 글 없이 돌아옴을 알아보는 데 쓰고, 새 값이라 앞서 확인 안 됨으로 저장한 표시는 이 값의 것이 아니다
                entry.lastFilled = Stream.of("username", "password").filter(kind -> values.get(kind).isPresent()).collect(Collectors.toUnmodifiableSet());
                entry.savedAs = null;
            }
            entry.forgetApproval();
        }
        return unfilled(entry, applied(entry, judged));
    }


    /**
     * 넣거나 누르기 직전에 부른다. 누르기 차례를 올리고, 원격 화면을 열지 않은 로그인 탭이면 그 탭의 브라우저 확인 창을 받기 시작한다(설계 「오류 창의 글을
     * 모은다」 2). 받기는 {@link #collapse} 나 뒤 따라가기가 끝낼 때 멈춘다.
     */
    void pressing(LoginEntry entry) {
        pressing(entry, true);
    }


    private void pressing(LoginEntry entry, boolean forget) {
        if (forget) {
            entry.pressed();
        } else {
            entry.filling();
        }
        if (entry.tab != null && entry.watch == null && entry.dialogWatch == null) {
            String tab = entry.working().tab();
            entry.dialogWatch = watcher.dialogs(entry.userId, entry.working(), entry, open -> driver.dialog(tab, open));
        }
    }


    /**
     * 누르기 요청이 끝난 카드다. 이 요청에서 값을 넣거나 눌러 누르기 차례가 올랐고 로그인이 끝나지 않았으면 기록에 누른 종류를 적고 {@code WORKING} 으로
     * 접는다(설계 「PR11 접힌 줄과 서버 단계」). 부르는 쪽이 뒤 따라가기를 시작한다. 값을 넣지 못하고 끝났거나 접지 않는 누르기({@code kind} 가 null)면 받은
     * 상태 그대로이고 확인 창 받기를 멈춘다. 누르기 차례가 올랐어도 받은 값을 사이트에 넣지 못했으면({@link LoginEntry#unfilled}) 접지 않는다. 진행 기록의
     * 잠금을 쥔 쪽이 부른다.
     */
    LoginCardState collapse(LoginEntry entry, int before, String kind, LoginCardState state) {
        if (kind == null || entry.finished || entry.ended || entry.presses == before || entry.unfilled || state.step() == LoginStep.DONE) {
            entry.stopDialogs();
            return state;
        }
        entry.pressedKind = kind;
        entry.pressedAt = clock.instant();
        entry.folded = state;
        return state.asWorking(kind);
    }


    /** 진행 기록이 쓰는 시계의 지금이다. 뒤 따라가기가 같은 시계로 상한을 센다. */
    Instant now() {
        return clock.instant();
    }


    /** 접은 누르기가 상한 안에 정해지지 않았다. 승인 패널 없는 {@code SETTLED} 로 두고 다음 누르기까지 그 단계를 돌려준다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    LoginCardState stall(LoginEntry entry) {
        entry.step = LoginStep.SETTLED;
        entry.notice = null;
        entry.forgetApproval();
        entry.stalled = true;
        return LoginCards.state(entry, null).withScreen(LoginCardState.PRIMARY);
    }


    /** 카드 값의 누른 종류다. 아이디나 비밀번호면 {@code credentials}, 인증번호면 {@code code}, 보안 질문의 답이나 그림 글자면 {@code answer} 다. */
    private static String pressedKind(LoginValues values) {
        if (values.get("username").isPresent() || values.get("password").isPresent()) {
            return LoginCardMarks.CREDENTIALS;
        }
        if (values.get("code").isPresent()) {
            return LoginCardMarks.CODE;
        }
        return LoginCardMarks.ANSWER;
    }


    /** 넣거나 누른 뒤의 판정으로 단계를 정하고, 끝났으면 저장한다. 끝나지 않았으면 바뀐 화면을 바로 판단한다. */
    LoginCardState applied(LoginEntry entry, Judged judged) {
        int checks = entry.workChecks;
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        entry.notice = judged.step() == LoginStep.WRONG ? "wrong" : null;
        if (judged.step() == LoginStep.DONE) {
            finishWithWork(entry, false);
            return LoginCards.state(entry, judged.form());
        }
        entry.step = judged.step();
        LoginCardState state = LoginCards.state(entry, judged.form());
        return entry.finished ? state : judgedEnd(entry, judging.card(entry, entry.working().tab(), state, true), judged.form(), checks);
    }


    /**
     * 카드가 원격 화면을 연다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 열고, 그 탭에 제출 감지를 건다(설계 「PR2 저장」 의 원격 화면 예외). 돌려준
     * {@code tab} 이 화면으로 열 탭이다. 로그인 탭을 열지 못하면(공개 웹 주소나 {@code https} 가 아님) 멈춘 탭을 감지 없이 연다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState screen(Long userId, UUID key, String stuckTab) {
        LoginEntry entry = lockedLoginEntry(userId, key);
        try {
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            // 원격 화면을 연 뒤에는 사람이 볼 확인 창을 서버가 닫지 않는다
            entry.stopDialogs();
            // 사람이 화면에서 직접 하기로 했으니 넣지 못했다는 안내는 그만 보인다
            entry.unfilled = false;
            // 원격 화면으로 직접 로그인하는 동안도 카드가 사람 차지로 남게 마지막 요청 시각을 갱신한다(browser-lock 설계 「주인 판정」)
            entry.touchedAt = clock.instant();
            // 기본 칸 카드에서 화면을 열었으면 그 뒤로는 지금처럼 판단한다
            cards.takeUnjudged(key, userId);
            cards.noteScreen(entry, userId, stuckTab);
            if (entry.tab == null && !cards.openTab(entry, userId, stuckTab)) {
                return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
            }
            if (entry.watch == null) {
                entry.watch = watcher.watch(userId, entry.working(), values -> entry.capture(values, clock.instant()));
                keepBeforeScreen(entry);
            }
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, entry.working().tab());
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 카드가 보인 판단이 로그인 칸 단계({@code credentials}, {@code wrong}, {@code rejected})이고 유지 선택을 골랐으면 화면을 넘기기 전에 켠다(login-keep
     * 설계 「원격 화면」, 스펙 REQ4). 화면을 넘기려고 판단을 새로 부르지 않는다. 판단 없는 기본 칸 카드와 {@code human} 판단은 켜지 않는다. 켰는지는 제출
     * 감지가 받은 켜짐으로 로그인이 끝날 때 정한다. 실패하면 켜지 않은 것으로 보고 화면을 넘긴다.
     */
    private void keepBeforeScreen(LoginEntry entry) {
        JudgeSlot.Result shown = entry.shown;
        if (shown == null || shown.judgment() == null || !SCREEN_KEEP_STAGES.contains(shown.judgment().stage()) || shown.judgment().keep() == null) {
            return;
        }
        try {
            KeepPress keep = driver.keepBeforeScreen(entry, shown);
            log.info("login keep before screen result={}", keep);
        } catch (RuntimeException ex) {
            log.info("login keep before screen failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 사람이 원격 화면에서 「다 했어요」 를 눌렀다. 제출 감지가 받은 값이 있고 로그인 탭에 로그인 칸이 남지 않았으면 끝난 것으로 보고 저장한다. 값을 받지
     * 못했고 저장할 수 있으면 {@code reenter} 로 아이디와 비밀번호 칸을 다시 보이게 한다. 카드가 넣을 칸을 찾지 못한 화면에서 연 원격 화면이면 다시 묻지 않는다. 그 밖에는 저장 없이 끝을 돌려주고, 카드 닫기가 로그인 탭을 닫는다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState done(Long userId, UUID key) {
        LoginEntry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, userId) || entry.watch == null) {
            return new LoginCardState("", "", LoginStep.DONE, List.of(), null, null);
        }
        if (entry.pressedKind != null || !entry.lockSoon()) {
            throw busy();
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            // 받은 값은 판정이 끝난 뒤에 꺼낸다. 판정이 예외(사람 잠금 등)로 끝나거나 탭을 읽지 못하면 값을 그대로 두고 다시 누르게 한다.
            // 간편 로그인 팝업이 스스로 닫혔으면 사이트로 돌아온 화면으로 끝을 본다
            // 사이트가 로그인 뒤 유지 질문을 띄웠으면 사람이 화면을 돌려준 지금 서버가 유지 단추를 누른다(login-keep 스펙 REQ4)
            judging.keepAskAfterScreen(entry);
            return cards.screenDone(entry, steps.settle(entry, driver.judge(userId, entry.working(), LoginForm.Progress.FRESH)), this::finish);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 다시 로그인이 남긴 로그인 탭을 카드가 이어받는다(설계 「PR3 꺼내기 전 확인」). 받은 값이 없어 저장하지 않고, 기록이 있거나 닫혔으면 탭을 닫는다. */
    public void adopt(UUID key, Long userId, Relogin result) {
        if (result.tab() == null) {
            return;
        }
        // 카드를 읽기만 하며 만든 빈 기록은 다시 로그인이 남긴 탭의 기록으로 바꾼다
        Optional.ofNullable(entries.get(key)).filter(found -> found.tab == null && !found.finished).ifPresent(found -> entries.remove(key, found));
        LoginEntry entry = taken(userId, result.tab());
        entry.tab = result.tab();
        entry.site = result.site();
        entry.progress = result.progress();
        entry.step = result.step();
        entry.notice = result.step() == LoginStep.WRONG ? "wrong" : null;
        // 카드가 이어받은 뒤의 판단은 실행이 끝난 뒤라 사용자의 예비 자리에서 센다
        entry.child = false;
        if (closed.containsKey(key) || entries.putIfAbsent(key, entry) != null) {
            cleanup.close(entry, ALL_FIELDS, driver, steps);
            return;
        }
        // 등록하는 사이 카드가 닫혔을 수 있다. 닫기가 이 기록을 보지 못하고 지나갔으면 여기서 회수한다
        if (closed.containsKey(key) && entries.remove(key, entry)) {
            cleanup.close(entry, ALL_FIELDS, driver, steps);
        }
    }


    /** 다시 로그인이 카드에 넘기지 않는 로그인 탭을 칸을 비운 뒤 닫는다. 닫힌 것을 확인하지 못하면 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    public void dispose(Long userId, LoginTab tab) {
        cleanup.close(taken(userId, tab), ALL_FIELDS, driver, steps);
    }


    /** 기억한 방식으로 다시 로그인하다 멈춘 진행 기록을 맡긴다. 간편 로그인의 팝업까지 {@link #adopt} 가 이어받고 {@link #dispose} 가 닫는다. */
    void park(LoginEntry entry) {
        parked.put(entry.tab.tab(), entry);
    }


    /** 다시 로그인이 카드에 넘기지 않는 진행 기록을 로그인 탭과 간편 로그인 팝업까지 칸을 비운 뒤 닫는다. */
    void discard(LoginEntry entry) {
        cleanup.close(entry, ALL_FIELDS, driver, steps);
    }


    /** 맡긴 진행 기록을 꺼낸다. 없으면 그 로그인 탭만 가진 새 기록이다. */
    private LoginEntry taken(Long userId, LoginTab tab) {
        LoginEntry entry = Optional.ofNullable(parked.remove(tab.tab())).filter(found -> Objects.equals(found.userId, userId))
            .orElseGet(() -> new LoginEntry(userId, clock.instant()));
        entry.tab = tab;
        return entry;
    }


    /**
     * 카드가 닫혔다. 작업 탭에서 확인한 승인 완료만 저장한다. 넣은 칸을 비우고 로그인 탭을 닫은 뒤 잠금을 놓는다.
     * 기록이 없으면 아무것도 하지 않는다. 진행 중인 요청은 끝난 뒤 정리하고, 승인 확인이 끊겨도 탭과 잠금을 놓는다.
     *
     * @param done 사람이 끝냈다고 닫았는가
     */
    public void end(UUID key, boolean done) {
        // 닫힌 표시를 기록을 빼기 전에 둔다. 그 뒤에 잠금을 잡은 요청은 이 표시를 보고 물러난다
        closed.put(key, clock.instant());
        cards.dropUnjudged(key);
        LoginEntry entry = entries.remove(key);
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            entry.ended = true;
            // 승인 대기만 저장을 시도한다. 확인이 끊기면 아래 정리가 탭과 잠금을 놓는다
            boolean confirmed = false;
            if (done && entry.pendingApproval()) {
                try {
                    confirmed = confirmApproval(entry);
                } catch (RuntimeException ex) {
                    log.warn("card login approval confirm failed kind={}", ex.getClass().getSimpleName());
                }
            }
            if (!confirmed) {
                cleanup.close(entry, ALL_FIELDS, driver, steps);
            }
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /** 마지막 카드 요청부터 {@link #LIFETIME} 이 지난 기록을 닫고 받은 지 그만큼 지난 값을 지운다(설계 DECISION25). 브라우저 점검 간격으로 돈다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void expire() {
        Instant cutoff = clock.instant().minus(LIFETIME);
        entries.forEach((key, entry) -> {
            // 요청이 잠금을 쥔 동안 수명을 바꿀 수 있어 잠금을 잡고 다시 본다. 잡지 못하면 다음 점검에서 본다(rule-68)
            if ((entry.touchedAt.isBefore(cutoff) || entry.valuesOutlived(cutoff)) && entry.lock.tryLock()) {
                try {
                    if (entry.touchedAt.isBefore(cutoff) && entry.tab == null && !entry.finished) {
                        // 카드를 읽기만 하며 만든 빈 기록은 닫힌 표시 없이 뺀다. 뒤늦게 넣어도 새 기록으로 받는다
                        entries.remove(key, entry);
                    } else if (entry.touchedAt.isBefore(cutoff)) {
                        end(key, false);
                    } else if (entry.valuesOutlived(cutoff)) {
                        entry.wipe();
                        entry.valuesAt = null;
                    }
                } finally {
                    entry.lock.unlock();
                }
            }
        });
        closed.values().removeIf(at -> at.isBefore(cutoff));
        cleanup.retry(driver, steps);
    }


    boolean confirmApproval(LoginEntry entry) {
        return confirmApproval(entry, true);
    }


    /**
     * 승인이 끝났는지 작업 탭으로 확인한다. {@code fresh} 면 사람이 누른 마침이라 앞선 거절과 상관없이 작업 탭을 한 번 본다. 같은 요청 안에서 이미 본
     * 뒤면 거짓으로 두어 작업 탭을 두 번 열지 않는다.
     */
    boolean confirmApproval(LoginEntry entry, boolean fresh) {
        return !entry.expiredBack
            && (entry.provider == null || steps.settle(entry, driver.judge(entry.userId, entry.working(), entry.progress)).step() == LoginStep.DONE)
            && finishWithWork(entry, fresh);
    }


    /**
     * 작업 탭에 로그인 화면이 남았는지 본 뒤 끝낸다. {@code fresh} 가 아니면 같은 로그인 화면에서 {@link #WORK_RECHECK} 안에 거절된 확인을 되풀이하지
     * 않는다.
     */
    private boolean finishWithWork(LoginEntry entry, boolean fresh) {
        if (entry.provider != null) {
            // 간편 로그인은 팝업이 돌아온 사이트 화면을 ProviderSteps 에서 확인한다.
            entry.step = LoginStep.DONE;
            finish(entry);
            return true;
        }
        String screen = workCheckKey(entry);
        Instant now = clock.instant();
        if (!fresh && screen.equals(entry.refusedWork) && entry.refusedWorkAt != null && now.isBefore(entry.refusedWorkAt.plus(WORK_RECHECK))) {
            // 같은 로그인 화면에서 작업 탭이 이미 로그인 화면이었다. 다시 열어도 같은 답이라 사이트를 또 열지 않는다
            entry.step = LoginStep.SETTLED;
            return false;
        }
        entry.workChecks++;
        if (!driver.resumeWork(entry.userId, entry.tab)) {
            entry.refusedWork = screen;
            entry.refusedWorkAt = now;
            entry.step = LoginStep.SETTLED;
            log.info("card login work tab still asks for login site={}", entry.site);
            return false;
        }
        entry.step = LoginStep.DONE;
        finish(entry, false);
        return true;
    }


    /** 작업 탭 확인의 거절을 기억하는 열쇠다. 로그인 탭에 마지막으로 보인 화면의 지문과 누르기 차례라, 사람이 무엇을 하거나 화면이 바뀌면 달라진다. */
    private static String workCheckKey(LoginEntry entry) {
        JudgeSlot.Result shown = entry.shown;
        String fingerprint = shown == null || shown.digest() == null ? "-" : shown.digest().fingerprint();
        return fingerprint + "#" + entry.presses;
    }


    /** 그 넘기기의 카드가 로그인하는 사이트다. 진행 기록이 없거나 아직 사이트를 모르면 빈 값이다. 열린 카드를 이어받을지 정할 때 쓴다. */
    public Optional<String> site(Long userId, UUID key) {
        return entry(userId, key).map(entry -> entry.site).filter(site -> site != null && !site.isEmpty());
    }


    /** 사람이 그 카드에서 마지막으로 요청을 보낸 시각이다. 기록이 없으면 빈 값이다. 로그인 카드가 사람 차지인 10분을 센다(browser-lock 설계). */
    public Optional<Instant> touchedAt(Long userId, UUID key) {
        return entry(userId, key).map(entry -> entry.touchedAt);
    }


    /** 주인의 진행 기록이다. 승인 카드의 단추와 다시 요청({@link LoginApprovals})이 잠근 뒤 쓴다. */
    Optional<LoginEntry> entry(Long userId, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, userId));
    }


    /** 원격 화면에서 끝낸 로그인은 저장한 뒤 기다리던 탭을 새로 고친다. */
    void finish(LoginEntry entry) {
        finish(entry, true);
    }


    /** 로그인이 끝났다. 묻지 않고 저장한 뒤 값을 지우고 로그인 탭을 닫는다. */
    private void finish(LoginEntry entry, boolean reloadStuck) {
        entry.finished = true;
        // 원격 화면에서 사람이 유지 선택을 켠 채 제출했으면 켠 사이트다. 꺼서 냈거나 켜 둔 선택이 없었으면 세지 않는다
        if (Boolean.TRUE.equals(entry.keptByScreen)) {
            entry.keptSites.add(entry.workingSite());
        }
        entry.reportKept(keepRecords);
        SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
        try {
            outcome = cards.save(entry);
        } finally {
            entry.notice = outcome.notice().orElse(null);
            entry.wipe();
            cleanup.close(entry, Set.of(), driver, steps);
            cards.reloadStuck(entry.userId, entry.site, entry.tab, reloadStuck);
        }
        log.info("card login finished site={} outcome={}", entry.site, outcome);
    }


    /** 그 넘기기의 기록을 만들거나 찾아 잠근다. 닫힌 넘기기면 기록을 빼고 {@code CONVERSATION_NOT_FOUND} 다. 부르는 쪽이 잠금을 푼다. */
    LoginEntry lockedLoginEntry(Long userId, UUID key) {
        LoginEntry entry = entries.computeIfAbsent(key, ignored -> new LoginEntry(userId, clock.instant()));
        if (!Objects.equals(entry.userId, userId) || !entry.lockSoon()) {
            throw busy();
        }
        if (closed.containsKey(key) || entry.ended) {
            entries.remove(key, entry);
            entry.ended = true;
            entry.lock.unlock();
            throw closed();
        }
        if (entry.pressedKind != null) {
            // 접힌 동안은 다른 누르기를 받지 않는다. 뒤 따라가기가 끝나면 카드가 펼쳐진다
            entry.lock.unlock();
            throw busy();
        }
        return entry;
    }


    /** 판정으로 단계를 바꾼다. 승인 화면을 본 뒤 로그인 칸으로 돌아왔으면 시간 지남이다(설계 「PR6 승인 화면 읽기」). 승인 화면은 판단이 정한다. */
    LoginApproval settle(LoginEntry entry, Judged judged) {
        if (judged.step() == LoginStep.DONE && (entry.progress.submitted().isPresent() || entry.provider != null)) {
            finishWithWork(entry, false);
            return null;
        }
        // 로그인 칸이 남아 있는 동안만 시간 지남이다. 화면이 다시 바뀌면 그 화면으로 판정한다
        entry.expiredBack = entry.timedOutBack(judged.step());
        if (!entry.expiredBack && (entry.step != LoginStep.SETTLED || judged.step() != LoginStep.UNKNOWN)) {
            entry.step = judged.step();
        }
        if (entry.step != LoginStep.SETTLED) {
            entry.forgetApproval();
            return null;
        }
        return entry.expiredBack ? LoginApproval.expiredOnly() : null;
    }


    private static ApiException closed() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this login card is closed");
    }


    public static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
    }
}
