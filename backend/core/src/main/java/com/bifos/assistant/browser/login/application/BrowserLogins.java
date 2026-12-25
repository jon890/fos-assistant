package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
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
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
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
    /** 비서가 로그인을 요청해 적은 넘기기와 그 주인이다. 카드를 닫을 때 뺀다. */
    private final Map<UUID, Long> requestedKeys = new ConcurrentHashMap<>();
    /** 다시 로그인이 카드에 넘기려고 맡긴 진행 기록이다. 로그인 탭 번호가 열쇠이고 {@link #adopt} 나 {@link #dispose} 가 꺼낸다. */
    private final Map<String, LoginEntry> parked = new ConcurrentHashMap<>();
    /** 닫기를 확인하지 못한 로그인 탭이다. 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    private final TabCleanup cleanup = new TabCleanup();


    /** 비서가 로그인 주소로 알렸고 저장한 로그인이 없어 판단 없이 적은 넘기기다. {@link LoginCards#markUnjudged} 를 본다. {@code before} 는 카드를 띄우기 전의 다시 로그인이다. */
    public void unjudged(UUID key, BrowserKey browserKey, String site, Relogin before) {
        cards.markUnjudged(key, browserKey, site);
        inherit(key, browserKey, before);
    }


    /** 카드를 띄우기 전의 다시 로그인이 받은 저장 답을 그 카드가 이어받는다. 그 카드의 진행 기록은 같은 답을 쓴다. */
    private LoginValueAnswers inherit(UUID key, BrowserKey browserKey, Relogin before) {
        LoginValueAnswers answers = cards.answers(key);
        answers.inherit(before.saving());
        entry(browserKey, key).ifPresent(entry -> entry.saving.inherit(before.saving()));
        if (closed.containsKey(key)) {
            // 적는 사이 카드가 닫혔으면 닫기가 보지 못한 답을 여기서 뺀다
            cards.forget(key);
        }
        return answers;
    }


    /** 카드를 내기 전에 그 화면을 판단한 모델이 사이트가 로그인을 막았다고 보았다. 카드에 남긴다. */
    public void siteBlocked(UUID key, Long userId) {
        cards.siteBlocked(key, userId, null);
    }


    /** 비서가 로그인을 요청해 적은 넘기기다. 그 카드의 진행 기록도 같은 맥락으로 판단한다. */
    public void loginRequested(UUID key, BrowserKey browserKey) {
        requestedKeys.put(key, browserKey.userId());
        // 이미 열린 카드를 다시 쓰면 진행 기록이 있을 수 있다
        Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, browserKey.userId())).ifPresent(entry -> entry.loginRequested = true);
    }


    private LoginEntry newEntry(UUID key, BrowserKey browserKey) {
        LoginEntry entry = new LoginEntry(browserKey, clock.instant());
        entry.screenInput = () -> steps.screenInput(entry.userId);
        entry.card = key;
        entry.loginRequested = Objects.equals(requestedKeys.get(key), browserKey.userId());
        if (!closed.containsKey(key)) {
            entry.saving = cards.answers(key);
        }
        return entry;
    }


    /** 판단을 부를 실행 없이 카드를 읽는다. 판정 식 카드다. */
    public LoginCardState view(BrowserKey browserKey, UUID key, String stuckTab) {
        return view(browserKey, key, stuckTab, null);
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
    public LoginCardState view(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        Optional<LoginCardState> basic = cards.unjudgedCard(browserKey, key, stuckTab, closed.containsKey(key), entries.get(key));
        if (basic.isPresent() && (origin == null || !cards.peeks(key, basic.get(), stuckTab))) {
            return basic.get();
        }
        LoginEntry entry = origin == null || closed.containsKey(key) ? entries.get(key)
            : entries.computeIfAbsent(key, ignored -> newEntry(key, browserKey));
        if (entry == null || !Objects.equals(entry.userId, browserKey.userId())) {
            return cards.fresh(browserKey, stuckTab);
        }
        String pressed = entry.pressedKind;
        if (pressed != null && !entry.ended && !closed.containsKey(key)) {
            // 접힌 동안은 뒤 따라가기만 잠금을 잡는다. 웹의 읽기는 잠금 없이 접힌 상태를 받아 같은 기록을 두고 겨루지 않는다
            return LoginCards.state(entry, null).asWorking(pressed);
        }
        if (!entry.lock.tryLock()) {
            // 요청이 잠금을 쥔 동안의 읽기는 오류 대신 마지막으로 알던 단계를 돌려준다. 사람이 보낸 값을 판단하고 넣는 중이면 판단 중이다
            if (closed.containsKey(key)) {
                throw busy(entry, "view_closed");
            }
            return Optional.ofNullable(LoginCards.lastKnown(entry)).or(() -> LoginCards.submitting(entry)).or(() -> LoginCards.preparing(entry))
                .map(card -> refusal(entry, notDone(entry, card))).orElseThrow(() -> busy(entry, "view_locked"));
        }
        if (replaced(key, entry)) {
            entry.lock.unlock();
            return view(browserKey, key, stuckTab, origin);
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            if (entry.tab == null) {
                LoginCardState card = current(entry, stuckTab);
                LoginCardState shown = basic.isPresent() ? cards.peeked(key, browserKey, basic.get(), card, stuckTab) : card;
                if (basic.isPresent() && shown == basic.get()) {
                    // 방법을 읽느라 만든 기록이다. 남기면 사람이 마쳤다고 할 때 기본 칸 카드가 아니라 이 판단으로 거절한다
                    entries.remove(key, entry);
                }
                return shown;
            }
            if (entry.reenter) {
                // 다시 넣어 달라는 동안은 화면을 다시 판정하지 않고 같은 칸을 돌려준다. 카드를 새로 그려도 칸이 남는다
                return refusal(entry, LoginCards.reenter(entry));
            }
            return current(entry, stuckTab);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 지금 화면의 카드다. 로그인 탭이 없으면 비서가 보던 멈춘 탭을 본다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    LoginCardState current(LoginEntry entry, String stuckTab) {
        if (entry.finished) {
            return LoginCards.state(entry, null);
        }
        if (entry.tab == null) {
            LoginCardState card = cards.watched(entry, judging.card(entry, stuckTab, cards.fresh(entry.browserKey, stuckTab), false));
            entry.stuckStep = card.step();
            return refusal(entry, unpressed(entry, card));
        }
        LoginCardState card = viewTab(entry, entry.browserKey);
        if (!entry.finished) {
            // 다른 요청이 잠금을 쥔 동안의 읽기가 돌려줄 마지막 카드다
            entry.viewed = card;
        }
        return refusal(entry, card);
    }


    /** 그 주인의 "판단 전" 표시를 뺀다. 그 뒤로는 카드 읽기가 진행 기록을 만들고 판단한다. 표시가 있었으면 참이다. */
    boolean takeUnjudged(BrowserKey browserKey, UUID key) {
        return cards.takeUnjudged(key, browserKey).isPresent();
    }


    /** 로그인 탭을 판정하고 판단으로 카드를 채운다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    LoginCardState viewTab(LoginEntry entry, BrowserKey browserKey) {
        return viewTab(entry, browserKey, false);
    }


    /** 로그인을 낸 뒤의 뒤 따라가기가 보는 {@link #viewTab} 이다. 앞서 시작한 판단의 결과를 다음 읽기에서 적용한다. */
    LoginCardState followTab(LoginEntry entry, BrowserKey browserKey) {
        return viewTab(entry, browserKey, true);
    }


    private LoginCardState viewTab(LoginEntry entry, BrowserKey browserKey, boolean judgeNow) {
        if (entry.dialogOpen) {
            // 닫지 않은 확인 창이 떠 있으면 탭의 스크립트가 멈춰 화면을 읽지 못한다. 사람이 원격 화면에서 답을 고른다
            entry.step = LoginStep.UNKNOWN;
            return LoginCards.state(entry, null).withScreen(LoginCardState.PRIMARY);
        }
        if (entry.unanswered) {
            return LoginCards.unanswered(entry);
        }
        Judged judged = steps.settle(entry, driver.judge(browserKey, entry.judgedTab(), entry.progress));
        // 승인을 기다리는 사이 새 비밀번호 화면을 거쳤으면 끝나도 저장하지 않는다
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        LoginCardState state = LoginCards.state(entry, judged.form(), settle(entry, judged));
        if (entry.finished) {
            return state;
        }
        boolean offer = entry.provider == null && entry.progress.submitted().isEmpty() && judged.form() != null;
        LoginCardState formState = offer ? cards.offer(browserKey, entry.site, state, judged.form(), false, List.of(), entry.methodMissing) : state;
        String judgedTab = entry.judgedTab().tab();
        state = judgeNow ? judging.cardNow(entry, judgedTab, judged.form(), formState)
            : judging.card(entry, judgedTab, judged.form(), formState, false);
        observeSiteDisplay(entry, state);
        // 판단이 간편 로그인을 원래 사이트로 돌려놓았으면 원격 화면의 제출 감지도 그 탭으로 옮긴다
        watchWorking(entry, false);
        LoginCardState card = judgeNow ? judgedEnd(entry, state) : readEnd(entry, state);
        if (entry.firstWaiting && !entry.finished) {
            card = resumeFirst(entry, browserKey, card);
        }
        // 접힌 카드를 뒤 따라가기가 정할 때도 이 길이다. 제출 요청 안의 판단과 같이 한 번만 다시 넣는다
        return notDone(entry, unpressed(entry, unfilled(entry, card)));
    }


    /** 첫 제출 뒤 넘어가는 중이던 화면을 이어서 본다. 접힌 카드가 아니면 뒤 따라가기가 없어, 값을 넣으며 건 확인 창 받기를 여기서 멈춘다. */
    private LoginCardState resumeFirst(LoginEntry entry, BrowserKey browserKey, LoginCardState card) {
        boolean submitting = entry.submitting;
        entry.submitting = true;
        try {
            return cards.resumeFirst(this, judging, entry, browserKey, card);
        } finally {
            entry.submitting = submitting;
            if (entry.pressedKind == null && !submitting) {
                entry.stopDialogs();
            }
        }
    }


    /**
     * 기다리다 돌아간 「다 했어요」 의 확인이 늦게 끝났는데 로그인이 끝나지 않은 뒤의 카드면 {@code not_done} 안내를 단다. 끝난 카드와 화면을 아직 읽는 카드에는
     * 달지 않는다. 확인이 실패했을 뿐 로그인은 됐을 수 있어, 다시 읽은 결과가 끝이 아닐 때 단다.
     */
    private static LoginCardState notDone(LoginEntry entry, LoginCardState state) {
        return entry.notDone && !entry.finished && state.step() != LoginStep.DONE && state.step() != LoginStep.JUDGING ? state.withHint(LoginCardMarks.NOT_DONE) : state;
    }


    /** 기다리다 돌아간 「다 했어요」 의 확인이 로그인의 끝이 아니었거나 실패했다. 다음 카드 읽기부터 안내를 단다. */
    public void markNotDone(BrowserKey browserKey, UUID key) {
        entry(browserKey, key).filter(entry -> !entry.finished).ifPresent(entry -> entry.notDone = true);
    }


    private void observeSiteDisplay(LoginEntry entry, LoginCardState card) {
        LoginTab tab = entry.judgedTab();
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        if (tab == null || entry.progress.submitted().isPresent() || entry.screenHeld || !LoginPages.readable(judgment)) {
            return;
        }
        String site = card.provider() == null ? card.site() : card.provider().site();
        if (site == null || !LoginSites.belongs(tab.loginHost(), site)) {
            return;
        }
        CompletableFuture<?> read = driver.noteJudgedScreen(entry.browserKey, tab.tab(), site, tab.loginHost(), judgment);
        if (read != null) {
            entry.siteDisplayReads.putIfAbsent(tab.loginHost(), read);
        }
    }


    /** 첫 카드가 이미 예약한 공개 확인만 로그인 잠금 밖에서 잠깐 기다린다. */
    public void awaitSiteDisplay(Long userId, UUID key, String host) {
        if (host == null) {
            return;
        }
        LoginEntry entry = entries.get(key);
        CompletableFuture<?> read = entry != null && Objects.equals(entry.userId, userId) ? entry.siteDisplayReads.get(host) : null;
        if (read == null) {
            read = driver.judgedDisplay(host);
        }
        if (read == null) {
            return;
        }
        try {
            read.get(SiteDisplayRefresh.CARD_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException unavailable) {
            // 지금 보관한 표시로 카드를 연다.
        }
    }


    /** 그 호스트의 공개 확인이 아직 끝나지 않았는가. */
    public boolean displayPending(String host) {
        CompletableFuture<?> read = driver.judgedDisplay(host);
        return read != null && !read.isDone();
    }


    /** 응답으로 나가는 카드에 이 로그인의 값을 저장하는지를 붙인다. */
    public LoginCardState withSaving(Long userId, UUID key, LoginCardState card) {
        LoginEntry entry = entries.get(key);
        return cards.withSaving(userId, key, entry != null && Objects.equals(entry.userId, userId) ? entry : null, card);
    }


    /** 그 카드에 연결한 전용 탭의 확인된 호스트다. 연결을 확인할 수 없으면 빈 값이다. */
    public String displayHost(Long userId, UUID key, String site, boolean provider) {
        LoginEntry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, userId)) {
            return null;
        }
        ProviderStage stage = entry.provider;
        LoginTab tab = provider ? stage == null ? null : stage.account : entry.tab;
        return tab == null ? null : LoginSites.site(tab.loginHost()).filter(site::equals).map(ignored -> tab.loginHost()).orElse(null);
    }


    /**
     * 사람이 보낸 값을 넣지 못한 뒤의 카드면 {@code unfilled} 안내를 달고 "화면 열기" 를 큰 단추로 둔다. 다음 넣기까지 칸을 보이는 카드 읽기마다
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
     * 사람이 고른 간편 로그인 단추를 누르지 못한 뒤의 카드면 그 방식의 이름을 달고 "화면 열기" 를 큰 단추로 둔다. 다음 누르기나 넣기, 원격 화면 열기까지 카드
     * 읽기마다 단다. 끝났거나 선택지와 칸이 없는 다른 단계(승인 기다림, 동의)로 바뀌면 안내를 지운다. 판단 중이거나 화면을 알아보지 못했으면 둔다.
     */
    static LoginCardState unpressed(LoginEntry entry, LoginCardState state) {
        if (entry.unpressed == null) {
            return state;
        }
        boolean reading = state.step() == LoginStep.JUDGING || state.step() == LoginStep.UNKNOWN || state.step() == LoginStep.NOT_LOGIN;
        if (entry.finished || state.step() == LoginStep.DONE || (!reading && state.step() != LoginStep.METHOD && state.fields().isEmpty() && state.providers().isEmpty())) {
            entry.unpressed = null;
            return state;
        }
        if (entry.shown == null && !reading) {
            // 지금 로그인 탭의 판단이 아직 없다. 화면 요약을 읽지 못해 판정 식이 찾은 칸을 보이지 않고 읽는 중으로 둔다
            return new LoginCardState(state.site(), state.siteName(), LoginStep.JUDGING, List.of(), null, state.tab()).withUnpressed(entry.unpressed);
        }
        return state.withUnpressed(entry.unpressed);
    }


    /**
     * 사람이 낸 값을 다른 사이트라 넣지 않은 뒤의 카드면 그 까닭을 단다. 새 사이트의 화면이 어느 단계든 다음 제출이나 누르기, 원격 화면 열기까지 카드 읽기마다
     * 단다. 로그인이 끝난 카드에는 달지 않는다. 다시 넣어 달라는 카드({@code reenter})는 끝난 단계여도 값을 다시 받으므로 단다.
     *
     * <p>까닭은 진행 기록에만 두고 카드가 나가는 {@link #view} 와 {@link #submit}, 이미 간편 로그인을 따라가는 중에 다른 방법을 누른
     * {@link ProviderLogins#method} 의 응답에서만 붙인다. 그 누르기는 새로 누르는 단추가 없어 까닭을 지우지 않는다. 기록에 둔 마지막 카드({@code viewed})에는 붙이지 않아,
     * 잠금 없이 읽은 카드도 기록의 지금 까닭을 받는다.
     */
    static LoginCardState refusal(LoginEntry entry, LoginCardState state) {
        boolean ended = entry.finished || state.step() == LoginStep.DONE && !state.asksAgain();
        // 잠금 없이도 읽으므로 한 번만 읽는다
        String reason = entry.refusedReason;
        return ended || reason == null ? state : state.withRefusedReason(reason, entry.refusedSite);
    }


    /**
     * 카드 읽기가 본 끝이다. 원격 화면을 열었고 저장할 값이 남지 않았으면 「다 했어요」 와 같은 규칙({@link LoginCards#screenDone})으로 값을 다시 묻거나 저장 없이
     * 끝낸다. 저장한 값으로 이어 온 로그인은 이미 값이 있어 묻지 않는다.
     */
    private LoginCardState readEnd(LoginEntry entry, LoginCardState state) {
        if (state.step() == LoginStep.DONE && !entry.finished && entry.watch != null && entry.savedValuesSite == null && entry.captured.get() == null) {
            entry.dropDoubted();
            if (!entry.hasPassword()) {
                return cards.screenDone(entry, new Judged(LoginStep.DONE, null, entry.progress, false), this::finish);
            }
        }
        return judgedEnd(entry, state);
    }


    /**
     * 판단이 끝이라고 본 카드면 받은 값의 저장을 확정하고 기억한 작업 주소로 돌아간다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 작업
     * 탭을 다시 열어 판단을 뒤집지 않는다. 돌아간 뒤 비서의 다음 화면에 로그인이 다시 보이면 비서가 고리를 처음부터 다시 연다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    LoginCardState judgedEnd(LoginEntry entry, LoginCardState state) {
        if (state.step() != LoginStep.DONE || entry.finished || state.asksAgain()) {
            return state;
        }
        finishWithWork(entry);
        return LoginCards.state(entry, null);
    }


    /**
     * 받은 값을 칸에 넣고 제출한 뒤 다음 단계를 돌려주고 값을 지운다. 처음이면 새 로그인 탭을 연다. 값을 받은 카드의 사이트({@link LoginValues#shownSite()})가
     * 지금 로그인 탭의 사이트와 다르면 넣지 않고 지금 사이트의 카드를 돌려준다. 겹치거나 사람이 쥐고 있으면 {@link ApiException} 이다.
     */
    public LoginCardState submit(BrowserKey browserKey, UUID key, String stuckTab, LoginValues values) {
        return submit(browserKey, key, stuckTab, values, null);
    }


    /** 판단을 그 넘기기를 낸 실행({@code origin})으로 돌리는 제출이다. "판단 전" 넘기기의 첫 제출은 이 실행으로 로그인 탭을 판단한다. */
    public LoginCardState submit(BrowserKey browserKey, UUID key, String stuckTab, LoginValues values, Long origin) {
        try {
            // 카드가 닫힌 뒤 늦게 온 요청이면 다시 만든 기록을 빼고 새 로그인 탭을 열지 않는다
            LoginEntry entry = lockedLoginEntry(browserKey, key);
            try {
                // 카드 제출이 서버에 닿았는지 로그로 알 수 있게 칸 이름만 남긴다. 값은 남기지 않는다
                log.info("login card submit site={}, step={}, fields={}, shownSite={}", entry.site, entry.step, new TreeSet<>(values.fields()),
                    values.shownSite().isPresent());
                entry.submitting = true;
                entry.refusedReason = null;
                entry.recordHumanActivity(clock.instant());
                // 한 번 쓰는 값은 이 요청 안에서 시작한 판단의 요약에서만 가리고, 요청이 끝나면 놓는다(설계 DECISION51)
                entry.oneTime = ONE_TIME.stream().map(values::get).flatMap(Optional::stream).toList();
                Optional<String> shown = entry.tab == null && !entry.finished && !entry.reenter ? cards.takeUnjudged(key, browserKey) : Optional.empty();
                if (shown.isPresent()) {
                    entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
                    int before = entry.presses;
                    return refusal(entry, collapse(entry, before, pressedKind(values),
                        answered(entry, cards.firstSubmit(this, judging, entry, browserKey, stuckTab, values, shown.get()))));
                }
                int before = entry.presses;
                return refusal(entry, collapse(entry, before, pressedKind(values), answered(entry, submitLocked(entry, browserKey, stuckTab, values))));
            } finally {
                entry.oneTime = List.of();
                entry.submitting = false;
                entry.lock.unlock();
            }
        } finally {
            values.wipe();
        }
    }


    /** 제출이 돌려줄 카드다. 값을 넣지 않았으면 다른 요청이 잠금을 쥔 동안의 읽기도 낸 값의 앞 카드가 아니라 이 카드를 받게 둔다. */
    private static LoginCardState answered(LoginEntry entry, LoginCardState state) {
        if (entry.refusedReason != null) {
            entry.viewed = state;
        }
        return state;
    }


    private LoginCardState submitLocked(LoginEntry entry, BrowserKey browserKey, String stuckTab, LoginValues values) {
        if (entry.finished) {
            return LoginCards.state(entry, null);
        }
        if (entry.tab == null && !entry.reenter && !cards.openTab(entry, browserKey, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            // 사람이 값을 냈으므로 앞서 단추를 누르지 못한 안내는 탭을 열지 못해도 지운다
            entry.unpressed = null;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        if (values.shownSite().filter(shown -> LoginCards.elsewhere(entry, shown)).isPresent()) {
            return refuse(entry, browserKey);
        }
        if (entry.reenter) {
            if (values.get("username").isEmpty() || values.get("password").isEmpty()) {
                // 다른 창에 남은 앞 카드의 인증번호처럼 저장할 값이 다 들지 않은 제출이다. 로그인을 마치면 저장할 값을 더 받지 못한다
                return LoginCards.reenter(entry);
            }
            // 원격 화면으로 끝난 로그인의 값을 다시 받았다. 사이트에 넣지 않고, 앞서 다른 화면에 낸 값의 줄과 호스트가 아니라 마친 화면의 것으로 저장한다
            entry.submitted(received(entry.workingSite(), entry.working().loginHost(), values, clock.instant()));
            finish(entry);
            return LoginCards.state(entry, null);
        }
        return fillAndApply(entry, browserKey, values, clock.instant());
    }


    /** 카드로 받아 그 화면에 낸 값이다. */
    private static ReceivedLogin received(String site, String host, LoginValues values, Instant at) {
        return ReceivedLogin.of(site, host, values.get(ReceivedLogin.USERNAME).orElse(null), values.get(ReceivedLogin.PASSWORD).orElse(null), at,
            ReceivedLogin.State.SUBMITTED);
    }


    /**
     * 값을 받은 카드가 보이던 사이트가 지금 로그인 탭의 사이트가 아니다. 넣거나 저장하지 않고 지금 사이트의 카드를 보인다. 카드를 읽다 서버가 이어 가기 단추를 눌러도
     * 값을 확인했다고 접지 않는다. 요청의 값은 {@link #submit} 이 지운다.
     */
    LoginCardState refuse(LoginEntry entry, BrowserKey browserKey) {
        // 탭이 스스로 옮겨 가 있으면 기록의 사이트는 원래 사이트 그대로라, 옮겨 간 곳은 따로 기억한 값이다
        String movedTo = entry.reenter || entry.strayedSite == null ? LoginCards.shownSite(entry) : entry.strayedSite;
        log.info("login card submit refused reason={} site={}", LoginCardState.RefusedReason.SITE_CHANGED, movedTo);
        entry.refuse(movedTo);
        return entry.reenter ? LoginCards.reenter(entry) : viewTab(entry, browserKey);
    }


    /**
     * 사람이 낸 값을 넣고 제출한 뒤의 판정으로 단계를 정한다. 실제로 넣고 제출한 아이디와 비밀번호만 마지막에 낸 값으로 둔다.
     *
     * @param at 사람이 그 아이디나 비밀번호를 낸 때. 쥔 값을 다시 넣으면 처음 받은 때다
     */
    LoginCardState fillAndApply(LoginEntry entry, BrowserKey browserKey, LoginValues given, Instant at) {
        Optional<Joined> joined = joinCredentials(entry, given);
        LoginValues values = joined.map(found -> given.plus(found.values())).orElse(given);
        try {
            // 저장소에서 꺼내 넣은 값은 받은 때가 없고, 저장할 값으로 쥐지 않는다
            return fillAndApplyJoined(entry, browserKey, values, joined.isPresent() ? joined.get().at() : at);
        } finally {
            joined.ifPresent(found -> found.values().wipe());
        }
    }


    /** 그림 글자나 답과 함께 넣을 아이디, 비밀번호다. {@code at} 은 사람이 그 값을 낸 때이고, 저장소에서 꺼낸 값이면 null 이다. */
    private record Joined(LoginValues values, Instant at) {
    }


    /**
     * 그림 글자나 보안 질문의 답만 넣는 제출인데, 카드가 보인 판단이 같은 화면에서 앞서 넣은 아이디나 비밀번호 칸도 골랐으면 진행 기록이 쥔 그 값을 같은
     * 제출에 함께 넣는다(스펙 DECISION122 의 확장). 비밀번호를 비운 보안문자 화면에서 답만 제출하면 사이트가 비밀번호 없음으로 돌려보내고, 그 뒤 다시 넣기는
     * 답 없이 제출해 보안문자를 넘지 못한다. 판단이 고른 칸으로만 정하고 사이트 이름으로 나누지 않는다. 저장 값으로 넣은 진행은 저장소에서 꺼내 시도 상한에
     * 센다. 간편 로그인이거나, 판단이 없거나, 쥔 값이 없으면 빈 값이다.
     */
    private Optional<Joined> joinCredentials(LoginEntry entry, LoginValues values) {
        boolean answerOnly = (values.get("captcha").isPresent() || values.get("answer").isPresent()) && values.get("username").isEmpty()
            && values.get("password").isEmpty();
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        if (!answerOnly || judgment == null || !judgment.login() || entry.provider != null) {
            return Optional.empty();
        }
        List<String> fields = new ArrayList<>();
        if (judgment.username() != null && entry.lastFilled.contains("username")) {
            fields.add("username");
        }
        if (judgment.password() != null && entry.lastFilled.contains("password")) {
            fields.add("password");
        }
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        Optional<LoginValues> held = entry.currentValues(fields);
        if (held.isPresent()) {
            log.info("login joined held values with answer site={}", entry.site);
            return Optional.of(new Joined(held.get(), entry.current.at()));
        }
        if (!entry.savedFilled) {
            return Optional.empty();
        }
        Optional<LoginValues> saved = cards.savedRefill(entry, fields);
        saved.ifPresent(found -> log.info("login joined saved values with answer site={}", entry.site));
        return saved.map(found -> new Joined(found, null));
    }


    /** 판단 없이 판정 식으로 넣는다. 새로 열지 않은 계정 화면이면 지금 열린 주소가 어디든 넣지 않는다. */
    private Judged fillUnjudged(LoginEntry entry, LoginValues values) {
        if (entry.provider != null && entry.provider.notFresh()) {
            log.warn("login fill skipped reason=account_not_fresh site={}", entry.workingSite());
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        return driver.fill(entry.browserKey, entry.working(), entry.progress, values, entry.workingSite());
    }


    private LoginCardState fillAndApplyJoined(LoginEntry entry, BrowserKey browserKey, LoginValues values, Instant at) {
        boolean hold = at != null;
        boolean credentials = values.get("username").isPresent() || values.get("password").isPresent();
        String submittedSite = entry.workingSite();
        Set<String> filledBefore = entry.lastFilled;
        // 앞서 보인 판단은 넣을 칸을 찾는 데 쓰고 넣은 뒤에 잊는다
        pressing(entry, false);
        if (!credentials) {
            // 그림 답이나 인증번호만 넣는 제출이다. 앞서 넣은 아이디, 비밀번호 칸을 잊으면 제출 뒤 같은 칸이 다시 보여도 다시 넣기를 알아보지 못한다
            entry.lastFilled = filledBefore;
        }
        // 값을 넣는 화면의 줄은 넣기 전에 정한다. 넣은 뒤의 고리가 간편 로그인을 원래 사이트로 돌려놓으면 값을 넣는 탭이 바뀐다
        String filledSite = entry.workingSite();
        String filledHost = entry.working().loginHost();
        Judged filled = loginFill.fill(entry, values).orElseGet(() -> fillUnjudged(entry, values));
        entry.shown = null;
        if (credentials && filled.submitted()) {
            // 넣은 뒤의 고리가 화면을 다른 사이트로 옮길 수 있어 그 전에 적는다
            entry.credentialsSite = filledSite;
        }
        Optional<String> moved = filled.form() == null ? Optional.empty() : LoginCards.movedTo(filled.form().host(), filledSite);
        if (entry.submitting && !filled.submitted() && moved.isPresent()) {
            // 로그인 탭이 스스로 다른 등록 도메인으로 옮겨 가 넣기 경계가 거절했다. 첫 제출이 쥔 값도 새 사이트의 것이 아니다
            entry.refuse(moved.get());
            entry.dropHeld();
        }
        Judged judged = steps.afterFill(entry, filled);
        String answerKind = values.get("captcha").isPresent() ? "captcha" : values.get("answer").isPresent() ? "answer" : null;
        String submittedKind = answerKind != null ? answerKind : credentials ? "credentials" : values.get("code").isPresent() ? "code" : null;
        if (submittedKind != null) {
            // 사람이나 저장 값이 무엇을 냈는지 로그로 알 수 있게 남긴다. 값은 남기지 않는다. saved 는 저장 값을 꺼내 넣은 제출이다
            log.info("login answer submitted site={}, kind={}, joined={}, saved={}, submitted={}", entry.site, submittedKind, answerKind != null && credentials,
                !hold, judged.submitted());
        }
        // 값을 넣지 못했으면 카드를 접지 않고 칸과 안내를 그대로 보인다(collapse). 까닭은 LoginFill 이 로그에 남긴다
        entry.unfilled = !judged.submitted();
        if (judged.submitted()) {
            if (credentials) {
                // 앞서 원격 화면에서 받은 값은 이번에 넣은 값보다 오래됐다. 뒤에 끝을 볼 때 이번 값을 덮지 않게 먼저 거둔다
                Optional.ofNullable(entry.captured.getAndSet(null)).ifPresent(got -> {
                    if (hold) {
                        cards.holdCaptured(entry, got);
                    } else {
                        got.wipe();
                    }
                });
                entry.valuesRenewed();
            }
            // 실제로 칸에 넣고 제출한 값만 둔다. 앞서 낸 값이 다른 줄(간편 로그인의 계정 사이트)의 것이면 끝까지 따로 두고, 이번 값은 넣은 화면의 줄에 둔다
            if (hold && credentials) {
                entry.submitted(received(filledSite, filledHost, values, at));
            }
            // 인증번호나 답만 넣은 제출은 세지 않는다. 세면 틀린 인증번호 뒤에 서버가 요청 단추를 다시 눌러 앞 번호가 무효가 된다
            if (credentials) {
                entry.submits++;
                if (entry.provider != null && entry.provider.returned != null && entry.provider.isAccount(submittedSite)) {
                    // 넣은 뒤의 고리가 계정 사이트를 바꿨을 수 있다. 값을 넣은 사이트의 줄에만 둔다
                    ProviderStage.AccountRow row = entry.provider.row(submittedSite);
                    row.typed = true;
                    entry.provider.accountSubmits = entry.submits;
                    if (entry.provider.account != null) {
                        entry.moveToAccountRow();
                    }
                }
                // 글 없이 돌아옴을 알아보는 데 쓴다
                entry.lastFilled = Stream.of("username", "password").filter(kind -> values.get(kind).isPresent()).collect(Collectors.toUnmodifiableSet());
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
            entry.dialogWatch = watcher.dialogs(entry.browserKey, entry.working(), entry, open -> driver.dialog(tab, open));
        }
    }


    /**
     * 누르기 요청이 끝난 카드다. 이 요청에서 값을 넣거나 눌러 누르기 차례가 올랐고 로그인이 끝나지 않았으면 기록에 누른 종류를 적고 {@code WORKING} 으로
     * 접는다(설계 「PR11 접힌 줄과 서버 단계」). 부르는 쪽이 뒤 따라가기를 시작한다. 값을 넣지 못하고 끝났거나 접지 않는 누르기({@code kind} 가 null)면 받은
     * 상태 그대로이고 확인 창 받기를 멈춘다. 누르기 차례가 올랐어도 받은 값을 사이트에 넣지 못했거나({@link LoginEntry#unfilled}) 다른
     * 사이트라 넣지 않았거나({@link LoginEntry#refusedReason}) 사이트가 응답하지 않아 화면을 다시 열지 못했으면({@link LoginEntry#unanswered}) 접지 않는다. 누르는 요청은 모두 시작할 때 까닭을 비우므로, 남아 있으면 이 요청의 것이다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    LoginCardState collapse(LoginEntry entry, int before, String kind, LoginCardState state) {
        // 첫 제출의 화면이 아직 넘어가는 중이면 누르기 차례가 오르지 않았어도 접어, 사람이 대화를 떠나도 뒤 따라가기가 받은 값을 넣게 한다
        boolean pressed = entry.presses != before || entry.firstWaiting;
        if (kind == null || entry.finished || entry.ended || !pressed || entry.unfilled || entry.refusedReason != null
            || entry.unanswered || state.step() == LoginStep.DONE) {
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


    /** 접은 누르기가 상한 안에 정해지지 않았다. 끝인지 모르므로 원격 화면을 크게 권하는 {@code UNKNOWN} 으로 두고 다음 누르기까지 그 단계를 돌려준다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    LoginCardState stall(LoginEntry entry) {
        entry.step = LoginStep.UNKNOWN;
        entry.notice = null;
        entry.forgetApproval();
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
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        entry.notice = judged.step() == LoginStep.WRONG ? "wrong" : null;
        if (judged.step() == LoginStep.DONE) {
            // 간편 로그인이 원래 사이트로 돌아와 그 화면의 판단이 끝으로 본 것이다. 사이트 자체 로그인의 끝은 아래 판단이 정한다
            finishWithWork(entry);
            return LoginCards.state(entry, judged.form());
        }
        entry.step = judged.step();
        LoginCardState state = LoginCards.state(entry, judged.form());
        if (entry.finished) {
            return state;
        }
        return judgedEnd(entry, judging.card(entry, entry.judgedTab().tab(), judged.form(), state, true));
    }


    /** 간편 로그인 단추를 누른 뒤의 판정이다. 멈춘 계정 화면이 앞서 받아 로그인하지 못한 값의 사이트면 그 값을 다시 넣는다. */
    LoginCardState appliedProvider(LoginEntry entry, Judged judged) {
        LoginCardState state = applied(entry, judged);
        return entry.finished || entry.provider == null ? state : cards.refillRejected(this, judging, entry).orElse(state);
    }


    /**
     * 카드가 원격 화면을 연다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 열고, 그 탭에 제출 감지를 건다(설계 「PR2 저장」 의 원격 화면 예외). 돌려준
     * {@code tab} 이 화면으로 열 탭이다. 로그인 탭을 열지 못하면(공개 웹 주소나 {@code https} 가 아님) 멈춘 탭을 감지 없이 연다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState screen(BrowserKey browserKey, UUID key, String stuckTab) {
        return screen(browserKey, key, stuckTab, null);
    }


    /** 판단을 그 넘기기를 낸 실행({@code origin})으로 돌리는 원격 화면 열기다. 「다 했어요」 뒤의 판단이 이 실행으로 돈다. */
    public LoginCardState screen(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        LoginEntry entry = lockedLoginEntry(browserKey, key);
        try {
            entry.judgeOrigin = entry.judgeOrigin == null ? origin : entry.judgeOrigin;
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            // 원격 화면을 연 뒤에는 사람이 볼 확인 창을 서버가 닫지 않는다
            entry.stopDialogs();
            // 사람이 화면에서 직접 하기로 했다. 카드에서 원격 화면으로 넘어간 때를 로그로 알 수 있게 남긴다
            log.info("login screen taken by person site={}, step={}", entry.site, entry.step);
            // 넣지 못했다는 안내는 그만 보인다
            entry.unfilled = false;
            entry.forgetCleared();
            entry.unpressed = null;
            entry.notDone = false;
            entry.refusedReason = null;
            // 원격 화면으로 직접 로그인하는 동안도 카드가 사람 차지로 남게 마지막 요청 시각을 갱신한다(browser-lock 설계 「주인 판정」)
            entry.recordHumanActivity(clock.instant());
            // 기본 칸 카드에서 화면을 열었으면 그 뒤로는 지금처럼 판단한다
            cards.takeUnjudged(key, browserKey);
            cards.noteScreen(entry, browserKey, stuckTab);
            if (entry.tab == null && !cards.openTab(entry, browserKey, stuckTab)) {
                return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
            }
            entry.screenHeld = true;
            boolean first = entry.watch == null;
            entry.refreshWatch = () -> watchWorking(entry, false);
            watchWorking(entry, true);
            // 앞 감지가 받아 둔 값을 옮긴 뒤에 적는다. 이번 화면에서 낸 값이 아니다
            entry.screenOpened();
            if (first) {
                keepBeforeScreen(entry);
            }
            // 제출 감지는 값을 넣는 탭에 걸고, 화면은 간편 로그인이 원래 사이트로 돌아왔으면 그 사이트 탭을 보인다
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, entry.judgedTab().tab());
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 원격 화면의 제출 감지를 값을 넣는 탭({@link LoginEntry#working()})에 건다. 이미 걸었고 그 탭과 호스트가 그대로면 두고, 간편 로그인이 원래 사이트로
     * 돌아오는 등 값을 넣는 탭이나 호스트가 바뀌었으면 앞 감지를 멈추고 다시 건다. 사람이 원격 화면에서 원래 사이트의 로그인 창에 직접 넣은 값도 받으려는
     * 것이다. 앞 감지가 받아 둔 값은 계정 사이트가 받은 값이라 그 줄의 저장 후보로 옮긴다. 감지가 받은 값은 감지를 건 화면의 줄에 저장한다.
     *
     * @param open 감지를 건 적이 없어도 거는가. 원격 화면을 열 때만 참이다
     */
    private void watchWorking(LoginEntry entry, boolean open) {
        if (entry.tab == null || entry.finished || (entry.watch == null && !open)) {
            return;
        }
        LoginTab tab = entry.working();
        String key = tab.tab() + "@" + tab.loginHost();
        if (entry.watch != null && key.equals(entry.watchKey)) {
            return;
        }
        if (entry.watch != null) {
            entry.watch.run();
            Optional.ofNullable(entry.captured.getAndSet(null)).ifPresent(got -> cards.holdCaptured(entry, got));
            log.info("login submit watch moved site={} row={}", entry.site, entry.workingSite());
        }
        String site = entry.workingSite();
        String host = tab.loginHost();
        if (!LoginSites.belongs(host, site)) {
            entry.watch = () -> {
            };
        } else {
            entry.watch = watcher.watch(entry.browserKey, tab, values -> entry.capture(values, clock.instant(), site, host));
        }
        entry.watchKey = key;
    }


    /**
     * 카드가 보인 판단이 로그인 칸 단계({@code credentials}, {@code wrong}, {@code rejected})이고 유지 선택을 골랐으면 화면을 넘기기 전에 켠다(login-keep
     * 설계 「원격 화면」, 스펙 REQ4). 화면을 넘기려고 판단을 새로 부르지 않는다. 판단 없는 기본 칸 카드와 {@code human} 판단은 켜지 않는다. 켰는지는 제출
     * 감지가 받은 켜짐으로 로그인이 끝날 때 정한다. 실패하면 켜지 않은 것으로 보고 화면을 넘긴다.
     */
    private void keepBeforeScreen(LoginEntry entry) {
        JudgeSlot.Result shown = entry.shown;
        // 로그인 화면이 아니라는 판단은 단계가 null 이다. Set.of 는 null 을 물으면 던진다
        if (shown == null || shown.judgment() == null || !shown.judgment().login() || !SCREEN_KEEP_STAGES.contains(shown.judgment().stage())
            || shown.judgment().keep() == null) {
            return;
        }
        try {
            KeepPress keep = driver.keepBeforeScreen(entry, shown);
            log.info("login keep before screen result={}", keep);
        } catch (RuntimeException ex) {
            log.info("login keep before screen failed cause={}", FailureCause.trace(ex));
        }
    }


    /**
     * 사람이 원격 화면에서 「다 했어요」 를 눌렀다. 로그인 탭을 판단해 끝일 때만 제출 감지가 받은 값을 저장하고 작업 주소로 돌아간다. 끝이 아니면 판단이 고른
     * 카드(값 받기, 사람 할 일)를 다시 보이고 받은 값은 저장하지 않는다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 끝이지만 값을
     * 받지 못했고 저장할 수 있으면 {@code reenter} 로 아이디와 비밀번호 칸을 다시 보이게 한다.
     *
     * <p>다른 요청이나 뒤 따라가기가 그 로그인을 판단하는 중이면 거절하지 않고 끝나기를 기다린다. 그사이 로그인이 끝났으면 그 끝을 돌려준다.
     *
     * @throws ApiException {@link LoginEntry#SETTLE_WAIT} 을 기다려도 앞선 판단이 끝나지 않으면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginCardState done(BrowserKey browserKey, UUID key) {
        LoginEntry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, browserKey.userId()) || entry.watch == null) {
            return new LoginCardState("", "", LoginStep.DONE, List.of(), null, null);
        }
        if (!entry.lockSettled(LoginEntry.SETTLE_WAIT)) {
            throw busy(entry, "done");
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            entry.notDone = false;
            entry.handedBack++;
            // 사람이 화면을 돌려줬다. 그 전에 낸 값을 넣지 않은 까닭은 그만 보인다
            entry.refusedReason = null;
            if (entry.reenter && entry.captured.get() == null) {
                // 끝난 로그인의 값을 다시 받는 중이고 원격 화면에서 새로 받은 값도 없다. 그사이 바뀐 화면을 다시 판단해 저장 없이 끝내지 않는다
                return LoginCards.reenter(entry);
            }
            // 받은 값은 판정이 끝난 뒤에 꺼낸다. 판정이 예외(사람 잠금 등)로 끝나거나 탭을 읽지 못하면 값을 그대로 두고 다시 누르게 한다.
            // 간편 로그인 팝업이 스스로 닫혔으면 사이트로 돌아온 화면으로 끝을 본다
            // 사이트가 로그인 뒤 유지 질문을 띄웠으면 사람이 화면을 돌려준 지금 판단이 고른 유지 단추를 누른다(login-keep 스펙 REQ4)
            judging.forgetUnfinished(entry, entry.judgedTab().tab());
            judging.autoAfterScreen(entry);
            Judged judged = steps.settle(entry, driver.judge(browserKey, entry.judgedTab(), LoginForm.Progress.FRESH));
            // 사이트 자체 로그인과 간편 로그인 모두 판단할 탭의 판단으로 끝을 본다(flow.md 「로그인 고리」)
            Optional<JudgeStatus> status = judging.statusOn(entry, entry.judgedTab().tab());
            if (status.isEmpty()) {
                // 판단하지 못했다. 받은 값을 그대로 두고 다시 누르게 한다
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "login tab could not be judged");
            }
            if (status.get() == JudgeStatus.DONE) {
                return cards.screenDone(entry, new Judged(LoginStep.DONE, judged.form(), judged.progress(), judged.submitted()), this::finish);
            }
            // 끝이 아니다. 받은 값은 끝 판단 뒤에만 저장한다. 틀린 값이면 버리고, 남은 인증을 마친 뒤 다시 누를 수 있게 그 밖에는 둔다
            if (status.get() == JudgeStatus.WRONG_VALUES) {
                Optional.ofNullable(entry.captured.getAndSet(null)).ifPresent(LoginEntry.Captured::wipe);
            }
            entry.step = judged.step();
            // 사람이 화면을 돌려줬다. 이어 가는 단계에서는 판단이 고른 이어 가기 단추를 다시 누른다
            entry.screenHeld = false;
            return judging.card(entry, entry.judgedTab().tab(), judged.form(), LoginCards.state(entry, judged.form()), true);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 「다 했어요」 를 처리하는 동안의 카드다. 잠금 없이 읽고, 진행 기록이 없으면 사이트 이름 없이 돌려준다. */
    public LoginCardState finishing(BrowserKey browserKey, UUID key) {
        return entry(browserKey, key).map(entry -> LoginCards.state(entry, null))
            .orElseGet(() -> new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, null)).asWorking(LoginCardMarks.REQUEST)
            .withHint(LoginCardMarks.CHECKING);
    }


    /**
     * 다른 기록으로 바뀐 기록을 정리한다. 바뀐 기록은 {@link #expire} 와 {@link #end} 가 보지 않는다. 그 기록을 쓰던 요청이 있으면 끝난 뒤 받아 둔 값을
     * 지우고, 그 요청이 연 로그인 탭이 있으면 닫고 로그인 잠금을 놓는다. 다른 진행 기록의 잠금을 쥔 채 부르지 않는다.
     */
    private void dropReplaced(LoginEntry entry) {
        entry.lock.lock();
        try {
            if (entry.tab != null) {
                // 이 기록을 찾아 둔 요청이 닫은 탭을 쓰지 않게 한다
                entry.ended = true;
                cleanup.close(entry, ALL_FIELDS, driver, steps);
            }
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /**
     * 찾은 뒤 잠금을 잡는 사이 만료가 뺐거나 다시 로그인이 바꾼 기록인가. 참이면 잠금을 놓고 기록을 다시 찾는다. 카드가 닫힌 것은 아니다. {@link #end} 가
     * 닫힌 표시를 먼저 두고 기록을 빼므로 기록을 먼저 본다.
     */
    private boolean replaced(UUID key, LoginEntry entry) {
        return entries.get(key) != entry && !closed.containsKey(key);
    }


    /** 다시 로그인이 남긴 로그인 탭을 카드가 이어받는다(설계 「PR3 꺼내기 전 확인」). 받은 값이 없어 저장하지 않고, 기록이 있거나 닫혔으면 탭을 닫는다. */
    public void adopt(UUID key, BrowserKey browserKey, Relogin result) {
        if (result.siteBlocked()) {
            // 카드가 서기 전에 저장한 로그인을 해 보다 막혔다. 넘길 탭이 없어도 카드에 남긴다
            cards.siteBlocked(key, browserKey.userId(), result.site());
        }
        LoginValueAnswers answers = inherit(key, browserKey, result);
        if (result.tab() == null) {
            return;
        }
        LoginEntry entry = taken(browserKey, result.tab());
        entry.card = key;
        if (result.siteBlocked()) {
            entry.siteBlocked.set(true);
        }
        entry.tab = result.tab();
        entry.site = result.site();
        entry.saving = answers;
        entry.progress = result.progress();
        entry.step = result.step();
        entry.notice = result.step() == LoginStep.WRONG ? "wrong" : null;
        // 카드가 이어받은 뒤의 판단은 실행이 끝난 뒤라 사용자의 예비 자리에서 센다
        entry.child = false;
        if (closed.containsKey(key)) {
            cleanup.close(entry, ALL_FIELDS, driver, steps);
            return;
        }
        // 카드를 읽기만 했거나 로그인 탭을 열지 못한 기록은 다시 로그인이 남긴 탭의 기록으로 바꾼다. 빼고 넣는 사이에 카드 읽기가 빈 기록을 만들지 못하게
        // 한 번에 바꾼다
        AtomicReference<LoginEntry> before = new AtomicReference<>();
        LoginEntry registered = entries.compute(key, (ignored, found) -> {
            if (found != null && (found.tab != null || found.finished)) {
                return found;
            }
            before.set(found);
            return entry;
        });
        try {
            // 등록하는 사이 카드가 닫혔을 수 있다. 닫기가 이 기록을 보지 못하고 지나갔으면 여기서 회수한다
            if (registered != entry || closed.containsKey(key) && entries.remove(key, entry)) {
                cleanup.close(entry, ALL_FIELDS, driver, steps);
            }
        } finally {
            // 앞 기록을 쓰던 요청이 끝나기를 기다릴 수 있어 새 기록을 등록한 뒤에 정리한다
            Optional.ofNullable(before.get()).ifPresent(this::dropReplaced);
        }
    }


    /** 다시 로그인이 카드에 넘기지 않는 로그인 탭을 칸을 비운 뒤 닫는다. 닫힌 것을 확인하지 못하면 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    public void dispose(BrowserKey browserKey, LoginTab tab) {
        cleanup.close(taken(browserKey, tab), ALL_FIELDS, driver, steps);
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
    private LoginEntry taken(BrowserKey browserKey, LoginTab tab) {
        LoginEntry entry = Optional.ofNullable(parked.remove(tab.tab())).filter(found -> Objects.equals(found.userId, browserKey.userId()))
            .orElseGet(() -> new LoginEntry(browserKey, clock.instant()));
        entry.tab = tab;
        entry.screenInput = () -> steps.screenInput(entry.userId);
        return entry;
    }


    /**
     * 카드가 닫혔다. 작업 탭에서 확인한 승인 완료를 저장하고, 끝나지 않았으면 로그인하지 못한 값을 확인 안 됨으로 저장한다. 넣은 칸을 비우고 로그인 탭을 닫은 뒤 잠금을 놓는다.
     * 기록이 없으면 아무것도 하지 않는다. 진행 중인 요청은 끝난 뒤 정리하고, 승인 확인이 끊겨도 탭과 잠금을 놓는다.
     *
     * @param done 사람이 끝냈다고 닫았는가
     */
    public void end(UUID key, boolean done) {
        // 닫힌 표시를 기록을 빼기 전에 둔다. 그 뒤에 잠금을 잡은 요청은 이 표시를 보고 물러난다
        closed.put(key, clock.instant());
        cards.forget(key);
        requestedKeys.remove(key);
        LoginEntry entry = entries.remove(key);
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            entry.ended = true;
            // 승인 대기만 저장을 시도한다. 확인이 끊기면 아래 정리가 탭과 잠금을 놓는다
            boolean confirmed = false;
            if (done && entry.pendingApproval() && !entry.trusted) {
                try {
                    confirmed = confirmApproval(entry).filter(JudgeStatus.DONE::equals).isPresent();
                } catch (RuntimeException ex) {
                    log.warn("card login approval confirm failed cause={}", FailureCause.trace(ex));
                }
            }
            if (!confirmed) {
                cards.saveClosed(entry);
                cleanup.close(entry, ALL_FIELDS, driver, steps);
                if (entry.unsaved || done && entry.reenter) {
                    judging.ended(entry);
                    // 원격 화면으로 로그인을 마쳤지만 저장할 값이 없거나 다시 넣지 않아 저장 없이 끝냈다. 끝이니 저장과 상관없이 작업 주소로 돌아간다(flow.md 「로그인 고리」 의 경로 표)
                    cards.reloadStuck(entry.browserKey, entry.site, entry.tab, true);
                } else if (done && entry.trusted) {
                    // 로그인됐는지 확인하지 못했지만 사람이 이어서 하기를 골랐다. 로그인된 값으로는 저장하지 않고 작업 주소로 돌아가 비서가 그 화면을 본다
                    cards.reloadStuck(entry.browserKey, entry.site, entry.tab, true);
                }
            }
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /** 진행 기록의 보존 시각부터 {@link #LIFETIME} 이 지난 기록을 닫고 받은 지 그만큼 지난 값을 지운다(설계 DECISION25). 로그인하지 못한 값은 지우기 전에 저장한다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void expire() {
        Instant cutoff = clock.instant().minus(LIFETIME);
        entries.forEach((key, entry) -> {
            // 요청이 잠금을 쥔 동안 수명을 바꿀 수 있어 잠금을 잡고 다시 본다. 잡지 못하면 다음 점검에서 본다(rule-68)
            if ((entry.retainedAt.isBefore(cutoff) || entry.valuesOutlived(cutoff)) && entry.lock.tryLock()) {
                try {
                    if (entry.retainedAt.isBefore(cutoff) && entry.tab == null && !entry.finished) {
                        // 카드를 읽기만 했거나 로그인 탭을 열지 못한 기록은 닫힌 표시 없이 뺀다. 뒤늦게 넣어도 새 기록으로 받는다. 탭을 열지 못한
                        // 기록은 받아 둔 값을 쥐고 있을 수 있고, 빼고 나면 다시 점검하지 않으므로 여기서 지운다
                        entries.remove(key, entry);
                        cards.saveClosed(entry);
                        entry.wipe();
                    } else if (entry.retainedAt.isBefore(cutoff)) {
                        end(key, false);
                    } else if (entry.valuesOutlived(cutoff)) {
                        // 카드를 다시 만져 기록은 남았다. 오래된 값만 지우고, 로그인하지 못한 값은 그때까지의 답으로 저장한 뒤 지운다
                        cards.saveOutlived(entry, cutoff);
                        entry.wipeOutlived(cutoff);
                    }
                } finally {
                    entry.lock.unlock();
                }
            }
        });
        closed.values().removeIf(at -> at.isBefore(cutoff));
        cleanup.retry(driver, steps);
    }


    /**
     * 사람이 「다 했어요」 를 누르거나 끝냈다고 카드를 닫았다. 판단할 탭을 다시 판단해 끝이면 받은 값의 저장을 확정하고 작업 주소로 돌아간다. 간편 로그인도
     * 판단할 탭({@link ProviderSteps})의 판단으로 끝을 본다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     *
     * @return 새로 판단한 상태. {@code DONE} 이면 로그인을 끝냈다. 판단하지 못했으면 빈 값이다
     */
    Optional<JudgeStatus> confirmApproval(LoginEntry entry) {
        if (entry.provider != null) {
            // 간편 로그인은 판단할 탭(살아 있는 가장 새 탭이나 돌아온 탭)을 먼저 고른다
            steps.settle(entry, driver.judge(entry.browserKey, entry.judgedTab(), entry.progress));
        }
        String tab = entry.judgedTab().tab();
        judging.forgetUnfinished(entry, tab);
        Optional<JudgeStatus> status = judging.statusOn(entry, tab);
        if (status.filter(JudgeStatus.DONE::equals).isPresent()) {
            finishWithWork(entry);
        } else {
            log.info("card login not finished on human done site={}", entry.site);
        }
        return status;
    }


    /** 끝을 본 로그인을 저장하고 로그인 탭을 닫은 뒤 기억한 작업 주소로 돌아간다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    private void finishWithWork(LoginEntry entry) {
        // 원격 화면에서 냈지만 아직 거두지 않은 값이 있으면 저장 후보로 옮긴다. 카드 읽기가 끝을 봐도 카드로 낸 앞선 값이 아니라 마지막에 낸 값을 저장한다
        Optional.ofNullable(entry.captured.getAndSet(null)).ifPresent(got -> cards.holdCaptured(entry, got));
        entry.dropDoubted();
        finish(entry, true);
    }


    /** 그 넘기기의 카드가 로그인하는 사이트다. 진행 기록이 없거나 아직 사이트를 모르면 빈 값이다. 열린 카드를 이어받을지 정할 때 쓴다. */
    public Optional<String> site(BrowserKey browserKey, UUID key) {
        return entry(browserKey, key).map(entry -> entry.site).filter(site -> site != null && !site.isEmpty());
    }


    /** 사람이 그 카드를 마지막으로 조작한 시각이다. 로그인 카드가 사람 차지인 10분을 센다(browser-lock 설계). */
    public Optional<Instant> humanActivityAt(BrowserKey browserKey, UUID key) {
        return entry(browserKey, key).map(entry -> entry.humanActivityAt);
    }


    /** 주인의 진행 기록이다. 승인 카드의 단추와 다시 요청({@link LoginApprovals})이 잠근 뒤 쓴다. */
    Optional<LoginEntry> entry(BrowserKey browserKey, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, browserKey.userId()));
    }


    /** 원격 화면에서 끝낸 로그인은 저장한 뒤 기억한 작업 주소로 돌아간다. */
    void finish(LoginEntry entry) {
        finish(entry, true);
    }


    /**
     * 로그인이 끝났다. 묻지 않고 저장한 뒤 값을 지우고 로그인 탭을 닫는다. {@code reloadStuck} 이면 멈춘 탭을 기억한 작업 주소로 돌린다. 끝났다는 표시는 저장 결과를 적은 뒤에
     * 둔다. 잠금 없이 읽는 쪽이 저장 안내가 빠진 끝난 카드를 보지 않게 하려는 것이다.
     */
    private void finish(LoginEntry entry, boolean reloadStuck) {
        judging.ended(entry);
        // 원격 화면에서 사람이 유지 선택을 켠 채 제출했으면 켠 사이트다. 꺼서 냈거나 켜 둔 선택이 없었으면 세지 않는다
        if (Boolean.TRUE.equals(entry.keptByScreen)) {
            entry.keptSites.add(entry.workingSite());
        }
        entry.reportKept(keepRecords);
        SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
        try {
            outcome = cards.save(entry);
            cards.saveClosed(entry);
            cards.rememberMethod(entry);
        } finally {
            entry.notice = outcome.notice().orElse(null);
            cards.rememberSaving(entry);
            entry.step = LoginStep.DONE;
            entry.finished = true;
            entry.wipe();
            cleanup.close(entry, Set.of(), driver, steps);
            cards.reloadStuck(entry.browserKey, entry.site, entry.tab, reloadStuck);
        }
        log.info("card login finished site={} outcome={}", entry.site, outcome);
    }


    /** 그 넘기기의 기록을 만들거나 찾아 잠근다. 닫힌 넘기기면 기록을 빼고 {@code CONVERSATION_NOT_FOUND} 다. 부르는 쪽이 잠금을 푼다. */
    LoginEntry lockedLoginEntry(BrowserKey browserKey, UUID key) {
        LoginEntry entry = entries.computeIfAbsent(key, ignored -> newEntry(key, browserKey));
        if (!Objects.equals(entry.userId, browserKey.userId()) || !entry.lockSoon()) {
            throw busy(entry, "locked");
        }
        if (replaced(key, entry)) {
            // 기다리는 사이 빠진 기록에 값을 받으면 만료와 닫기가 보지 못해 남는다. 지금 기록으로 다시 잡는다
            entry.lock.unlock();
            return lockedLoginEntry(browserKey, key);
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
            throw busy(entry, "collapsed");
        }
        return entry;
    }


    /** 판정으로 단계를 바꾼다. 승인 화면과 시간 지남은 판단이 정한다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). */
    LoginApproval settle(LoginEntry entry, Judged judged) {
        if (judged.step() == LoginStep.DONE && (entry.progress.submitted().isPresent() || entry.provider != null)) {
            // 간편 로그인이 원래 사이트로 돌아와 그 화면의 판단이 끝으로 본 것이다. 판정 식은 사이트 자체 로그인의 끝을 정하지 않는다
            finishWithWork(entry);
            return null;
        }
        boolean shapeless = judged.step() == LoginStep.UNKNOWN || judged.step() == LoginStep.LEFT;
        if (entry.step != LoginStep.HUMAN || !shapeless) {
            entry.step = judged.step();
        }
        if (entry.step != LoginStep.HUMAN) {
            entry.forgetApproval();
        }
        return null;
    }


    private static ApiException closed() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this login card is closed");
    }


    /** 카드 요청이 겹쳐 거절할 때 어느 요청 길({@code where})에서 어느 단계였는지 남긴다. 값과 화면 글은 남기지 않는다. */
    static ApiException busy(LoginEntry entry, String where) {
        log.info("login card busy where={}, site={}, step={}, pressed={}", where, entry.site, entry.step, entry.pressedKind);
        return busy();
    }


    public static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
    }


    /** 로그인 탭과 팝업이 모두 닫힌 뒤 잠금을 놓는다. 확인하지 못한 탭은 다음 점검에 다시 닫는다. */
    private static final class TabCleanup {

        private static final Set<String> ALL_FIELDS = Set.of("username", "password", "code");
        private final Set<LoginEntry> unclosed = ConcurrentHashMap.newKeySet();


        /** 로그인 탭을 닫고 잠금을 놓는다. 닫힌 것을 확인하지 못하면 칸에 값이 남았을 수 있어 잠금을 쥔 채 다음 점검에서 다시 닫는다(설계 「실패와 일관성」). */
        void close(LoginEntry entry, Set<String> clear, BrowserLoginDriver driver, ProviderSteps steps) {
            // 가리기용으로 쥔 저장 아이디는 로그인 탭이 닫힐 때까지만 둔다
            entry.forgetSaved();
            if (entry.tabClosed) {
                return;
            }
            if (entry.watch != null) {
                entry.watch.run();
                entry.watch = null;
                entry.watchKey = null;
            }
            entry.stopDialogs();
            steps.close(entry, clear);
            if (entry.tab == null) {
                return;
            }
            boolean gone = false;
            try {
                gone = driver.close(entry.browserKey, entry.tab.tab(), clear);
            } catch (RuntimeException ex) {
                log.warn("card login tab close failed cause={}", FailureCause.trace(ex));
            }
            // 닫지 못했거나 찾지 못한 간편 로그인 팝업이 남았으면 다음 점검에서 함께 다시 닫는다
            if (gone && (entry.provider == null || (entry.provider.popups.isEmpty() && !entry.provider.lateUnchecked))) {
                entry.tabClosed = true;
                unclosed.remove(entry);
                if (entry.provider != null && entry.provider.account != null) {
                    entry.provider.account.release().close();
                }
                entry.tab.release().close();
            } else {
                unclosed.add(entry);
            }
        }


        void retry(BrowserLoginDriver driver, ProviderSteps steps) {
            for (LoginEntry entry : unclosed) {
                if (entry.lock.tryLock()) {
                    try {
                        close(entry, ALL_FIELDS, driver, steps);
                    } finally {
                        entry.lock.unlock();
                    }
                }
            }
        }
    }
}
