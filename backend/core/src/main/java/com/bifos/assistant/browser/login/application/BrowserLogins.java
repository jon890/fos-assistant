package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
    private static final Set<String> ALL_FIELDS = Set.of("username", "password", "code");
    /** 제출에 한 번 쓰고 저장 후보에 넣지 않는 칸이다(설계 DECISION51). */
    private static final List<String> ONE_TIME = List.of("code", "answer", "captcha");

    private final BrowserLoginDriver driver;
    private final LoginJudging judging;
    private final LoginFill loginFill;
    private final LoginSubmitWatch watcher;
    private final SavedLogins savedLogins;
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
    /**
     * "판단 전" 인 넘기기와 그 사이트다(설계 「PR10 저장한 로그인 먼저」 의 기본 칸 카드). 받은 값의 10분과 따로 첫 제출, 원격 화면 열기, 카드 닫힘에서 빠지고,
     * 재시작에서만 없어진다. 재시작 뒤의 줄은 지금처럼 판단한다.
     */
    private final Map<UUID, Unjudged> unjudged = new ConcurrentHashMap<>();


    private record Unjudged(Long userId, String site) {
    }


    /**
     * 비서가 로그인 주소로 알렸고 저장한 로그인이 없어 판단 없이 적은 넘기기다. 첫 제출 전까지 카드는 화면을 판단하지 않고 아이디와 비밀번호 칸을
     * 보인다(설계 「PR10 저장한 로그인 먼저」, 스펙 DECISION101).
     *
     * @param site 비서가 준 주소의 등록 도메인. 카드의 사이트 이름이다
     */
    public void unjudged(UUID key, Long userId, String site) {
        unjudged.put(key, new Unjudged(userId, site));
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
        Optional<LoginCardState> basic = basic(userId, key, stuckTab);
        if (basic.isPresent()) {
            return basic.get();
        }
        LoginEntry entry = origin == null || closed.containsKey(key) ? entries.get(key)
            : entries.computeIfAbsent(key, ignored -> new LoginEntry(userId, clock.instant()));
        if (entry == null || !Objects.equals(entry.userId, userId)) {
            return cards.fresh(userId, stuckTab);
        }
        if (!entry.lock.tryLock()) {
            // 요청이 잠금을 쥔 동안의 읽기는 오류 대신 마지막으로 알던 단계를 돌려준다
            return Optional.ofNullable(closed.containsKey(key) ? null : LoginCards.lastKnown(entry)).orElseThrow(BrowserLogins::busy);
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
            if (entry.finished || entry.tab == null) {
                return entry.finished ? LoginCards.state(entry, null) : judging.card(entry, stuckTab, cards.fresh(userId, stuckTab), false);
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


    /**
     * "판단 전" 넘기기의 기본 칸 카드다. 로그인 탭을 열기 전(첫 제출 전)이면 판단을 부르지 않고 아이디와 비밀번호 칸, 작은 "화면에서 직접 할게요" 를
     * 돌려준다(설계 「PR10 저장한 로그인 먼저」). 그 밖에는 빈 값이고 지금처럼 판단한다.
     */
    private Optional<LoginCardState> basic(Long userId, UUID key, String stuckTab) {
        Unjudged waiting = unjudged.get(key);
        if (waiting == null || !Objects.equals(waiting.userId(), userId) || closed.containsKey(key)) {
            return Optional.empty();
        }
        LoginEntry entry = entries.get(key);
        if (entry != null && (entry.tab != null || entry.finished)) {
            return Optional.empty();
        }
        return Optional.of(new LoginCardState(waiting.site(), LoginSites.name(waiting.site()), LoginStep.CREDENTIALS, List.of("username", "password"),
            null, stuckTab).withScreen(LoginCardState.SECONDARY));
    }


    /** 로그인 탭을 판정하고 판단으로 카드를 채운다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    private LoginCardState viewTab(LoginEntry entry, Long userId) {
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
        if (state.step() == LoginStep.DONE) {
            // 같은 호스트에 머무는 로그인이 끝 확인을 지났다(설계 「PR8 로그인 끝」). 작업 탭에 로그인 화면이 남으면 승인 기다림으로 둔다
            return finishWithWork(entry) ? LoginCards.state(entry, null) : LoginCards.state(entry, judged.form());
        }
        return state;
    }


    /** 받은 값을 칸에 넣고 제출한 뒤 다음 단계를 돌려주고 값을 지운다. 처음이면 새 로그인 탭을 연다. 겹치거나 사람이 쥐고 있으면 {@link ApiException} 이다. */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values) {
        return submit(userId, key, stuckTab, values, null);
    }


    /**
     * {@link #submit(Long, UUID, String, LoginValues)} 와 같고, 판단을 그 넘기기를 낸 실행({@code origin})으로 돌린다. "판단 전" 넘기기의 첫 제출은 카드가
     * 판단한 적 없이 오므로 이 실행으로 로그인 탭을 판단한다(설계 「PR10 저장한 로그인 먼저」).
     */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values, Long origin) {
        try {
            // 카드가 닫힌 뒤 늦게 온 요청이면 다시 만든 기록을 빼고 새 로그인 탭을 열지 않는다
            LoginEntry entry = lockedLoginEntry(userId, key);
            try {
                entry.touchedAt = clock.instant();
                // 한 번 쓰는 값은 이 요청 안에서 시작한 판단의 요약에서만 가리고, 요청이 끝나면 놓는다(설계 DECISION51)
                entry.oneTime = ONE_TIME.stream().map(values::get).flatMap(Optional::stream).toList();
                if (entry.tab == null && !entry.finished && !entry.reenter && takeUnjudged(key, userId)) {
                    entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
                    return firstSubmit(entry, userId, stuckTab, values);
                }
                return submitLocked(entry, userId, stuckTab, values);
            } finally {
                entry.oneTime = List.of();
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
            values.get("password").ifPresent(value -> entry.password = LoginEntry.replace(entry.password, value));
            finish(entry);
            return LoginCards.state(entry, null);
        }
        if (entry.tab == null && !openTab(entry, userId, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        return fillAndApply(entry, userId, values);
    }


    /** 받은 값을 넣고 제출한 뒤의 판정으로 단계를 정한다. 실제로 넣고 제출한 아이디와 비밀번호만 저장 후보로 둔다. */
    private LoginCardState fillAndApply(LoginEntry entry, Long userId, LoginValues values) {
        Judged judged = steps.afterFill(entry, loginFill.fill(entry, values).orElseGet(() -> driver.fill(userId, entry.working(), entry.progress, values)));
        if (judged.submitted()) {
            // 실제로 칸에 넣고 제출한 값만 저장 후보로 삼는다. 새로 제출했으니 앞선 승인 화면은 잊는다
            values.get("username").ifPresent(value -> entry.username = LoginEntry.replace(entry.username, value));
            values.get("password").ifPresent(value -> entry.password = LoginEntry.replace(entry.password, value));
            entry.valuesAt = entry.valuesAt == null ? clock.instant() : entry.valuesAt;
            // 인증번호나 답만 넣은 제출은 세지 않는다. 세면 틀린 인증번호 뒤에 서버가 요청 단추를 다시 눌러 앞 번호가 무효가 된다
            if (values.get("username").isPresent() || values.get("password").isPresent()) {
                entry.submits++;
            }
            entry.forgetApproval();
        }
        return applied(entry, judged);
    }


    /** "판단 전" 이면 그 표시를 빼고 참이다. 다른 사용자의 표시는 건드리지 않는다. */
    private boolean takeUnjudged(UUID key, Long userId) {
        Unjudged waiting = unjudged.get(key);
        return waiting != null && Objects.equals(waiting.userId(), userId) && unjudged.remove(key, waiting);
    }


    /**
     * "판단 전" 기본 칸 카드의 첫 제출이다(설계 「PR10 저장한 로그인 먼저」 의 첫 제출 뒤 판단 표). 멈춘 탭 주소를 새 로그인 탭으로 다시 열고 한 번 판단한 뒤
     * 그 판단으로 나눈다. 받은 값은 진행 기록이 쥐고(설계 DECISION7) 끝, 카드 닫힘, 받은 지 10분 가운데 먼저 오는 때 지운다.
     *
     * <ul>
     * <li>로그인 화면이 아님(쿠키로 이미 로그인됨): 카드를 끝으로 접고 받은 값을 저장한다(스펙 DECISION103)</li>
     * <li>사람이 풀어야 하는 화면(접근 제한, 봇 확인)이나 판단 실패: 큰 "화면에서 직접 할게요" 의 {@code UNKNOWN}</li>
     * <li>아이디와 비밀번호 칸: 받은 값을 넣고 제출한다</li>
     * <li>아이디만 먼저 받는 화면: 아이디를 넣고, 다음 화면에 비밀번호 칸이 보이면 비밀번호를 넣는다</li>
     * <li>그 밖(간편 로그인 단추만 있거나 칸이 맞지 않는 화면, 인증 단계): 값을 넣지 않고 그 화면의 카드다</li>
     * </ul>
     */
    private LoginCardState firstSubmit(LoginEntry entry, Long userId, String stuckTab, LoginValues values) {
        values.get("username").ifPresent(value -> entry.heldUsername = LoginEntry.replace(entry.heldUsername, value));
        values.get("password").ifPresent(value -> entry.heldPassword = LoginEntry.replace(entry.heldPassword, value));
        entry.valuesAt = entry.valuesAt == null ? clock.instant() : entry.valuesAt;
        if (!openTab(entry, userId, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        String tab = entry.working().tab();
        Optional<JudgeSlot.Result> judged = judging.nowOn(entry, tab);
        LoginJudgment judgment = judged.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment == null || judgment.login() && judgment.stage() == JudgeStage.HUMAN) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, tab);
        }
        entry.shown = judged.get();
        entry.shownTab = tab;
        if (!judgment.login()) {
            // 제출 뒤 연 화면이 쿠키로 이미 로그인된 화면이다. 로그인을 끝까지 하지 않았어도 받은 값을 저장한다(스펙 DECISION103)
            useHeld(entry);
            entry.step = LoginStep.DONE;
            finish(entry);
            return LoginCards.state(entry, null);
        }
        boolean credentials = judgment.stage() == JudgeStage.CREDENTIALS && judgment.captcha() == null;
        if (credentials && judgment.username() != null && judgment.password() != null && entry.heldUsername != null && entry.heldPassword != null) {
            return fillHeld(entry, userId, true, true);
        }
        if (credentials && judgment.username() != null && judgment.password() == null && entry.heldUsername != null) {
            LoginCardState state = fillHeld(entry, userId, true, false);
            if (!entry.finished && entry.heldPassword != null && entry.progress.submitted().isPresent() && state.fields().equals(List.of("password"))) {
                // 아이디를 먼저 받는 사이트다. 다음 화면의 비밀번호 칸에 받은 비밀번호를 넣는다
                state = fillHeld(entry, userId, false, true);
            }
            return state;
        }
        return viewTab(entry, userId);
    }


    /** 쥔 값 가운데 고른 칸을 넣고 제출한다. 넣은 값은 {@link #fillAndApply} 가 저장 후보로 옮기고, 넘긴 복사본은 넣은 뒤 지운다. */
    private LoginCardState fillHeld(LoginEntry entry, Long userId, boolean username, boolean password) {
        Map<String, byte[]> picked = new HashMap<>();
        if (username) {
            picked.put("username", entry.heldUsername.clone());
        }
        if (password) {
            picked.put("password", entry.heldPassword.clone());
        }
        LoginValues values = new LoginValues(picked);
        try {
            return fillAndApply(entry, userId, values);
        } finally {
            values.wipe();
        }
    }


    /** 쥔 아이디와 비밀번호를 저장 후보로 옮긴다. 사이트에 넣지 않고 마친 로그인을 저장할 때 쓴다. */
    static void useHeld(LoginEntry entry) {
        if (entry.heldUsername != null) {
            entry.username = LoginEntry.replace(entry.username, entry.heldUsername);
        }
        if (entry.heldPassword != null) {
            entry.password = LoginEntry.replace(entry.password, entry.heldPassword);
        }
    }


    /** 넣거나 누른 뒤의 판정으로 단계를 정하고, 끝났으면 저장한다. 끝나지 않았으면 바뀐 화면을 바로 판단한다. */
    LoginCardState applied(LoginEntry entry, Judged judged) {
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        entry.notice = judged.step() == LoginStep.WRONG ? "wrong" : null;
        if (judged.step() == LoginStep.DONE) {
            finishWithWork(entry);
            return LoginCards.state(entry, judged.form());
        }
        entry.step = judged.step();
        LoginCardState state = LoginCards.state(entry, judged.form());
        return entry.finished ? state : judging.card(entry, entry.working().tab(), state, true);
    }


    /**
     * 카드가 원격 화면을 연다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 열고, 그 탭에 제출 감지를 건다(설계 「PR2 저장」 의 원격 화면 예외). 돌려준
     * {@code tab} 이 화면으로 열 탭이다. 로그인 탭을 열지 못하면(막는 사이트, {@code https} 아님) 멈춘 탭을 감지 없이 연다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState screen(Long userId, UUID key, String stuckTab) {
        LoginEntry entry = lockedLoginEntry(userId, key);
        try {
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            // 원격 화면으로 직접 로그인하는 동안도 카드가 사람 차지로 남게 마지막 요청 시각을 갱신한다(browser-lock 설계 「주인 판정」)
            entry.touchedAt = clock.instant();
            // 기본 칸 카드에서 화면을 열었으면 그 뒤로는 지금처럼 판단한다
            takeUnjudged(key, userId);
            if (entry.tab == null && !openTab(entry, userId, stuckTab)) {
                return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
            }
            if (entry.watch == null) {
                entry.watch = watcher.watch(userId, entry.working(), values -> entry.capture(values, clock.instant()));
            }
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, entry.working().tab());
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 사람이 원격 화면에서 「다 했어요」 를 눌렀다. 제출 감지가 받은 값이 있고 로그인 탭에 로그인 칸이 남지 않았으면 끝난 것으로 보고 저장한다. 값을 받지
     * 못했고 저장할 수 있으면 {@code reenter} 로 아이디와 비밀번호 칸을 다시 보이게 한다. 그 밖에는 저장 없이 끝을 돌려주고, 카드 닫기가 로그인 탭을 닫는다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState done(Long userId, UUID key) {
        LoginEntry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, userId) || entry.watch == null) {
            return new LoginCardState("", "", LoginStep.DONE, List.of(), null, null);
        }
        if (!entry.lock.tryLock()) {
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
            Judged judged = steps.settle(entry, driver.judge(userId, entry.working(), LoginForm.Progress.FRESH));
            boolean ended = judged.step() == LoginStep.DONE && entry.provider != null;
            if (judged.form() == null && !ended) {
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "login tab could not be judged");
            }
            if (entry.provider != null && entry.provider.account != null && !entry.provider.sameSite && !ended) {
                // 간편 로그인은 계정 단계가 끝나고 사이트로 돌아와야 끝이다. 받은 값과 팝업을 그대로 두고 다시 누르게 한다
                throw busy();
            }
            return LoginCards.screenDone(entry, judged, ended, savedLogins.available(), this::finish);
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
        unjudged.remove(key);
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
        return !entry.expiredBack
            && (entry.provider == null || steps.settle(entry, driver.judge(entry.userId, entry.working(), entry.progress)).step() == LoginStep.DONE)
            && finishWithWork(entry);
    }


    private boolean finishWithWork(LoginEntry entry) {
        if (entry.provider != null) {
            // 간편 로그인은 팝업이 돌아온 사이트 화면을 ProviderSteps 에서 확인한다.
            entry.step = LoginStep.DONE;
            finish(entry);
            return true;
        }
        if (!driver.resumeWork(entry.userId, entry.tab)) {
            entry.step = LoginStep.SETTLED;
            return false;
        }
        entry.step = LoginStep.DONE;
        finish(entry, false);
        return true;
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
        SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
        try {
            if (entry.provider != null && entry.provider.viaAccount()) {
                // 간편 로그인으로 끝났다. 사이트 줄에 방식을 기록한다(설계 「PR7 로그인 방식 저장」)
                boolean typed = entry.submits > 0 || entry.username != null;
                savedLogins.rememberProvider(entry.userId, entry.site, entry.tab.loginHost(), entry.provider.method(typed));
            }
            if (entry.newPassword || entry.username == null || entry.username.length == 0 || entry.password == null) {
                outcome = SaveOutcome.SKIPPED;
            } else {
                outcome = savedLogins.save(entry.userId, entry.workingSite(), entry.working().loginHost(),
                    new LoginCredentials(entry.username, entry.password));
            }
        } catch (RuntimeException ex) {
            // 저장이 실패해도 로그인 탭과 잠금은 놓는다. 메시지에 값은 없다
            log.warn("card login save failed site={} kind={}", entry.site, ex.getClass().getSimpleName());
        } finally {
            entry.notice = outcome.notice().orElse(null);
            entry.wipe();
            cleanup.close(entry, Set.of(), driver, steps);
            cards.reloadStuck(entry.userId, entry.site, entry.tab, reloadStuck);
        }
        log.info("card login finished site={} outcome={}", entry.site, outcome);
    }


    /** 로그인 잠금을 잡고 새 로그인 탭을 열어 기록에 둔다. 열지 못하면 거짓이다. */
    boolean openTab(LoginEntry entry, Long userId, String stuckTab) {
        Optional<LoginTab> opened = driver.open(userId, stuckTab);
        if (opened.isEmpty()) {
            return false;
        }
        entry.tab = opened.get();
        entry.site = LoginSites.site(entry.tab.loginHost()).orElse(entry.tab.loginHost());
        entry.progress = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        return true;
    }


    /** 그 넘기기의 기록을 만들거나 찾아 잠근다. 닫힌 넘기기면 기록을 빼고 {@code CONVERSATION_NOT_FOUND} 다. 부르는 쪽이 잠금을 푼다. */
    LoginEntry lockedLoginEntry(Long userId, UUID key) {
        LoginEntry entry = entries.computeIfAbsent(key, ignored -> new LoginEntry(userId, clock.instant()));
        if (!Objects.equals(entry.userId, userId) || !entry.lock.tryLock()) {
            throw busy();
        }
        if (closed.containsKey(key) || entry.ended) {
            entries.remove(key, entry);
            entry.ended = true;
            entry.lock.unlock();
            throw closed();
        }
        return entry;
    }


    /** 판정으로 단계를 바꾼다. 승인 화면을 본 뒤 로그인 칸으로 돌아왔으면 시간 지남이다(설계 「PR6 승인 화면 읽기」). 승인 화면은 판단이 정한다. */
    LoginApproval settle(LoginEntry entry, Judged judged) {
        if (judged.step() == LoginStep.DONE && (entry.progress.submitted().isPresent() || entry.provider != null)) {
            finishWithWork(entry);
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


    static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
    }
}
