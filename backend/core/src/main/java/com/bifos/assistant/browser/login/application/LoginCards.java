package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SignedOutAccount;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 진행 기록과 판정으로 로그인 카드의 상태를 만든다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). 판단이 고른 간편 로그인
 * 단추가 있고 그 사이트의 로그인 방식을 모르면 선택지({@code providers})를 더하고, 간편 로그인 방식을 기억했으면 그 방식({@code method})을 더한다
 * (「PR7 로그인 방식 저장」, 「PR8 단계와 카드」, 스펙 DECISION55, DECISION60). 단추 글은 카드 응답에만 나간다. "판단 전" 기본 칸 카드와 그 첫 제출,
 * 로그인 탭 열기, 끝난 로그인의 저장도 맡는다(「PR10 저장한 로그인 먼저」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginCards {

    private final BrowserLoginDriver driver;
    private final SavedLogins savedLogins;
    private final Clock clock;
    private final LoginCardBlocks blocks;
    /**
     * "판단 전" 인 넘기기와 그 사이트다(설계 「PR10 저장한 로그인 먼저」 의 기본 칸 카드). 받은 값의 10분과 따로 첫 제출, 원격 화면 열기, 카드 닫힘에서 빠지고,
     * 재시작에서만 없어진다. 재시작 뒤의 줄은 지금처럼 판단한다.
     */
    private final Map<UUID, Unjudged> unjudged = new ConcurrentHashMap<>();


    private record Unjudged(BrowserKey browserKey, String site) {
    }


    /**
     * 판단이 사람이 풀어야 하는 화면({@code human})으로 나온 탭과 그때 판단이 쓴 안내 한 줄이다. 같은 탭에 새 로그인 카드가 서면 아이디 칸 대신 이 화면을 먼저
     * 알린다(사용자 결정 2026-12-16). 다른 판단이 나오거나 {@link BrowserLogins#LIFETIME} 이 지나면 빠지고 재시작에서 없어진다.
     */
    private final Map<String, HumanTab> humanTabs = new ConcurrentHashMap<>();


    private record HumanTab(BrowserKey browserKey, String message, String method, Instant at) {
    }


    /**
     * 비서가 로그인 주소로 알렸고 저장한 로그인이 없어 판단 없이 적은 넘기기다. 첫 제출 전까지 카드는 화면을 판단하지 않고 아이디와 비밀번호 칸을
     * 보인다(설계 「PR10 저장한 로그인 먼저」, 스펙 DECISION101).
     *
     * @param site 비서가 준 주소의 등록 도메인. 카드의 사이트 이름이다
     */
    void markUnjudged(UUID key, BrowserKey browserKey, String site) {
        unjudged.put(key, new Unjudged(browserKey, site));
    }


    /** 화면을 판단한 모델이 사이트가 로그인을 막았다고 보았다. 진행 기록에 남기고, 카드가 있으면 카드 줄에도 바로 적는다. */
    void siteBlocked(LoginEntry entry) {
        // 표시를 먼저 남긴다. 그사이 카드가 이 기록을 이어받으면 adopt 가 표시를 보고 적는다
        entry.siteBlocked.set(true);
        if (entry.card != null) {
            siteBlocked(entry.card, entry.userId, entry.site);
        }
    }


    /** 카드 줄에 막힘을 적는다. 적지 못해도 로그인은 계속하고, 만료로 닫을 때 진행 기록의 표시를 다시 본다. */
    void siteBlocked(UUID card, Long userId, String site) {
        try {
            blocks.blocked(card, userId, site);
        } catch (RuntimeException ex) {
            log.warn("login card block record failed handoffId={} kind={}", card, ex.getClass().getSimpleName());
        }
    }


    /** 그 탭의 판단을 적는다. 사람이 풀어야 하는 화면이면 무엇이 떴는지와 함께 두고, 아니면 앞 표시를 뺀다. */
    void judged(BrowserKey browserKey, String tab, LoginJudgment judgment) {
        if (tab == null) {
            return;
        }
        if (judgment != null && judgment.login() && judgment.stage() == JudgeStage.HUMAN) {
            Instant now = clock.instant();
            humanTabs.values().removeIf(mark -> mark.at().isBefore(now.minus(BrowserLogins.LIFETIME)));
            // 카드에 보일 글이라 사이트 문구처럼 줄을 펴고 길이를 자른다. 판단은 이미 넣은 값을 가린 요약으로 했다
            humanTabs.put(tab, new HumanTab(browserKey, LoginScreenDigest.siteMessage(judgment.message(), List.of()).orElse(null),
                LoginScreenDigest.siteMessage(judgment.method(), List.of()).orElse(null), now));
        } else if (judgment != null) {
            humanTabs.remove(tab);
        }
    }


    /**
     * 이 카드가 받은 값을 저장하는지 붙인 카드다. 저장을 쓸 수 없거나 사용자가 그 사이트의 스위치를 껐으면 저장하지 않는다. 간편 로그인의 계정 화면이면 그 제공자의
     * 사이트를 본다.
     */
    LoginCardState withSaving(Long userId, LoginCardState card) {
        String site = card.provider() != null && card.provider().site() != null ? card.provider().site() : card.site();
        return card.withSavesLogin(savedLogins.savesFor(userId, site));
    }


    /** 사람이 풀어야 하는 화면 카드다. 판단이 쓴 안내 한 줄이 있으면 카드가 그 글로 무엇을 하면 되는지 알린다. */
    static LoginCardState human(String site, String tab, String message, String method) {
        return new LoginCardState(site, LoginSites.name(site), LoginStep.HUMAN, List.of(), null, tab, null, List.of(), null, null, LoginCardState.PRIMARY)
            .withSite(message, null).withHumanMethod(method);
    }


    /**
     * "판단 전" 넘기기의 기본 칸 카드다. 로그인 탭을 열기 전(첫 제출 전)이면 판단을 부르지 않고 아이디와 비밀번호 칸, 작은 "화면 열기" 를
     * 돌려준다. 그 밖에는 빈 값이고 지금처럼 판단한다.
     *
     * @param entry 그 넘기기의 진행 기록. 없으면 {@code null}
     */
    Optional<LoginCardState> unjudgedCard(BrowserKey browserKey, UUID key, String stuckTab, boolean closed, LoginEntry entry) {
        Unjudged waiting = unjudged.get(key);
        if (waiting == null || !Objects.equals(waiting.browserKey().userId(), browserKey.userId()) || closed || entry != null && (entry.tab != null || entry.finished)) {
            return Optional.empty();
        }
        HumanTab human = stuckTab == null ? null : humanTabs.get(stuckTab);
        if (human != null && Objects.equals(human.browserKey().userId(), browserKey.userId()) && !human.at().isBefore(clock.instant().minus(BrowserLogins.LIFETIME))) {
            // 같은 탭이 이미 사람이 풀어야 하는 화면으로 판단됐다. 아이디 칸을 먼저 받지 않고 무엇이 떴는지 알린다
            return Optional.of(human(waiting.site(), stuckTab, human.message(), human.method()));
        }
        return Optional.of(new LoginCardState(waiting.site(), LoginSites.name(waiting.site()), LoginStep.USERNAME, List.of("username", "password"),
            null, stuckTab).withScreen(LoginCardState.SECONDARY));
    }


    /** "판단 전" 이면 그 표시를 빼고 기본 칸 카드에 보인 사이트를 돌려준다. 아니면 빈 값이다. 다른 사용자의 표시는 건드리지 않는다. */
    Optional<String> takeUnjudged(UUID key, BrowserKey browserKey) {
        Unjudged waiting = unjudged.get(key);
        boolean taken = waiting != null && Objects.equals(waiting.browserKey().userId(), browserKey.userId()) && unjudged.remove(key, waiting);
        return taken ? Optional.of(waiting.site()) : Optional.empty();
    }


    void dropUnjudged(UUID key) {
        unjudged.remove(key);
    }


    /**
     * "판단 전" 기본 칸 카드의 첫 제출이다(설계 「PR10 저장한 로그인 먼저」 의 첫 제출 뒤 판단 표). 멈춘 탭 주소를 새 로그인 탭으로 다시 열고 한 번 판단한 뒤
     * 그 판단으로 나눈다. 받은 값은 진행 기록이 쥐고(설계 DECISION7) 끝, 카드 닫힘, 받은 지 10분 가운데 먼저 오는 때 지운다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     *
     * <ul>
     * <li>판단이 로그인됐다고 봄(쿠키로 이미 로그인됨): 카드를 끝으로 접고 받은 값을 저장한다(스펙 DECISION103)</li>
     * <li>로그인 화면이 아니지만 로그인됐는지 확인되지 않음(로그인하지 않은 홈): 받은 값을 쥔 채 카드를 두고, 끝나지 않고 닫히면 확인 안 됨으로 저장한다</li>
     * <li>화면이 아직 넘어가는 중: 받은 값을 쥔 채 다시 판단하고, 화면이 정해지면 이 갈래를 이어서 탄다({@link #resumeFirst})</li>
     * <li>사람이 풀어야 하는 화면(접근 제한, 봇 확인)이나 판단 실패: 큰 "화면 열기" 의 {@code UNKNOWN}</li>
     * <li>아이디와 비밀번호 칸: 받은 값을 넣고 제출한다</li>
     * <li>아이디만 먼저 받는 화면: 아이디를 넣고, 다음 화면에 비밀번호 칸이 보이면 비밀번호를 넣는다</li>
     * <li>그 밖(간편 로그인 단추만 있거나 칸이 맞지 않는 화면, 인증 단계): 값을 넣지 않고 그 화면의 카드다</li>
     * </ul>
     *
     * @param judging 로그인 탭을 판단하는 일. 판단이 이 카드 상태를 쓰므로 빈으로 받지 않고 부르는 쪽이 넘긴다
     * @param shownSite 기본 칸 카드에 보인 사이트. 연 로그인 탭의 등록 도메인이 다르면 받은 값을 쓰지 않는다
     */
    LoginCardState firstSubmit(BrowserLogins logins, LoginJudging judging, LoginEntry entry, BrowserKey browserKey, String stuckTab, LoginValues values,
        String shownSite) {
        entry.hold(values, values.shownSite().orElse(shownSite), clock.instant());
        if (!openTab(entry, browserKey, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        if (elsewhere(entry, shownSite) || values.shownSite().filter(shown -> elsewhere(entry, shown)).isPresent()) {
            // 로그인 주소가 다른 등록 도메인의 로그인 화면(외부 SSO 등)으로 옮겨 갔다. 카드에 보인 사이트로 받은 값을 그 도메인에 넣거나 저장하지 않고
            // 지우며, 새 사이트의 카드를 보인다
            entry.dropHeld();
            return logins.refuse(entry, browserKey);
        }
        entry.firstReceived = true;
        String tab = entry.working().tab();
        Optional<JudgeSlot.Result> judged = judging.nowOn(entry, tab);
        LoginJudgment judgment = judged.map(JudgeSlot.Result::judgment).orElse(null);
        judged(browserKey, tab, judgment);
        judged(browserKey, stuckTab, judgment);
        if (judgment == null) {
            entry.step = LoginStep.UNKNOWN;
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, tab);
        }
        if (LoginJudgment.statusOf(judgment, true) == JudgeStatus.MOVING) {
            // 모델은 넘어가는 중 화면을 사람 할 일이나 로그인 화면으로 함께 적기도 한다. 어느 단계로 적었든 넘어가는 중이면 받은 값을 쥔 채 기다리고, 화면이
            // 정해지면 아래와 같은 갈래를 이어서 탄다
            entry.shown = judged.get();
            entry.shownTab = tab;
            entry.firstWaiting = true;
            return logins.viewTab(entry, browserKey);
        }
        if (judgment.login() && judgment.stage() == JudgeStage.HUMAN) {
            // 받은 값을 연 화면이 접근 제한이나 봇 확인이다. 쥔 값은 원격 화면으로 마치거나 카드가 닫힐 때 확인 안 됨으로 저장한다(스펙
            // DECISION121). 카드는 판단의 안내 한 줄과 큰 원격 화면 단추를 보인다
            entry.keepHeld();
            entry.shown = judged.get();
            entry.shownTab = tab;
            entry.step = LoginStep.HUMAN;
            String message = LoginJudging.siteMessage(entry, judged.get(), judgment.message());
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.HUMAN, List.of(), null, tab, null, List.of(), null, null,
                LoginCardState.PRIMARY).withSite(message, entry.savedMark())
                    .withHumanMethod(LoginScreenDigest.siteMessage(judgment.method(), LoginJudging.held(entry)).orElse(null));
        }
        entry.shown = judged.get();
        entry.shownTab = tab;
        if (!judgment.login()) {
            JudgeStatus status = LoginJudgment.statusOf(judgment, true);
            if (status == JudgeStatus.DONE) {
                // 제출 뒤 연 화면이 쿠키로 이미 로그인된 화면이다. 로그인을 끝까지 하지 않았어도 받은 값을 저장한다(스펙 DECISION103)
                entry.useHeld(entry.valuesSite());
                logins.finish(entry);
                return state(entry, null);
            }
            if (status == JudgeStatus.NOT_LOGIN) {
                // 로그인하지 않은 홈처럼 로그인됐는지 확인되지 않은 화면이다. 받은 값을 쥔 채 카드는 닫지 않는다. 끝나지 않고 닫히면 확인 안 됨으로 저장한다
                entry.keepHeld();
            }
            return logins.viewTab(entry, browserKey);
        }
        return fillFirst(logins, judging, entry, browserKey, judgment).orElseGet(() -> logins.viewTab(entry, browserKey));
    }


    /**
     * 첫 제출 뒤 넘어가는 중이던 화면이 정해졌다. {@link #firstSubmit} 의 갈래를 이어서 탄다. 로그인됐다고 본 화면은 카드 읽기가 이미 끝냈다. 로그인하지 않은 홈이나
     * 사람이 풀 화면이면 쥔 값을 카드가 닫힐 때 확인 안 됨으로 저장할 값으로 두고, 로그인 칸이면 쥔 값을 넣는다. 아직 넘어가는 중이거나 판단하지 못했으면 더 기다린다. 화면이 다른 사이트로 갔으면
     * 쥔 값을 지우고 넣지 않은 까닭을 카드에 단다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     *
     * @param card 정해진 화면으로 만든 카드
     */
    LoginCardState resumeFirst(BrowserLogins logins, LoginJudging judging, LoginEntry entry, BrowserKey browserKey, LoginCardState card) {
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        if (judgment == null || card.step() == LoginStep.JUDGING || LoginJudgment.statusOf(judgment, true) == JudgeStatus.MOVING) {
            return card;
        }
        entry.firstWaiting = false;
        if (!LoginSites.belongs(entry.shown.digest().host(), entry.workingSite())) {
            log.info("card login first values dropped reason=site_changed site={}", entry.site);
            entry.dropHeld();
            // 기록의 사이트는 원래 사이트 그대로라, 카드에 알릴 옮겨 간 사이트를 화면에서 정한다
            movedTo(entry.shown.digest().host(), entry.workingSite()).ifPresent(moved -> entry.strayedSite = moved);
            return logins.refuse(entry, browserKey);
        }
        if (!judgment.login() || judgment.stage() == JudgeStage.HUMAN) {
            entry.keepHeld();
            return card;
        }
        return fillFirst(logins, judging, entry, browserKey, judgment).orElse(card);
    }


    /**
     * 다시 연 로그인 화면에, 그 사이트에서 받은 값을 진행 기록에서 다시 넣는다. 마지막에 낸 값이 먼저이고 없으면 로그인하지 못한 값이다. 간편 로그인의 계정 화면이면 그 계정 사이트에서 받은 값이다. 넘어가는
     * 중이면 화면이 정해진 뒤 이어서 넣는다. 그 사이트에서 받은 값이 없으면 아무것도 하지 않고 빈 값이다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    Optional<LoginCardState> refillRejected(BrowserLogins logins, LoginJudging judging, LoginEntry entry) {
        if (!entry.reholdRejected()) {
            return Optional.empty();
        }
        String tab = entry.working().tab();
        Optional<JudgeSlot.Result> judged = judging.nowOn(entry, tab);
        LoginJudgment judgment = judged.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment == null) {
            return Optional.of(logins.viewTab(entry, entry.browserKey));
        }
        entry.shown = judged.get();
        entry.shownTab = tab;
        entry.firstWaiting = LoginJudgment.statusOf(judgment, true) == JudgeStatus.MOVING;
        Optional<LoginCardState> filled = entry.firstWaiting ? Optional.empty() : fillFirst(logins, judging, entry, entry.browserKey, judgment);
        if (filled.isEmpty() && !entry.firstWaiting) {
            // 넣을 칸이 없다. 저장할 값은 따로 쥐고 있으므로 넣으려던 사본만 지운다
            entry.dropHeld();
        }
        return Optional.of(filled.orElseGet(() -> logins.viewTab(entry, entry.browserKey)));
    }


    /** 첫 제출로 받아 쥔 값을 판단이 고른 아이디와 비밀번호 칸에 넣고 제출한다. 칸이 맞지 않거나 쥔 값이 없으면 넣지 않고 빈 값이다. */
    private static Optional<LoginCardState> fillFirst(BrowserLogins logins, LoginJudging judging, LoginEntry entry, BrowserKey browserKey,
        LoginJudgment judgment) {
        boolean credentials = judgment.stage() == JudgeStage.CREDENTIALS && judgment.captcha() == null;
        String site = entry.workingSite();
        if (credentials && judgment.username() != null && judgment.password() != null && entry.holds(site, "username") && entry.holds(site, "password")) {
            return Optional.of(fillHeld(logins, entry, browserKey, "username", "password"));
        }
        if (credentials && judgment.username() != null && judgment.password() == null && entry.holds(site, "username")) {
            return Optional.of(fillHeldUsername(logins, judging, entry, browserKey));
        }
        return Optional.empty();
    }


    /** 판단한 첫 아이디 화면의 카드에서도 받은 두 값을 먼저 쥐고 아이디만 낸다. 실제로 고른 칸과 판단이 없으면 기존 넣기를 쓴다. */
    Optional<LoginCardState> splitCredentials(BrowserLogins logins, LoginJudging judging, LoginEntry entry, BrowserKey browserKey,
        LoginValues values, Instant at) {
        if (!values.fields().equals(Set.of("username", "password")) || entry.submittedInFlow() || entry.newPassword
            || entry.secondPasswordSeen || entry.onlySecondPassword) {
            return Optional.empty();
        }
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        boolean usernameFirst = judgment == null ? entry.step == LoginStep.USERNAME || entry.stuckStep == LoginStep.USERNAME
            : judgment.login() && judgment.stage() == JudgeStage.CREDENTIALS && judgment.username() != null && judgment.password() == null
                && judgment.captcha() == null;
        if (!usernameFirst) {
            return Optional.empty();
        }
        if (!entry.browserKey.equals(browserKey)) {
            entry.dropHeld();
            entry.step = LoginStep.UNKNOWN;
            return Optional.of(state(entry, null).withScreen(LoginCardState.PRIMARY));
        }
        entry.hold(values, entry.workingSite(), at);
        return Optional.of(fillHeldUsername(logins, judging, entry, browserKey));
    }


    /** 아이디를 먼저 실제로 낸 뒤 같은 로그인 탭의 비밀번호 칸이 정해질 때까지 받은 비밀번호를 쥔다. */
    private static LoginCardState fillHeldUsername(BrowserLogins logins, LoginJudging judging, LoginEntry entry, BrowserKey browserKey) {
        String site = entry.workingSite();
        String tab = entry.working().tab();
        String host = entry.shown == null ? entry.working().loginHost() : entry.shown.digest().host();
        int before = entry.submits;
        // 아이디 제출이 곧바로 끝이나 승인으로 이어져도 내지 않은 비밀번호를 저장 후보로 옮기지 않는다
        entry.heldOnlyForStagedPassword = true;
        LoginCardState state = fillHeld(logins, entry, browserKey, "username");
        if (entry.finished || !entry.holds(site, "password")) {
            return state;
        }
        if (entry.unfilled || entry.submits != before + 1 || !site.equals(entry.workingSite()) || !tab.equals(entry.working().tab())) {
            entry.dropHeld();
            return state;
        }
        entry.stagedPassword = new LoginEntry.StagedPassword(site, tab, host, entry.submits);
        if (state.step() == LoginStep.JUDGING && !entry.screenHeld && !entry.taken.getAsBoolean()) {
            // 아이디 뒤 화면의 판단이 뒤에서 돈다. 끝나지 않았으면 다음 카드 읽기가 같은 차례를 이어 간다
            judging.nowOn(entry, tab);
            return logins.viewTab(entry, browserKey);
        }
        return resumeStagedPassword(logins, entry, browserKey, state);
    }


    /** 아직 내지 않은 비밀번호를 그 차례의 다음 로그인 비밀번호 칸에만 한 번 넣는다. 화면을 읽지 못하거나 사람이 할 단계면 다시 넣지 않는다. */
    static LoginCardState resumeStagedPassword(BrowserLogins logins, LoginEntry entry, BrowserKey browserKey, LoginCardState state) {
        LoginEntry.StagedPassword pending = entry.stagedPassword;
        if (pending == null) {
            return state;
        }
        if (!entry.browserKey.equals(browserKey) || entry.finished || entry.screenHeld || entry.taken.getAsBoolean() || entry.newPassword
            || entry.secondPasswordSeen || entry.onlySecondPassword || entry.submits != pending.submits() || entry.tab == null
            || !pending.host().equals(entry.working().loginHost()) || !pending.site().equals(entry.workingSite()) || !pending.tab().equals(entry.working().tab())
            || !entry.holds(pending.site(), "password") || !entry.heldAt().plus(BrowserLogins.LIFETIME).isAfter(logins.now())) {
            entry.dropHeld();
            return state;
        }
        if (state.step() == LoginStep.JUDGING) {
            return state;
        }
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        boolean password = state.step() == LoginStep.CREDENTIALS && state.fields().equals(List.of("password"))
            && entry.progress.submitted().isPresent() && entry.lastFilled.equals(Set.of("username"))
            && judgment != null && judgment.login() && judgment.stage() == JudgeStage.CREDENTIALS && judgment.username() == null
            && judgment.password() != null && judgment.captcha() == null && !judgment.flow().secondPassword()
            && pending.tab().equals(entry.shownTab) && pending.host().equals(entry.shown.digest().host());
        if (!password) {
            entry.dropHeld();
            return state;
        }
        // 이 뒤의 실패나 늦은 카드 읽기로 같은 비밀번호를 자동 제출하지 않는다
        entry.stagedPassword = null;
        entry.stagedFillHost = pending.host();
        entry.stagedAccountRequired = judgment.flow().signedOutAccount() != null;
        try {
            if (!stagedAccountMatches(entry, entry.shown, entry.shown.digest())) {
                return state;
            }
            return fillHeld(logins, entry, browserKey, "password");
        } finally {
            entry.stagedFillHost = null;
            entry.stagedAccountRequired = false;
            entry.dropHeld();
        }
    }


    /** 계정 글이 보이면 먼저 낸 아이디와 정확히 같아야 한다. 글이 없으면 첫 제출과 같은 탭·호스트의 로그인 판단으로만 이어 간다. */
    static boolean stagedAccountMatches(LoginEntry entry, JudgeSlot.Result shown, LoginScreenDigest now) {
        if (shown.judgment().flow().signedOutAccount() == null) {
            return !entry.stagedAccountRequired;
        }
        Optional<LoginValues> username = entry.heldCopy(entry.workingSite(), "username");
        if (username.isEmpty()) {
            return false;
        }
        try {
            return username.get().get("username").filter(value -> SignedOutAccount.matches(shown, value)
                && SignedOutAccount.matches(shown, now, value)).isPresent();
        } finally {
            username.get().wipe();
        }
    }


    /**
     * 저장한 값으로 넣은 진행에서 같은 칸이 다시 보였을 때 한 번 더 넣을 저장 값을 꺼낸다(스펙 DECISION122). 쓸 수 있는 줄의 최근 1시간 시도가 상한(3번)이면
     * 꺼내지 않고, 꺼낼 때 시도로 센다. 받은 쪽이 넣은 뒤 바로 지운다.
     */
    Optional<LoginValues> savedRefill(LoginEntry entry, List<String> fields) {
        if (fields.isEmpty() || !savedRefillable(entry)) {
            return Optional.empty();
        }
        Optional<LoginCredentials> opened = savedLogins.open(entry.userId, entry.site, Set.copyOf(fields));
        if (opened.isEmpty()) {
            return Optional.empty();
        }
        savedLogins.markAttempt(entry.userId, entry.site);
        try {
            Map<String, byte[]> values = new HashMap<>();
            fields.forEach(field -> values.put(field, ("username".equals(field) ? opened.get().username() : opened.get().password()).clone()));
            return Optional.of(new LoginValues(values));
        } finally {
            opened.get().wipe();
        }
    }


    /** 그 사이트의 저장 값을 지금 다시 꺼내 넣을 수 있는가. 저장 값이 있고 최근 1시간의 시도가 상한 아래일 때다. 시도를 세지 않는다. */
    boolean savedRefillable(LoginEntry entry) {
        return savedLogins.available() && savedLogins.target(entry.userId, entry.site)
            .filter(target -> target.hasValues() && target.recentAttempts() < BrowserRelogin.MAX_ATTEMPTS).isPresent();
    }


    /** 쥔 값 가운데 고른 칸을 넣고 제출한다. 넣은 값은 {@link BrowserLogins#fillAndApply} 가 저장 후보로 옮기고, 넘긴 복사본은 넣은 뒤 지운다. */
    private static LoginCardState fillHeld(BrowserLogins logins, LoginEntry entry, BrowserKey browserKey, String... kinds) {
        LoginValues values = entry.heldCopy(entry.workingSite(), kinds).orElseThrow();
        try {
            return logins.fillAndApply(entry, browserKey, values, entry.heldAt());
        } finally {
            values.wipe();
        }
    }


    /** 로그인 잠금을 잡고 새 로그인 탭을 열어 기록에 둔다. 다른 사이트의 카드로 받아 쥔 값이 있으면 지운다. 열지 못하면 거짓이다. */
    boolean openTab(LoginEntry entry, BrowserKey browserKey, String stuckTab) {
        Optional<LoginTab> opened = driver.open(browserKey, stuckTab);
        if (opened.isEmpty()) {
            return false;
        }
        entry.tab = opened.get();
        entry.site = LoginSites.site(entry.tab.loginHost()).orElse(entry.tab.loginHost());
        entry.progress = driver.progress(browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        entry.heldFor(entry.site);
        return true;
    }


    /**
     * 카드로 받아 넣고 제출한 값이 사이트 거부를 만났다. 카드가 닫힐 때 확인 안 됨으로 저장할 값으로 두고 "다시 해 보기" 에도 쓴다(설계 「PR11 확인 안 됨 저장」,
     * 「PR11 다시 해 보기」). 저장하지 않을 값(꺼진 스위치, key 를 쓸 수 없음, 새 비밀번호 화면)은 들고 있지 않고 지운다.
     */
    void keepRejected(LoginEntry entry) {
        ReceivedLogin last = entry.current;
        if (last == null || last.password() == null) {
            return;
        }
        String site = last.site();
        boolean whole = !entry.newPassword && last.whole();
        boolean settled = last.state() == ReceivedLogin.State.WRONG || entry.keepsSame(last);
        if (whole && settled) {
            // 사이트가 이미 틀렸다고 한 값이거나, 카드를 되풀이해 읽어 이미 쥔 값이다
            return;
        }
        boolean keep = whole && savedLogins.savesFor(entry.userId, site);
        log.info("card login rejected values site={} kept={}", entry.site, keep);
        if (keep) {
            entry.keepUnfinished(last);
            return;
        }
        if (whole) {
            // 저장하지 않을 사이트다. 새 비밀번호처럼 줄에 저장할 수 없는 값이 거부됐을 때는 앞서 쥔 값을 남긴다
            entry.dropUnfinished(site);
        }
        if (entry.provider != null && entry.provider.isAccount(site)) {
            // 거부된 값과 같은 계정 사이트에서 앞서 받은 값도 남기지 않는다
            entry.provider.row(site).wipe();
        }
        entry.wipeCurrent();
    }


    /**
     * 로그인하지 못한 값을 쥔 채 로그인이 끝나거나, 카드가 닫히거나, 값의 수명이 다했다. 확인 안 됨으로 한 번 저장한다. 로그인 도중에는 저장하지 않으므로,
     * 뒤에 틀렸다고 나온 값이 저장소에 남지 않는다. 값을 받은 뒤 그 사이트의 저장값이 바뀌었으면 덮지 않는다. 저장이 실패해도 던지지 않는다. 메시지에 값은 없다.
     */
    void saveClosed(LoginEntry entry) {
        entry.unfinished().forEach(kept -> saveUnfinished(entry, kept));
    }


    /** 받은 지 오래된 값만 {@link #saveClosed} 처럼 저장한다. 나중에 받은 다른 사이트의 값은 그대로 쥔다. */
    void saveOutlived(LoginEntry entry, Instant cutoff) {
        entry.unfinished().stream().filter(kept -> kept.before(cutoff)).forEach(kept -> saveUnfinished(entry, kept));
    }


    /** 받은 값을 그 사이트의 줄에 저장한다. 로그인을 끝낸 값이 아니면 확인 안 됨이고, 값을 받은 뒤 그 사이트의 저장값이 바뀌었으면 덮지 않는다. */
    private SaveOutcome store(LoginEntry entry, ReceivedLogin login, boolean confirmed) {
        SaveOutcome outcome = confirmed
            ? savedLogins.save(entry.userId, login.site(), login.host(), login.credentials(), SavedLoginStatus.READY)
            : savedLogins.saveUnfinished(entry.userId, login.site(), login.host(), login.credentials(), login.at());
        if (outcome.stored()) {
            // 이 로그인이 방금 저장한 줄을 앞서 로그인하지 못한 값으로 덮지 않는다
            entry.dropUnfinished(login.site());
        }
        return outcome;
    }


    private void saveUnfinished(LoginEntry entry, ReceivedLogin kept) {
        try {
            SaveOutcome outcome = store(entry, kept, false);
            log.info("card login closed values site={} outcome={}", kept.site(), outcome);
        } catch (RuntimeException ex) {
            log.warn("card login unverified save failed site={} cause={}", kept.site(), FailureCause.trace(ex));
        } finally {
            entry.dropUnfinished(kept.site());
        }
    }


    /**
     * 끝난 로그인의 값을 저장한다. 저장이 실패해도 던지지 않는다. 메시지에 값은 없다. 비밀번호를 사이트에 넣고
     * 제출하지 않고 판단 전 카드로 받아 쥔 값으로 저장하면(쿠키로 이미 로그인된 화면, 원격 화면으로 마친 로그인) 그 값으로 로그인한 적이 없어 확인 안
     * 됨이다(스펙 DECISION112).
     */
    SaveOutcome save(LoginEntry entry) {
        try {
            SaveOutcome outcome = SaveOutcome.SKIPPED;
            boolean received = entry.hasPassword();
            for (ReceivedLogin login : entry.finishedWith()) {
                boolean confirmed = login.passed();
                outcome = store(entry, login, confirmed);
                entry.ownLoginStored |= confirmed && login.from(entry.site) && outcome.stored();
            }
            if (entry.provider != null) {
                entry.provider.rows().stream().filter(row -> row.savedUsed && !row.storable())
                    .forEach(row -> savedLogins.recordValuesUsed(entry.userId, row.site));
            }
            if (!received && !entry.hasPassword() && entry.savedValuesSite != null) {
                // 다시 로그인이 넣은 저장값으로 시작한 로그인을 카드에서 추가 인증만 마쳐 끝냈다. 새로 받은 값이 없어 저장하지 않고, 넣은 저장값이 확인됐다
                savedLogins.recordValuesUsed(entry.userId, entry.savedValuesSite);
            }
            return outcome;
        } catch (RuntimeException ex) {
            // 저장이 실패해도 로그인 탭과 잠금은 놓는다
            log.warn("card login save failed site={} cause={}", entry.site, FailureCause.trace(ex));
            return SaveOutcome.UNAVAILABLE;
        }
    }


    /**
     * 간편 로그인으로 끝났으면 사이트 줄에 방식을 기록한다(설계 「PR7 로그인 방식 저장」). 원래 사이트로 돌아와 그 사이트의 아이디로 마쳐 그 값을 저장했으면 방식은 사이트
     * 자체 아이디이므로 기록하지 않는다. {@link #save} 뒤에 부른다. 기록이 실패해도 던지지 않는다.
     */
    void rememberMethod(LoginEntry entry) {
        if (entry.provider == null || !entry.provider.viaAccount() || entry.ownLoginStored) {
            return;
        }
        try {
            boolean typed = entry.provider.returned != null ? entry.provider.typed() : entry.provider.typed() || entry.submits > 0 || entry.current != null;
            savedLogins.rememberProvider(entry.userId, entry.site, entry.tab.loginHost(), entry.provider.method(typed));
        } catch (RuntimeException ex) {
            log.warn("card login method save failed site={} cause={}", entry.site, FailureCause.trace(ex));
        }
    }


    /** 그때 뒤에 저장한 로그인으로 어느 사이트든 로그인을 마쳤는가. 자동 로그인은 카드의 진행 기록에 남지 않아 저장소의 기록으로 본다. 읽지 못하면 알 수 없어 참이다. */
    boolean savedLoginUsed(Long userId, Instant since) {
        try {
            return savedLogins.usedSince(userId, since);
        } catch (RuntimeException ex) {
            log.warn("card login could not read saved login use cause={}", FailureCause.trace(ex));
            return true;
        }
    }


    /** 원격 제출도 카드 제출과 같은 줄에만 합친다. 비밀번호만 제출했으면 같은 줄에서 먼저 받은 아이디를 유지한다. */
    void holdCaptured(LoginEntry entry, ReceivedLogin got) {
        try {
            String site = got.site();
            entry.credentialsSite = site;
            entry.submitted(got);
            entry.valuesRenewed();
            if (entry.provider != null && entry.provider.returned != null && !entry.provider.isAccount(site)) {
                entry.submits = Math.max(entry.submits, entry.provider.accountSubmits + 1);
            }
        } finally {
            got.wipe();
        }
    }


    /** 진행 기록 없이 멈춘 탭을 판정한 카드다. 아직 제출하지 않은 로그인 화면이면 기억한 간편 로그인을 더한다. */
    LoginCardState fresh(BrowserKey browserKey, String stuckTab) {
        Optional<LoginForm> form = driver.inspect(browserKey, stuckTab);
        if (form.isEmpty()) {
            return new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        String host = form.get().host();
        String site = LoginSites.site(host).orElse(host);
        LoginStep step = form.get().step(LoginForm.Progress.FRESH);
        LoginCardState state = new LoginCardState(site, LoginSites.name(site), step, form.get().cardFields(step), null, stuckTab);
        return offer(browserKey, site, state, form.get(), false, List.of(), false);
    }


    /**
     * 로그인 탭 없이 비서가 보던 멈춘 탭을 보는 카드다. 그 탭에서 휴대폰 승인을 기다리는 화면을 보인 뒤 판단이 그 사이트에 로그인됐다고 하면 끝으로
     * 바꾼다(설계 「마침 단추의 화면 확인」). 로그인은 됐지만 그 화면만 추가 확인을 요구한 때다. 받은 값이 없어 저장하지 않는다. 그 밖에는 받은 카드 그대로다.
     */
    LoginCardState watched(LoginEntry entry, LoginCardState state) {
        boolean done = entry.shown != null && entry.shown.found().filter(judgment -> LoginJudgment.statusOf(judgment, true) == JudgeStatus.DONE)
            .isPresent();
        if (!entry.approvalSeen || !done) {
            return state;
        }
        entry.site = entry.site.isEmpty() ? state.site() : entry.site;
        entry.doneScreen = entry.shown.digest();
        entry.step = LoginStep.DONE;
        entry.finished = true;
        log.info("card login finished on the stuck tab site={}", entry.site);
        return state(entry, null);
    }


    /**
     * 로그인을 마친 카드의 멈춘 탭을 로그인을 시작할 때 기억한 작업 주소로 돌린다({@link BrowserLoginDriver#resumeWork}). 멈춘 탭에는 로그인 전 화면이 남아 있어, 그대로 두면 이어 가는 실행이 옛 로그인 칸을 읽고 다시 로그인 화면으로
     * 본다. 그사이 사람이 그 탭에서 다른 화면(결제 등)으로 갔으면 입력을 지우지 않게 둔다. 던지지 않는다.
     */
    void reloadStuck(BrowserKey browserKey, String site, LoginTab tab, boolean reloadStuck) {
        String stuck = tab == null ? null : tab.stuckTab();
        if (reloadStuck && stuck != null && !driver.resumeWork(browserKey, tab)) {
            log.info("card login could not return to the work page site={}", site);
        }
    }


    /**
     * 판정 식 카드에 기억한 방식이나 선택지를 더한다. 단계가 아이디와 비밀번호나 아이디이거나 아직 제출하지 않은 글자 칸 없는 화면일 때만이다.
     *
     * @param submitted 이 로그인 흐름에서 이미 제출했는가
     * @param found 카드에 보인 판단의 간편 로그인 선택지
     * @param ignoreMethod 기억한 방식과 같은 글의 단추를 이 흐름에서 찾지 못했다. 방식을 모르는 것처럼 선택지를 다시 보인다(스펙 REQ21)
     */
    LoginCardState offer(BrowserKey browserKey, String site, LoginCardState state, LoginForm form, boolean submitted, List<LoginCardState.Choice> found,
        boolean ignoreMethod) {
        boolean screenStep = state.step() == LoginStep.CREDENTIALS || state.step() == LoginStep.USERNAME || (!submitted && form.fields().isEmpty());
        return screenStep ? offer(browserKey, site, state, form.url(), found, ignoreMethod) : state;
    }


    /**
     * 카드에 간편 로그인 선택지나 기억한 방식을 더한다. 공개 웹 주소가 아니면 더하지 않는다. 그 사이트의 방식이 사이트 자체 아이디이고 입력칸이 있으면
     * 그대로, 간편 로그인이면 그 방식을, 모르면 판단이 고른 간편 로그인 단추가 있을 때 선택지를 더한다(스펙 DECISION60).
     *
     * @param url 그 화면의 주소
     * @param found 판단이 고른 간편 로그인 선택지
     * @param ignoreMethod 기억한 방식과 같은 글의 단추를 이 흐름에서 찾지 못했다. 방식을 모르는 것처럼 선택지를 다시 보인다(스펙 REQ21)
     */
    LoginCardState offer(BrowserKey browserKey, String site, LoginCardState state, String url, List<LoginCardState.Choice> found, boolean ignoreMethod) {
        if (BrowserTabControl.nonPublicAddress(url)) {
            return state;
        }
        Optional<LoginMethod> method = savedLogins.method(browserKey.userId(), site).filter(known -> !ignoreMethod || known.kind() == LoginMethod.Kind.SITE);
        if (method.isPresent()) {
            LoginMethod known = method.get();
            if (known.kind() == LoginMethod.Kind.PROVIDER) {
                return state.withMethod(method(known.name(), known.label(), providerSite(known)));
            }
            if (!state.fields().isEmpty()) {
                return state;
            }
            // 자체 로그인 칸을 열지 못했을 때 선택지까지 숨기면 카드에서 할 수 있는 일이 없다.
        }
        return found.isEmpty() ? state : state.withProviders(found);
    }


    /**
     * 기억한 간편 로그인의 선택지다. 화면 요소가 아닌 그 사이트에 기억한 방식이라, 번호는 글로만 만든다. 고르면 서버가 이 번호를 그 사이트의 기억한 방식과
     * 다시 맞춰 보고 같은 글의 단추를 누른다.
     */
    static LoginCardState.Choice method(String name, String label) {
        return method(name, label, null);
    }


    /** 번호는 글로만 만들고, 제공자 도메인은 화면이 로고를 찾는 데만 쓴다. */
    static LoginCardState.Choice method(String name, String label, String site) {
        return new LoginCardState.Choice(Sha256.hex16("method\n" + name + "\n" + label), name, label, site);
    }


    /** 기억한 방식의 제공자 도메인이다. 도메인 없이 저장된 옛 기록은 이름표의 이름으로 찾는다. */
    private static String providerSite(LoginMethod known) {
        return known.providerSite() != null ? known.providerSite() : LoginSites.siteOfName(known.name()).orElse(null);
    }


    /** 원격 화면을 저장 없이 마친 끝이다. 뒤이은 카드 닫기가 휴대폰 승인 완료로 보고 저장하지 않게 표시한다. */
    private LoginCardState unsaved(LoginEntry entry) {
        entry.unsaved = true;
        return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.DONE, List.of(), null, null);
    }


    /**
     * 원격 화면을 여는 때에 카드가 넣을 칸을 찾지 못한 화면이었는지 적어 둔다. 카드로 아무것도 넣지 않고 처음 여는 화면만 본다. 판단이 정한 단계가 없으면 판정 식
     * 카드로 본다.
     */
    void noteScreen(LoginEntry entry, BrowserKey browserKey, String stuckTab) {
        if (entry.tab == null && entry.watch == null) {
            LoginStep shown = entry.step != null ? entry.step : fresh(browserKey, stuckTab).step();
            entry.screenWithoutFields = shown == LoginStep.UNKNOWN;
        }
    }


    /** 원격 화면으로 끝난 로그인의 아이디와 비밀번호를 다시 받는 카드다. */
    static LoginCardState reenter(LoginEntry entry) {
        return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.DONE, List.of("username", "password"), LoginCardMarks.REENTER, null);
    }


    /** 사이트가 응답하지 않아 로그인 화면을 다시 열지 못한 카드다. 거부 단계로 두어 "다시 해 보기" 를 남긴다. */
    static LoginCardState unanswered(LoginEntry entry) {
        entry.step = LoginStep.REJECTED;
        return state(entry, null).withSite(null, entry.savedMark())
            .withHint(entry.siteBlocked.get() ? LoginCardMarks.NO_RESPONSE_BLOCKED : LoginCardMarks.NO_RESPONSE);
    }


    /**
     * 잠금 없이 읽는 마지막 단계다. 칸이 필요 없는 단계(승인 기다림, 끝, 알 수 없음)만 돌려주고, 칸이 필요한 단계이거나 첫 제출이 도는 중이거나
     * 카드가 닫혔으면 null 이다. 칸 없는 응답은 입력칸을 지우기 때문이다.
     */
    static LoginCardState lastKnown(LoginEntry entry) {
        boolean known = entry.finished || entry.step == LoginStep.HUMAN || entry.step == LoginStep.DONE || entry.step == LoginStep.UNKNOWN
            || entry.step == LoginStep.NOT_LOGIN;
        if (entry.ended) {
            return null;
        }
        LoginCardState seen = entry.viewed;
        boolean noticed = seen != null && (entry.unpressed != null || entry.refusedReason != null)
            && Objects.equals(seen.unpressed(), entry.unpressed);
        if (!entry.finished && !entry.submitting && noticed) {
            // 고른 단추를 누르지 못했거나 낸 값을 넣지 않은 안내가 잠금을 쥔 읽기가 도는 사이에도 사라지지 않게 마지막 카드를 그대로 돌려준다
            return seen;
        }
        if (!entry.finished && entry.step == LoginStep.HUMAN && seen != null && seen.step() == LoginStep.HUMAN) {
            // 사람 할 일 카드는 판단이 쓴 제목과 물음, 화면 단추를 그대로 돌려준다. 잠금을 쥔 요청이 있는 동안의 읽기가 고정 문구만 남은 카드로 바꾸지 않게 한다
            return seen;
        }
        if (known) {
            return state(entry, null);
        }
        if (entry.submitting) {
            // 제출을 처리하는 동안은 마지막 칸 카드 대신 판단 중({@link #submitting})을 보여, 낸 값을 같은 칸에 다시 넣게 하지 않는다
            return null;
        }
        // 칸이나 그림 글자처럼 사람이 넣을 단계는 칸 없이 다시 그리지 않고, 잠금을 쥔 읽기가 마지막으로 돌려준 같은 단계의 카드를 그대로 돌려준다
        LoginCardState viewed = entry.viewed;
        // 다시 누르거나 화면을 열어 지운 안내는 앞 카드로 다시 보이지 않는다
        return viewed != null && viewed.step() == entry.step && Objects.equals(viewed.unpressed(), entry.unpressed) ? viewed : null;
    }


    /** 화면의 호스트가 {@code site} 밖의 다른 등록 도메인이면 그 도메인이다. 화면을 읽지 못했거나({@code null}) 도메인을 정할 수 없으면 빈 값이다. */
    static Optional<String> movedTo(String host, String site) {
        return host == null || LoginSites.belongs(host, site) ? Optional.empty() : LoginSites.site(host);
    }


    /**
     * 로그인 탭이 스스로 다른 사이트로 옮겨 가 낸 값을 넣지 않은 뒤의 카드면, 옮겨 간 사이트만 보이고 칸과 단추 없이 "화면 열기" 를 큰 단추로 둔다. 비서가
     * 요청한 로그인이 아니라 화면이 데려간 사이트라 카드로 값을 더 받지 않는다. 기록의 사이트는 바꾸지 않으므로 이 사이트 이름으로 온 제출도 넣지 않는다. 사람이
     * 단추나 화면을 눌러 까닭을 지운 뒤에도 탭이 그 사이트에 있으면 칸은 보이지 않고, 칸 없는 단계면 그 단계의 카드를 보인다. 탭이 원래 사이트로 돌아오면
     * 받은 카드 그대로다. 칸을 정하는 {@link LoginJudging} 한 곳에서만 부른다.
     *
     * @param host 카드의 칸을 정한 화면의 호스트. 읽지 못했으면 null 이다
     */
    static LoginCardState movedAway(LoginEntry entry, String host, LoginCardState state) {
        if (entry.finished || entry.tab == null || state.step() == LoginStep.DONE || !entry.judgedTab().tab().equals(entry.working().tab())) {
            return state;
        }
        Optional<String> moved = movedTo(host, entry.workingSite());
        if (host != null && LoginSites.belongs(host, entry.workingSite())) {
            entry.strayedSite = null;
        }
        if (moved.isPresent() && (entry.strayedSite != null || entry.refusedReason != null)) {
            entry.strayedSite = moved.get();
        }
        if (entry.strayedSite == null || entry.refusedReason == null && state.fields().isEmpty()) {
            return state;
        }
        return moved
            .map(site -> new LoginCardState(site, LoginSites.name(site), LoginStep.UNKNOWN, List.of(), state.notice(), state.tab())
                .withScreen(LoginCardState.PRIMARY).withUnpressed(state.unpressed()))
            .orElse(state);
    }


    /**
     * 다시 로그인이 넘긴 기록처럼 다른 요청이 잠금을 쥐고 카드를 처음 만드는 사이의 읽기다. 아직 돌려준 카드가 없으면 판단 중으로 보여 웹이 곧 다시 읽게 한다.
     * 사이트를 아직 모르거나 닫힌 기록이면 빈 값이다.
     */
    static Optional<LoginCardState> preparing(LoginEntry entry) {
        if (entry.ended || entry.site == null || entry.site.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.JUDGING, List.of(), null, null));
    }


    /**
     * 사람이 보낸 값을 받은 요청이 잠금을 쥐고 판단하거나 넣는 동안 잠금 없이 읽은 카드다. 판단 중이라 웹이 1초마다 다시 읽고, 넣던 값은 웹이 그대로 둔다.
     * 그 요청이 아니거나 사이트를 아직 모르면 빈 값이다.
     */
    static Optional<LoginCardState> submitting(LoginEntry entry) {
        if (!entry.submitting || entry.ended || entry.site == null) {
            return Optional.empty();
        }
        return Optional.of(new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.JUDGING, List.of(), null, null));
    }


    static LoginCardState state(LoginEntry entry, LoginForm form) {
        return state(entry, form, null);
    }


    /**
     * 이번에 읽은 승인 화면({@code approval})을 넣은 카드 상태다. 안내 글은 이 응답에만 나간다. 간편 로그인의 계정 로그인 탭이 있으면 원격 화면으로 열
     * 탭은 그 탭이고, 계정 사이트를 {@code provider} 로 더한다. 계정 단계가 끝나 원래 사이트로 돌아왔으면 그 사이트 탭을 열고 {@code provider} 는 없다.
     */
    static LoginCardState state(LoginEntry entry, LoginForm form, LoginApproval approval) {
        LoginStep step = entry.finished ? LoginStep.DONE : entry.step;
        List<String> fields = form == null ? List.of() : form.cardFields(step, !entry.submittedInFlow());
        String tab = entry.tab == null || entry.finished ? null : entry.judgedTab().tab();
        return new LoginCardState(entry.site, LoginSites.name(entry.site), step, fields, entry.notice, tab, entry.finished ? null : approval, List.of(),
            provider(entry), null);
    }


    /** 카드에 보일 간편 로그인의 계정 사이트다. 원래 사이트로 돌아온 뒤의 카드는 원래 사이트의 남은 단계라 계정 사이트 머리줄을 달지 않는다. 없으면 null 이다. */
    private static LoginCardState.Provider provider(LoginEntry entry) {
        ProviderStage stage = entry.provider;
        return stage == null || entry.finished ? null : stage.shown(entry.site);
    }


    /** 지금 카드가 값을 받는다고 보이는 사이트(등록 도메인)다. 간편 로그인의 계정 화면이면 계정 사이트, 아니면 로그인 탭의 사이트다. */
    static String shownSite(LoginEntry entry) {
        LoginCardState.Provider provider = provider(entry);
        return provider == null ? entry.site : provider.site();
    }


    /**
     * 값을 받은 카드가 보이던 사이트가 지금 카드의 사이트와 다른가. 등록 도메인끼리 비교하므로 같은 사이트의 하위 도메인으로 옮겨 간 것은 다르지 않다. 로그인 탭을
     * 연 뒤에 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    static boolean elsewhere(LoginEntry entry, String shown) {
        return !LoginSites.key(shownSite(entry)).equals(LoginSites.key(shown));
    }


    /**
     * 사람이 원격 화면에서 "다 했어요" 를 누른 뒤 저장할지, 다시 넣어 달라고 할지, 저장 없이 끝낼지를 정한다({@link BrowserLogins#done} 의 나머지,
     * 설계 「PR2 저장」 의 원격 화면 예외). 진행 기록의 잠금을 쥔 쪽이 부른다. 사이트 자체 로그인은 판단이 끝이라고 본 뒤에만 부른다. 끝이고 받은 값이 있으면
     * 저장하고, 값이 없고 저장할 수 있으면 다시 넣는 칸을 보이며, 그 밖에는 저장 없이 끝낸다. 간편 로그인은 계정 단계가 원래 사이트로 돌아와 그 화면의
     * 판단이 끝을 봤을 때만 끝이다.
     *
     * @param judged 로그인 탭을 다시 판정한 것. 간편 로그인 팝업이 스스로 닫혔으면 사이트로 돌아온 화면이다
     * @param finish 로그인을 마치고 저장하는 일
     * @throws ApiException 탭을 판정하지 못했으면 {@code INTERNAL_ERROR}, 간편 로그인이 아직 사이트로 돌아오지 않았으면 {@code BROWSER_LOGIN_BUSY}
     */
    LoginCardState screenDone(LoginEntry entry, Judged judged, Consumer<LoginEntry> finish) {
        // 사이트 자체 로그인과 원래 사이트로 돌아온 간편 로그인은 그 화면의 판단이 끝을 본 뒤에만 여기 온다. 돌아오지 않은 간편 로그인은 이번 판정이 돌아온
        // 화면의 판단으로 끝을 봤는지로 본다
        boolean ended = entry.provider == null || entry.provider.sameSite || entry.provider.returned != null || judged.step() == LoginStep.DONE;
        if (judged.form() == null && !ended) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "login tab could not be judged");
        }
        if (entry.provider != null && !entry.provider.sameSite && !ended) {
            // 간편 로그인은 계정 단계가 끝나고 원래 사이트로 돌아와 그 화면의 판단이 끝을 봐야 끝이다. 받은 값과 팝업을 그대로 두고 다시 누르게 한다
            throw BrowserLogins.busy();
        }
        entry.settleCaptured();
        entry.dropDoubted();
        ReceivedLogin got = entry.takeCaptured();
        // 새 비밀번호 화면(비밀번호 바꾸기, 가입)으로 끝났으면 카드 입력처럼 저장하지 않고 다시 묻지도 않는다
        LoginForm form = judged.form();
        entry.newPassword |= form != null && form.newPassword();
        // 간편 로그인이 아직 사이트로 돌아오지 않았으면 끝이 아니다
        boolean login = !ended;
        if (entry.newPassword) {
            Optional.ofNullable(got).ifPresent(ReceivedLogin::wipe);
            return unsaved(entry);
        }
        if (got != null && !login) {
            holdCaptured(entry, got);
            finish.accept(entry);
            return state(entry, null);
        }
        Optional.ofNullable(got).ifPresent(ReceivedLogin::wipe);
        if (!login && entry.provider != null && entry.provider.viaAccount()) {
            // 원래 사이트 화면의 판단이 간편 로그인의 끝을 봤다. 받은 값이 없어도 방식을 기억하고, 카드로 넣은 계정 값이 있으면 그 값을 저장한다
            finish.accept(entry);
            return state(entry, null);
        }
        if (!login && entry.step == LoginStep.HUMAN && entry.hasPassword()) {
            // 카드로 넣어 휴대폰 승인을 기다리던 로그인을 화면으로 마쳤다. 「로그인을 마쳤어요」 처럼 카드로 넣은 값을 저장한다
            finish.accept(entry);
            return state(entry, null);
        }
        if (!login && entry.provider == null && entry.holdsCredentials(entry.valuesSite())) {
            // "판단 전" 기본 칸 카드로 받은 값이 있다. 원격 화면으로 마친 로그인은 그 값으로 저장한다(in-chat-login 설계 「PR10 저장한 로그인 먼저」)
            entry.useHeld(entry.valuesSite());
            finish.accept(entry);
            return state(entry, null);
        }
        if (!login && entry.savedValuesSite != null) {
            // 서버가 넣은 저장값을 사이트가 받아들였고 나머지를 화면으로 마쳤다. 저장한 값을 그대로 두고 다시 묻지 않는다
            finish.accept(entry);
            return state(entry, null);
        }
        // 카드가 넣을 칸을 찾지 못한 화면(보안 키패드)은 저장할 값이 처음부터 없다. 2차 비밀번호만 보았으면 다시 물을 때 그 비밀번호를 넣기 쉽다. 사용자가 저장을 끈
        // 사이트는 값을 받아도 저장하지 않는다. 모두 다시 넣어 달라고 하지 않는다
        if (login || entry.screenWithoutFields || entry.onlySecondPassword || !savedLogins.savesFor(entry.userId, entry.workingSite())) {
            return unsaved(entry);
        }
        entry.reenter = true;
        return reenter(entry);
    }
}
