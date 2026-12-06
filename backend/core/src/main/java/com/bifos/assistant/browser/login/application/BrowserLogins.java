package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 넘기기마다 하나인 카드 로그인의 진행 기록이다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」, 설계 DECISION7).
 *
 * <p>기록은 JVM 메모리에 두고 넘기기 공개 번호가 열쇠다. 값은 저장한 때, 카드가 닫힌 때, 받은 지 10분 가운데 먼저 오는 때 지우고, 로그인 탭과
 * 잠금은 마지막 카드 요청부터 10분에 닫는다(설계 DECISION25). 끝나면 묻지 않고 {@link SavedLogins#save} 로 저장한다(스펙 REQ3). 겹친 요청은
 * {@code BROWSER_LOGIN_BUSY} 다. 부르는 쪽이 주인과 넘기기를 확인한 뒤 트랜잭션 밖에서 부른다.
 */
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
    private final List<LoginEntry> unclosed = new CopyOnWriteArrayList<>();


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
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState view(Long userId, UUID key, String stuckTab, Long origin) {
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
            Judged judged = steps.settle(entry, driver.judge(userId, entry.working(), entry.progress));
            // 승인을 기다리는 사이 새 비밀번호 화면을 거쳤으면 끝나도 저장하지 않는다
            entry.newPassword |= judged.form() != null && judged.form().newPassword();
            LoginCardState state = LoginCards.state(entry, judged.form(), settle(entry, judged));
            if (entry.finished) {
                return state;
            }
            boolean offer = entry.provider == null && entry.progress.submitted().isEmpty() && judged.form() != null;
            state = offer ? cards.offer(userId, entry.site, state, judged.form(), false, List.of(), entry.methodMissing) : state;
            return judging.card(entry, entry.working().tab(), state, false);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 받은 값을 칸에 넣고 제출한 뒤 다음 단계를 돌려주고 값을 지운다. 처음이면 새 로그인 탭을 연다. 겹치거나 사람이 쥐고 있으면 {@link ApiException} 이다. */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values) {
        try {
            // 카드가 닫힌 뒤 늦게 온 요청이면 다시 만든 기록을 빼고 새 로그인 탭을 열지 않는다
            LoginEntry entry = lockedLoginEntry(userId, key);
            try {
                entry.touchedAt = clock.instant();
                // 한 번 쓰는 값은 이 요청 안에서 시작한 판단의 요약에서만 가리고, 요청이 끝나면 놓는다(설계 DECISION51)
                entry.oneTime = ONE_TIME.stream().map(values::get).flatMap(Optional::stream).toList();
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


    /** 넣거나 누른 뒤의 판정으로 단계를 정하고, 끝났으면 저장한다. 끝나지 않았으면 바뀐 화면을 바로 판단한다. */
    LoginCardState applied(LoginEntry entry, Judged judged) {
        entry.progress = judged.progress();
        entry.step = judged.step();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        entry.notice = judged.step() == LoginStep.WRONG ? "wrong" : null;
        if (judged.step() == LoginStep.DONE) {
            finish(entry);
        }
        LoginCardState state = LoginCards.state(entry, judged.form());
        return entry.finished ? state : judging.card(entry, entry.working().tab(), state, true);
    }


    /**
     * 카드가 원격 화면을 연다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 열고, 그 탭에 제출 감지를 건다(설계 「PR2 저장」 의 원격 화면 예외). 돌려준
     * {@code tab} 이 화면으로 열 탭이다. 로그인 탭을 열지 못하면(막는 사이트, {@code https} 아님) 멈춘 탭을 감지 없이 연다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState screen(Long userId, UUID key, String stuckTab) {
        LoginEntry entry = lockedLoginEntry(userId, key);
        try {
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            if (entry.tab == null && !openTab(entry, userId, stuckTab)) {
                return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
            }
            if (entry.watch == null) {
                entry.watch = watcher.watch(userId, entry.working(), values -> capture(entry, values));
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
            return ScreenLoginDone.settle(entry, judged, ended, savedLogins.available(), this::finish);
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
        entry.savedFilled = true;
        if (closed.containsKey(key) || entries.putIfAbsent(key, entry) != null) {
            close(entry, ALL_FIELDS);
            return;
        }
        // 등록하는 사이 카드가 닫혔을 수 있다. 닫기가 이 기록을 보지 못하고 지나갔으면 여기서 회수한다
        if (closed.containsKey(key) && entries.remove(key, entry)) {
            close(entry, ALL_FIELDS);
        }
    }


    /** 다시 로그인이 카드에 넘기지 않는 로그인 탭을 칸을 비운 뒤 닫는다. 닫힌 것을 확인하지 못하면 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    public void dispose(Long userId, LoginTab tab) {
        close(taken(userId, tab), ALL_FIELDS);
    }


    /** 기억한 방식으로 다시 로그인하다 멈춘 진행 기록을 맡긴다. 간편 로그인의 팝업까지 {@link #adopt} 가 이어받고 {@link #dispose} 가 닫는다. */
    void park(LoginEntry entry) {
        parked.put(entry.tab.tab(), entry);
    }


    /** 다시 로그인이 카드에 넘기지 않는 진행 기록을 로그인 탭과 간편 로그인 팝업까지 칸을 비운 뒤 닫는다. */
    void discard(LoginEntry entry) {
        close(entry, ALL_FIELDS);
    }


    /** 맡긴 진행 기록을 꺼낸다. 없으면 그 로그인 탭만 가진 새 기록이다. */
    private LoginEntry taken(Long userId, LoginTab tab) {
        LoginEntry entry = Optional.ofNullable(parked.remove(tab.tab())).filter(found -> Objects.equals(found.userId, userId))
            .orElseGet(() -> new LoginEntry(userId, clock.instant()));
        entry.tab = tab;
        return entry;
    }


    /** 제출 감지가 보낸 값을 둔다. 아이디를 모르면 빈 바이트다. 앞서 받은 값은 지운다. */
    private void capture(LoginEntry entry, LoginValues values) {
        try {
            Optional<byte[]> password = values.get("password");
            if (password.isPresent() && !entry.ended) {
                entry.valuesAt = entry.valuesAt == null ? clock.instant() : entry.valuesAt;
                byte[] username = values.get("username").map(byte[]::clone).orElseGet(() -> new byte[0]);
                Optional.ofNullable(entry.captured.getAndSet(new LoginCredentials(username, password.get().clone())))
                    .ifPresent(LoginCredentials::wipe);
            }
        } finally {
            values.wipe();
        }
    }


    /**
     * 진행 중인 요청이 끝나면 칸을 비우고 탭을 닫은 뒤 잠금을 놓는다. 사람이 휴대폰 승인 대기에서 「로그인을 마쳤어요」로 닫으면 저장한다.
     *
     * @param done 사람이 끝냈다고 닫았는가
     */
    public void end(UUID key, boolean done) {
        // 닫힌 표시를 기록을 빼기 전에 둔다. 그 뒤에 잠금을 잡은 요청은 이 표시를 보고 물러난다
        closed.put(key, clock.instant());
        LoginEntry entry = entries.remove(key);
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            entry.ended = true;
            // 다시 넣어 달라는 중에 닫았거나(「저장 안 함」) 원격 화면을 저장 없이 마쳤으면 저장하지 않는다
            if (done && !entry.finished && entry.step == LoginStep.SETTLED && !entry.reenter && !entry.unsaved && !entry.expiredBack) {
                finish(entry);
                return;
            }
            close(entry, ALL_FIELDS);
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
        for (LoginEntry entry : unclosed) {
            unclosed.remove(entry);
            close(entry, ALL_FIELDS);
        }
    }


    /** 그 넘기기의 카드가 로그인하는 사이트다. 진행 기록이 없거나 아직 사이트를 모르면 빈 값이다. 열린 카드를 이어받을지 정할 때 쓴다. */
    public Optional<String> site(Long userId, UUID key) {
        return entry(userId, key).map(entry -> entry.site).filter(site -> site != null && !site.isEmpty());
    }


    /** 주인의 진행 기록이다. 승인 카드의 단추와 다시 요청({@link LoginApprovals})이 잠근 뒤 쓴다. */
    Optional<LoginEntry> entry(Long userId, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, userId));
    }


    /** 로그인이 끝났다. 묻지 않고 저장한 뒤 값을 지우고 로그인 탭을 닫은 다음 멈춘 탭을 새로 고친다({@link LoginCards#reloadStuck}). */
    void finish(LoginEntry entry) {
        entry.finished = true;
        SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
        try {
            if (entry.provider != null && entry.provider.viaAccount()) {
                // 간편 로그인으로 끝났다. 사이트 줄에 방식을 기록한다(설계 「PR7 로그인 방식 저장」)
                savedLogins.rememberProvider(entry.userId, entry.site, entry.tab.loginHost(), entry.provider.method());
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
            close(entry, Set.of());
            cards.reloadStuck(entry.userId, entry.site, entry.tab);
        }
        log.info("card login finished site={} outcome={}", entry.site, outcome);
    }


    /** 로그인 탭을 닫고 잠금을 놓는다. 닫힌 것을 확인하지 못하면 칸에 값이 남았을 수 있어 잠금을 쥔 채 다음 점검에서 다시 닫는다(설계 「실패와 일관성」). */
    private void close(LoginEntry entry, Set<String> clear) {
        if (entry.watch != null) {
            entry.watch.run();
            entry.watch = null;
        }
        steps.close(entry, clear);
        if (entry.tab == null) {
            return;
        }
        boolean gone = false;
        try {
            gone = driver.close(entry.userId, entry.tab.tab(), clear);
        } catch (RuntimeException ex) {
            log.warn("card login tab close failed kind={}", ex.getClass().getSimpleName());
        }
        // 닫지 못했거나 찾지 못한 간편 로그인 팝업이 남았으면 다음 점검에서 함께 다시 닫는다
        if (gone && (entry.provider == null || (entry.provider.popups.isEmpty() && !entry.provider.lateUnchecked))) {
            if (entry.provider != null && entry.provider.account != null) {
                entry.provider.account.release().close();
            }
            entry.tab.release().close();
        } else {
            unclosed.add(entry);
        }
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
            entry.step = LoginStep.DONE;
            finish(entry);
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


    private static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
    }
}
