package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 끊긴 로그인을 저장한 방식으로 다시 한다(docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전 확인」, 「PR9 저장한 방식으로 바로 로그인」,
 * 스펙 REQ4, REQ5, REQ26).
 *
 * <p>값을 풀기 전에 설계 표의 순서(설정과 key, 사람 잠금과 진행 중인 카드, 시도 상한, 로그인 화면)로 확인하고, 멈춘 탭의 판단이 찾은 방식 가운데 저장한
 * 로그인이 있는 것을 {@link ReloginOrder} 의 차례로 해 본다. 사이트 자체 아이디는 카드와 같은 운전기로 Control Plane 이 새로 연 로그인 탭에 넣고, 간편
 * 로그인은 {@link ProviderRelogin} 이 그 제공자의 단추를 누른다. 틀림, 제공자의 막힘, 단추 없음이면 그 탭을 닫고 새 로그인 탭에서 다음 방식으로 가고,
 * 사람이 할 단계나 끝을 확인하지 못한 화면이면 멈춰 카드에 넘긴다. 결과에 따라 줄의 상태와 기록을 바꾸고 결과와 시도 목록만 돌려준다. 넘기기 닫기, 알림,
 * 대화의 알림 줄은 부르는 쪽({@code connector})이 한다. 트랜잭션 밖에서 부른다. 값과 주소를 로그에 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserRelogin {

    /** 최근 1시간에 실제로 시도할 수 있는 횟수다(스펙 DECISION9). */
    public static final int MAX_ATTEMPTS = 3;
    /** 다음 방식을 해 보는 저장값 시도의 까닭이다. 틀림과 사이트 거부다(설계 「PR11 자동 로그인의 거부」). */
    private static final Set<SavedLoginReason> NEXT_REASONS = Set.of(SavedLoginReason.WRONG_PASSWORD, SavedLoginReason.SITE_REJECTED);
    /** 같은 실행의 시도와 줄 없는 사이트의 시도를 기억하는 시간이다. 시도 상한의 창과 같다. */
    private static final Duration ORIGIN_MEMORY = Duration.ofHours(1);

    private final SavedLogins savedLogins;
    private final BrowserLoginDriver driver;
    private final BrowserOwnership owners;
    private final BrowserLoginHold loginHold;
    private final ReloginGate gate;
    private final BrowserLogins logins;
    private final SavedLoginFill fill;
    private final ProviderRelogin providers;
    private final Clock clock;
    /** 다시 로그인을 시도한 사용자, 사이트, 실행과 그 시각이다. 같은 실행의 두 번째 로그인 화면은 시도하지 않는다(설계 「PR3 꺼내기 전 확인」 의 4). */
    private final Map<String, Instant> origins = new ConcurrentHashMap<>();
    /** 저장 줄이 없는 사이트의 시도 시각이다. 그 사이트에도 1시간 3번 상한을 지킨다(설계 「PR9 저장한 방식으로 바로 로그인」). */
    private final Map<String, Deque<Instant>> unsavedTries = new ConcurrentHashMap<>();


    /** 다시 로그인을 해 볼 수 있는 사용자인가. 기능이 꺼졌거나 쓸 수 있는 저장한 로그인이 없으면 거짓이다. DB 만 본다. */
    public boolean possible(Long userId) {
        return savedLogins.anyReady(userId);
    }


    /**
     * 비서가 연 로그인 주소를 판단할 수 있는가(in-chat-login 설계 「PR10 저장한 로그인 먼저」, 스펙 REQ36). 저장한 로그인이 없어도 화면에 따라
     * 카드에 간편 로그인 선택지를 보인다. 저장 기능이나 그 사이트의 스위치를 껐으면 거짓이다. DB 만 본다. 던지지 않는다.
     */
    public boolean worthTrying(Long userId, String site) {
        try {
            if (!savedLogins.available()) {
                return false;
            }
            ReloginOrder.Row siteRow = siteRow(userId, site);
            return siteRow == null || siteRow.enabled();
        } catch (RuntimeException ex) {
            log.warn("saved login lookup failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /**
     * 그 사이트 줄에 저장값이나 기억한 방식이 있는가. 다른 사이트의 저장 줄만 있어 이 사이트에서 해 보지 못했으면 거짓이고, 부르는 쪽은 저장한 로그인이 없을 때처럼
     * 기본 칸 카드를 낸다(설계 「PR10 저장한 로그인 먼저」). DB 만 본다. 읽지 못하면 거짓이다.
     */
    public boolean siteSaved(Long userId, String site) {
        try {
            ReloginOrder.Row siteRow = siteRow(userId, site);
            return siteRow != null && (siteRow.valuesUsable() || siteRow.method() != null);
        } catch (RuntimeException ex) {
            log.warn("saved login lookup failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /**
     * 비서가 알린 로그인 주소를 연 탭으로 저장한 로그인을 해 본다(in-chat-login 설계 「PR10 저장한 로그인 먼저」 의 3). {@link #attempt} 와 같되, 첫 판단이
     * 로그인 화면이 아니라고 하면 실패로 기록하지 않는다. 쿠키로 이미 로그인된 화면이라 일마다 생기는 일이어서, 기록하면 「저장한 로그인」 목록이 실패로 찬다.
     * 그때 결과는 {@link SavedLoginReason#JUDGED_NOT_LOGIN} 이다. 던지지 않는다.
     */
    public Relogin attemptAtLoginUrl(BrowserKey browserKey, String tab, Long originExecutionId) {
        try {
            return attemptChecked(browserKey, tab, originExecutionId, true, true, false, true);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying cause={}", FailureCause.trace(ex));
            return Relogin.skipped("");
        }
    }


    /**
     * 그 탭의 로그인을 저장한 방식으로 다시 한다. 같은 사용자와 사이트의 시도가 돌고 있으면 새로 돌지 않고 그 결과를 기다린다. 결과의 {@code tab} 이
     * 있으면 부르는 쪽이 {@link BrowserLogins#adopt} 로 카드에 넘기거나 {@link #discard} 로 닫는다. 던지지 않는다.
     *
     * @param tab 넘기기가 남긴 탭. 부르는 쪽이 그 실행의 탭인지 이미 확인했다
     * @param originExecutionId 그 넘기기의 실행. 없으면 null 이다
     */
    public Relogin attempt(BrowserKey browserKey, String tab, Long originExecutionId) {
        return attempt(browserKey, tab, originExecutionId, true);
    }


    /**
     * {@link #attempt(BrowserKey, String, Long)} 와 같고, 판단 실행을 도는 실행의 자식으로 셀지 정한다. 승인 뒤 주문서 채우기처럼 실행 밖에서 부르면 거짓이다.
     *
     * @param inRun 플러그인 호출이나 MCP 호출처럼 그 실행이 도는 동안 부르는가
     */
    public Relogin attempt(BrowserKey browserKey, String tab, Long originExecutionId, boolean inRun) {
        try {
            return attemptChecked(browserKey, tab, originExecutionId, inRun, false, false, false);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying cause={}", FailureCause.trace(ex));
            return Relogin.skipped("");
        }
    }


    /** 비서가 현재 화면에서 로그인이 필요하다고 확인한 뒤 저장 로그인을 시도한다. */
    public Relogin attemptRequested(BrowserKey browserKey, String tab, Long originExecutionId) {
        try {
            return attemptChecked(browserKey, tab, originExecutionId, true, false, false, true);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying cause={}", FailureCause.trace(ex));
            return Relogin.skipped("");
        }
    }


    /**
     * 사람이 기다리지 않는 실행(아침 브리핑)이 그 탭의 로그인을 다시 한다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과 이어
     * 하기」). {@link #attempt} 와 같되, 그 사이트 줄의 가장 최근 다시 로그인이 사람이 할 단계(인증번호, 앱 승인)에서 멈췄으면 해 보지 않는다. 받을 사람이 없는
     * 인증 요청을 날마다 보내지 않으려는 것이다. 비서가 로그인이 필요하다고 본 뒤에만 부르므로 그 맥락으로 판단한다. 던지지 않는다.
     */
    public Relogin attemptUnattended(BrowserKey browserKey, String tab, Long originExecutionId) {
        try {
            return attemptChecked(browserKey, tab, originExecutionId, true, false, true, true);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying cause={}", FailureCause.trace(ex));
            return Relogin.skipped("");
        }
    }


    private Relogin attemptChecked(BrowserKey browserKey, String tab, Long originExecutionId, boolean inRun, boolean atLoginUrl, boolean unattended,
        boolean loginRequested) {
        // 사람이 가져갔을 때만 건너뛴다. 넘기기 카드의 사람 차지는 보지 않는다. 다시 로그인은 차례를 쥔 일만 부르고, 그동안 열린 카드는 그 일이 띄운 로그인
        // 카드뿐이다(승인한 주문서 채우기가 로그인 카드를 적은 뒤 저장 로그인으로 다시 해 본다). 다른 일의 카드가 열려 있으면 차례 줄이 차례를 주지 않는다
        if (!savedLogins.available() || owners.taken(browserKey.userId())) {
            return Relogin.skipped("");
        }
        Optional<LoginForm> read = driver.inspect(browserKey, tab);
        if (read.isEmpty()) {
            return Relogin.skipped("");
        }
        LoginForm form = read.get();
        String site = LoginSites.site(form.host()).orElse(form.host());
        ReloginOrder.Row siteRow = siteRow(browserKey.userId(), site);
        // 로그인 주소로 들어온 경우에는 직접 고를 제공자 단추가 있는지도 판단한다
        if ((siteRow != null && !siteRow.enabled()) || (!atLoginUrl && siteRow == null)) {
            return Relogin.skipped(site);
        }
        CompletableFuture<Relogin> mine = new CompletableFuture<>();
        Optional<CompletableFuture<Relogin>> seat = gate.seat(browserKey.userId(), site, mine, () -> !owners.taken(browserKey.userId()) && !loginHold.held(browserKey.userId()));
        if (seat.isEmpty()) {
            return Relogin.skipped(site);
        }
        if (seat.get() != mine) {
            return waitOther(seat.get(), site);
        }
        Relogin result = Relogin.skipped(site);
        try {
            // 자리를 잡기 전에 읽은 줄은 그사이 다른 실행의 시도로 바뀌었을 수 있다. 자리를 잡은 뒤 다시 읽어 상한과 상태를 판정한다(rule-68)
            result = unattended && savedLogins.lastNeededHuman(browserKey.userId(), site) ? Relogin.skipped(site)
                : seated(browserKey, tab, originExecutionId, inRun, form, site, atLoginUrl, loginRequested);
            return result;
        } finally {
            mine.complete(result);
            gate.leave(browserKey.userId(), site, mine);
        }
    }


    private Relogin seated(BrowserKey browserKey, String tab, Long origin, boolean inRun, LoginForm form, String site, boolean atLoginUrl, boolean loginRequested) {
        Instant now = clock.instant();
        origins.values().removeIf(at -> at.isBefore(now.minus(ORIGIN_MEMORY)));
        unsavedTries.values().forEach(times -> times.removeIf(at -> at.isBefore(now.minus(ORIGIN_MEMORY))));
        unsavedTries.values().removeIf(Deque::isEmpty);
        ReloginOrder.Row siteRow = siteRow(browserKey.userId(), site);
        if (siteRow != null && !siteRow.enabled()) {
            return Relogin.skipped(site);
        }
        String originKey = origin == null ? null : browserKey.userId() + ":" + site + ":" + origin;
        if ((originKey != null && origins.containsKey(originKey)) || siteAttempts(browserKey.userId(), site) >= MAX_ATTEMPTS) {
            savedLogins.record(browserKey.userId(), site, SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
            return Relogin.skipped(site);
        }
        boolean blockedSite = BrowserTabControl.nonPublicAddress(form.url());
        if (blockedSite || !form.https() || !LoginSites.belongs(form.host(), site)) {
            if (siteRow == null) {
                // 저장한 적 없는 사이트다. 꺼낼 사이트 값이 없으니 막은 꺼내기로 알리지 않고 카드로 간다
                return Relogin.skipped(site);
            }
            // 경계가 어긋났다. 모델 판단과 상관없이 막는다
            SavedLoginReason reason = SavedLoginReason.NOT_LOGIN_PAGE;
            savedLogins.record(browserKey.userId(), site, SavedLoginEvent.BLOCKED, reason);
            return Relogin.blocked(site, reason, !blockedSite);
        }
        LoginEntry base = new LoginEntry(browserKey, now);
        base.site = site;
        base.judgeOrigin = origin;
        base.originExecutionId = origin;
        base.child = inRun;
        base.loginRequested = atLoginUrl || loginRequested;
        // 방식 안의 단계 사이(아이디를 넣고 다음 화면을 보는 동안)에 사람이 가져가면 다음 입력과 제출을 멈춘다
        base.taken = () -> owners.taken(browserKey.userId());
        base.progress = driver.progress(browserKey, form.host(), Optional.empty(), 0, Set.of());
        LoginMethod known = siteRow == null ? null : siteRow.method();
        base.savedSiteLogin = siteRow != null && siteRow.valuesUsable() && known != null && known.kind() != LoginMethod.Kind.PROVIDER;
        if (known != null && known.kind() == LoginMethod.Kind.PROVIDER && known.userSelected()) {
            // 판단이 같은 제공자 단추를 찾고, 그 단추가 접혀 있으면 여는 탭을 고르게 그 글을 맥락으로 준다(설계 DECISION41)
            base.remembered = known.label();
        }
        Runnable started = () -> {
            if (originKey != null) {
                origins.put(originKey, now);
            }
            countAttempt(browserKey.userId(), site);
        };
        Relogin result;
        try {
            result = judgedWays(base, tab, form, siteRow, atLoginUrl, started);
        } catch (RuntimeException ex) {
            // 던져도 앞서 받은 저장하지 말라는 답과 사이트가 막았다는 판단은 카드가 이어받는다. 막힘을 잃으면 만료된 카드가 다시 열린다
            log.warn("relogin failed before trying cause={}", FailureCause.trace(ex));
            result = Relogin.skipped(base.siteBlocked.get() ? site : "");
        }
        result = result.withSaving(base.saving);
        return base.siteBlocked.get() ? result.withSiteBlocked() : result;
    }


    /** 멈춘 탭이 로그인 화면인지 판단하고, 맞으면 쓸 수 있는 방식을 차례로 해 본다. */
    private Relogin judgedWays(LoginEntry base, String tab, LoginForm form, ReloginOrder.Row siteRow, boolean atLoginUrl, Runnable started) {
        BrowserKey browserKey = base.browserKey;
        String site = base.site;
        LoginMethod known = siteRow == null ? null : siteRow.method();
        // 값을 풀기 전에 멈춘 탭이 로그인 화면인지 판단한다(설계 「PR8 다시 로그인과 기억한 방식」)
        Optional<JudgeSlot.Result> judged = fill.judgeNow(base, tab);
        if (judged.map(JudgeSlot.Result::judgment).filter(found -> SavedLoginFill.needsSiteButton(base, found)
            && !SavedLoginFill.opensSiteLogin(base, found)).isPresent() && !base.taken.getAsBoolean()) {
            Optional<JudgeSlot.Result> first = judged;
            judged = fill.retrySiteLogin(base, tab, Map.of("reason", "site_login_not_chosen")).or(() -> first);
        }
        LoginJudgment judgment = judged.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment == null) {
            return Relogin.skipped(site);
        }
        // 저장한 값이 없어 로그인 탭을 열지 않아도, 이 판단이 로그인 화면으로 본 문서의 공개 표시는 읽는다
        if (form.https() && LoginPages.readable(judgment)) {
            driver.noteJudgedScreen(browserKey, tab, site, form.host(), judgment);
        }
        // 방식마다 새로 여는 진행 기록이 멈춘 탭의 판단을 옮겨 쓰게 쥔다(설계 DECISION37)
        base.shown = judged.get();
        base.shownTab = tab;
        if (base.loginRequested && judgment.unopened()) {
            // 로그인됐다는 근거가 없는 공개 화면이고 누를 입구도 고르지 못했다. 이미 로그인된 화면으로 답하지 않는다
            return new Relogin(ReloginOutcome.NOT_OPENED, null, false, site, LoginStep.NOT_LOGIN, null, null);
        }
        if (!judgment.login()) {
            // 경계는 맞는데 판단만 로그인 화면이 아니라고 본다. 모델이 틀릴 때마다 보안 알림이 쌓이지 않게 알리지 않는다. 비서가 알린 로그인 주소에서는
            // 쿠키로 이미 로그인된 화면이 보통이라 기록하지 않는다(설계 「PR10 저장한 로그인 먼저」 의 3)
            if (!atLoginUrl) {
                savedLogins.record(browserKey.userId(), site, SavedLoginEvent.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN);
            }
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN, false, site, LoginStep.NOT_LOGIN, null, null);
        }
        if ((judgment.stage() != JudgeStage.CREDENTIALS && judgment.stage() != JudgeStage.WRONG) || judgment.captcha() != null) {
            // 인증번호, 승인, 보안문자처럼 사람이 풀어야 하는 로그인 화면이다. 아이디 칸과 함께 보안문자가 있어도 같다(스펙 REQ5). 꺼내지 않고 카드로 간다
            return Relogin.skipped(site);
        }
        List<LoginMethod.Option> buttons = LoginJudging.offered(base, judged.get()).stream().map(OfferedProvider::option).toList();
        List<LoginMethod.Option> remembered = buttons.stream().filter(button -> ReloginOrder.remembers(known, button)).toList();
        if (remembered.isEmpty() && base.remembered != null && judgment.flow() != null && judgment.flow().auto() != null
            && !LoginJudging.providerButton(judgment, judgment.flow().auto())) {
            // 기억한 단추가 접혀 있어 판단이 여는 탭을 골랐다. 새 로그인 탭에서 그 탭을 누른 뒤 같은 제공자의 단추를 찾는다(ProviderSteps.unfold)
            remembered = List.of(new LoginMethod.Option(known.name(), known.label(), known.providerSite()));
        }
        if (known != null && known.kind() == LoginMethod.Kind.PROVIDER && known.userSelected() && remembered.isEmpty()) {
            // 기억한 방식의 단추가 이 화면에 없다. 다른 방식이 있으면 그것으로 하고, 없으면 카드가 선택지를 보인다
            savedLogins.record(browserKey.userId(), site, SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        }
        List<String> providerSites = remembered.stream().map(LoginMethod.Option::site).filter(each -> each != null).toList();
        List<ReloginOrder.Way> ways = ReloginOrder.order(siteRow, base.saving.allowed(site) && (judgment.username() != null || judgment.password() != null
            || SavedLoginFill.opensSiteLogin(base, judgment)), remembered,
            savedLogins.rows(browserKey.userId(), providerSites), provider -> BrowserTabControl.nonPublicAddress("https://" + provider + "/"));
        if (ways.isEmpty()) {
            if (base.loginRequested && judgment.entrance()) {
                return new Relogin(ReloginOutcome.LOGIN_ENTRANCE, null, false, site, LoginStep.CREDENTIALS, null, null);
            }
            if (atLoginUrl && !buttons.isEmpty()) {
                return new Relogin(ReloginOutcome.PROVIDER_CHOICE, null, false, site, LoginStep.CREDENTIALS, null, null);
            }
            return Relogin.skipped(site);
        }
        return tryWays(base, tab, ways, started);
    }


    /**
     * 방식을 차례로 해 본다. 다음 방식으로 넘어가는 실패면 그 시도의 로그인 탭을 닫고 새 로그인 탭에서 다음 방식을 한다. 방식마다 시작 전에 사람이 쥐었는지와
     * 사이트 쪽 1시간 상한을 다시 본다. 사람이 그사이 브라우저를 쥐면 남은 방식을 하지 않는다. 마지막 시도의 결과에 모든 시도 목록을 담아 돌려준다.
     */
    private Relogin tryWays(LoginEntry base, String tab, List<ReloginOrder.Way> ways, Runnable started) {
        Long userId = base.userId;
        String site = base.site;
        List<ReloginTry> tries = new ArrayList<>();
        Relogin last = Relogin.skipped(site);
        for (ReloginOrder.Way way : ways) {
            if (!tries.isEmpty()) {
                // 앞 방식이 확실히 실패했다. 그 로그인 탭을 닫고 새 로그인 탭에서 다음 방식을 한다(설계 「PR9 저장한 방식으로 바로 로그인」)
                discard(base.browserKey, last);
                last = last.withoutTab();
            }
            if (owners.taken(userId)) {
                break;
            }
            if (siteAttempts(userId, site) >= MAX_ATTEMPTS) {
                savedLogins.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
                break;
            }
            Relogin one;
            try {
                one = way.siteValues() ? siteValues(copy(base), tab, started) : providers.attempt(copy(base), tab, way.provider(), started);
            } catch (ApiException ex) {
                if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                    throw ex;
                }
                // 방식 사이에 사람이 브라우저를 쥐었다. 남은 방식을 하지 않는다
                log.info("relogin stopped for a person site={}", site);
                break;
            }
            tries.addAll(one.tries());
            last = one;
            if (!one.next()) {
                break;
            }
        }
        return last.withTries(tries);
    }


    /** 멈춘 탭의 판단과 맥락을 그대로 쥔 새 진행 기록이다. 방식마다 판단 자리와 간편 로그인 진행이 새로 시작한다. */
    private LoginEntry copy(LoginEntry base) {
        LoginEntry entry = new LoginEntry(base.browserKey, clock.instant());
        entry.site = base.site;
        entry.judgeOrigin = base.judgeOrigin;
        entry.originExecutionId = base.originExecutionId;
        entry.child = base.child;
        entry.loginRequested = base.loginRequested;
        entry.taken = base.taken;
        entry.progress = base.progress;
        entry.remembered = base.remembered;
        entry.savedSiteLogin = base.savedSiteLogin;
        entry.siteBlocked = base.siteBlocked;
        entry.shown = base.shown;
        entry.shownTab = base.shownTab;
        // 방식마다 받은 답도 한 로그인의 답이다. 뒤 방식과 카드가 이어받게 같은 것을 쓴다
        entry.saving = base.saving;
        return entry;
    }


    /** 사이트 자체 아이디의 저장값으로 한 번 해 본다. 틀렸다는 화면이면 다음 방식이고, 그 밖의 끝나지 않은 결과는 멈춘다. */
    private Relogin siteValues(LoginEntry entry, String tab, Runnable started) {
        entry.attemptCounter = started;
        Relogin result = drive(entry, tab, entry.originExecutionId);
        if (entry.fillWithheld) {
            // 저장하지 않는 사이트라 넣다가 멈췄다. 시도나 실패로 세지 않고 카드로 간다
            return result;
        }
        entry.countAttempt();
        if (result.done()) {
            rememberSiteMethod(entry.userId, entry.site);
        }
        ReloginTry.Result kind = result.done() ? ReloginTry.Result.DONE
            : result.reason() != null && NEXT_REASONS.contains(result.reason()) ? ReloginTry.Result.NEXT : ReloginTry.Result.STOP;
        return result.tried(ReloginTry.siteValues(kind));
    }


    /** 새 로그인 탭을 열어 판단이 고른 칸에 저장한 값을 넣고 결과 표대로 기록한다. 카드가 이어받을 결과면 진행 기록을 맡긴다. */
    private Relogin drive(LoginEntry entry, String tab, Long origin) {
        Long userId = entry.userId;
        String site = entry.site;
        Optional<LoginTab> opened = driver.open(entry.browserKey, tab);
        if (opened.isEmpty()) {
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        entry.tab = opened.get();
        if (!LoginSites.belongs(entry.tab.loginHost(), site)) {
            // 새 로그인 탭이 그 사이트(등록 도메인) 밖으로 옮겨 갔다. 값을 풀지 않는다(설계 DECISION45)
            logins.discard(entry);
            record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return Relogin.blocked(site, SavedLoginReason.NOT_LOGIN_PAGE, true);
        }
        entry.progress = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        Judged last;
        try {
            last = fill.fillAll(entry, origin);
        } catch (RuntimeException ex) {
            log.warn("relogin fill failed site={} cause={}", site, FailureCause.trace(ex));
            logins.discard(entry);
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        entry.step = last.step();
        if (entry.submits == 0 && last.step() == LoginStep.NOT_LOGIN) {
            // 같은 주소로 새로 연 탭이 제출 전부터 로그인 화면이 아니다. 멈춘 탭이 로그인 전 옛 화면일 수 있다. 값을 풀지 않았으므로 실패로 기록하지 않고,
            // 로그인됐는지는 코드가 정하지 않는다. 에이전트 도구는 로그인 탭을 닫고 멈춘 탭을 새로 고쳐 모델이 화면으로 판단하게 하고, 그 밖의
            // 부르는 쪽은 지금처럼 카드가 로그인 탭을 이어받는다
            log.info("relogin found no login screen site={}", site);
            logins.park(entry);
            return new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, site, LoginStep.UNKNOWN, last.progress(), entry.tab);
        }
        if (entry.fillWithheld) {
            log.info("relogin withheld saved values site={}", site);
            logins.park(entry);
            return new Relogin(ReloginOutcome.SKIPPED, null, false, site, last.step(), last.progress(), entry.tab);
        }
        SavedLoginReason reason = fill.result(userId, site, last);
        if (last.step() == LoginStep.DONE) {
            logins.discard(entry);
            log.info("relogin finished site={}", site);
            return new Relogin(ReloginOutcome.DONE, null, false, site, LoginStep.DONE, last.progress(), null);
        }
        log.info("relogin needs a person site={} step={} reason={}", site, last.step(), reason.code());
        logins.park(entry);
        return new Relogin(ReloginOutcome.FAILED, reason, false, site, last.step(), last.progress(), entry.tab);
    }


    /**
     * 사이트 자체 아이디로 끝났는데 사이트 줄에 다른 방식(간편 로그인)을 기억하고 있으면 사이트 자체 아이디로 바꾼다. 다음 로그인이 실패한 제공자부터 하지 않게
     * 하고 「저장한 로그인」 목록에도 마지막으로 쓴 방식이 보이게 하려는 것이다. 바꾸지 못해도 로그인 결과는 그대로다.
     */
    private void rememberSiteMethod(Long userId, String site) {
        try {
            ReloginOrder.Row row = siteRow(userId, site);
            if (row != null && row.method() != null && row.method().kind() != LoginMethod.Kind.SITE) {
                savedLogins.setMethod(userId, site, "SITE");
            }
        } catch (RuntimeException ex) {
            log.warn("relogin site method record failed site={} cause={}", site, FailureCause.trace(ex));
        }
    }


    /** 그 사이트 줄의 요약이다. 줄이 없으면 null 이다. */
    private ReloginOrder.Row siteRow(Long userId, String site) {
        return savedLogins.rows(userId, List.of(site)).get(LoginSites.key(site));
    }


    /**
     * 그 사이트 쪽 최근 1시간의 시도 수다. 줄의 기록과, 줄이 없을 때 메모리의 표에 센 시도를 더한다. 줄 없이 시도하다 간편 로그인으로 끝나 줄이 생겨도 그
     * 앞 시도가 상한에서 빠지지 않는다.
     */
    private int siteAttempts(Long userId, String site) {
        ReloginOrder.Row row = siteRow(userId, site);
        Deque<Instant> times = unsavedTries.get(userId + ":" + site);
        Instant since = clock.instant().minus(ORIGIN_MEMORY);
        int unsaved = times == null ? 0 : (int)times.stream().filter(at -> at.isAfter(since)).count();
        return (row == null ? 0 : row.recentAttempts()) + unsaved;
    }


    /** 실제로 시도하기 직전에 사이트 쪽 시도를 센다. 줄이 있으면 줄에, 없으면 메모리의 표에 더한다. */
    private void countAttempt(Long userId, String site) {
        if (savedLogins.exists(userId, site)) {
            savedLogins.markAttempt(userId, site);
            return;
        }
        unsavedTries.computeIfAbsent(userId + ":" + site, key -> new ConcurrentLinkedDeque<>()).add(clock.instant());
    }


    /** 다른 부르는 쪽이 같은 사이트로 돌린 시도를 기다린다. 로그인 탭은 그쪽이 갖는다. */
    private static Relogin waitOther(CompletableFuture<Relogin> other, String site) {
        try {
            return other.join().withoutTab();
        } catch (CompletionException ex) {
            return Relogin.skipped(site);
        }
    }


    /** 다시 로그인한 뒤 멈춘 탭을 새로 고친다. 에이전트 도구가 같은 탭을 다시 읽기 전에 쓴다. 던지지 않는다. */
    public void reload(BrowserKey browserKey, String tab) {
        try {
            driver.reload(browserKey, tab);
        } catch (RuntimeException ex) {
            log.warn("relogin reload failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 카드가 이어받지 않는 결과의 로그인 탭을 칸을 비운 뒤 닫고 잠금을 놓는다. 던지지 않는다. */
    public void discard(BrowserKey browserKey, Relogin result) {
        if (result.tab() != null) {
            logins.dispose(browserKey, result.tab());
        }
    }


    private void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        fill.record(userId, site, kind, reason);
    }
}
