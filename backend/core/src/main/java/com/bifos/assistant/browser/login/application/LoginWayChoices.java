package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.JudgedWays;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 판단이 고른 로그인 방법으로 방법 고르기 카드와 앱에 옮길 코드, QR 카드를 만들고, 카드에서 고른 로그인 방법, "다른 방법", "새 코드 받기" 를 처리한다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 고른 방법이 이미
 * 화면에 있으면 누르지 않고 카드만 바꾸고, 탭을 눌러야 나오면 Control Plane 이 연 로그인 탭에서 판단이 고른 요소를 누른다. 비서가 보던 멈춘 탭의 요소는 누르지
 * 않는다. 카드를 접지 않는다. 무엇이 방법이고 코드인지는 판단이 정하고, 여기서는 번호가 지금 화면의 요소인지와 보여도 되는 화면인지만 본다. 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class LoginWayChoices {

    /** "다른 방법", "새 코드 받기", "앱에서 승인했어요" 의 번호다. 방법의 번호처럼 {@code method} 입구로 온다. */
    static final String BACK = Sha256.hex16("way\nback");
    static final String REFRESH = Sha256.hex16("way\nrefresh");
    static final String CONFIRM = Sha256.hex16("way\nconfirm");
    /** 카드에 보일 코드의 글자 수 상한이다. 넘으면 코드가 아니라 문장이라 보이지 않는다. */
    private static final int MAX_CODE = 40;
    /** 코드가 바뀔 때마다 남은 시간을 다시 판단하는 횟수의 상한이다. 카드를 오래 열어 두어도 판단이 끝없이 늘지 않게 한다. */
    private static final int MAX_ROTATIONS = 5;
    private static final Set<JudgeStage> STAGES = Set.of(JudgeStage.CREDENTIALS, JudgeStage.APPROVAL, JudgeStage.HUMAN);
    /** 새 코드 받기 사이의 최소 간격이다. 두 번 누른 것으로 방금 받은 코드를 무효로 만들지 않는다. */
    static final Duration REFRESH_GAP = Duration.ofSeconds(3);

    private final BrowserLogins logins;
    private final BrowserLoginDriver driver;
    private final LoginScreens elements;
    private final LoginJudging judging;
    private final LoginCards cards;
    private final ProviderSteps steps;
    private final Clock clock;


    /** 방법, "다른 방법", "새 코드 받기", "앱에서 승인했어요" 의 번호면 처리한 카드다. 그 밖의 번호면 아무것도 하지 않고 빈 값이다. */
    Optional<LoginCardState> choose(LoginEntry entry, String stuckTab, String choiceId) {
        boolean back = BACK.equals(choiceId);
        boolean refresh = REFRESH.equals(choiceId);
        boolean confirm = CONFIRM.equals(choiceId);
        Optional<WayKind> kind = kind(choiceId);
        if (!back && !refresh && !confirm && kind.isEmpty()) {
            return Optional.empty();
        }
        entry.recordHumanActivity(clock.instant());
        entry.unfilled = false;
        entry.unpressed = null;
        entry.refusedReason = null;
        entry.notDone = false;
        entry.unanswered = false;
        if (entry.card != null) {
            // 사람이 방법을 골랐다. 판단 전 기본 칸 카드로 돌아가지 않는다
            cards.takeUnjudged(entry.card, entry.browserKey);
        }
        int before = entry.presses;
        LoginCardState card = back ? back(entry, stuckTab) : refresh ? refresh(entry, stuckTab)
            : confirm ? confirm(entry, stuckTab) : pick(entry, stuckTab, kind.orElseThrow());
        log.info("card login way site={} choice={} step={}", entry.site, back ? "back" : refresh ? "refresh" : confirm ? "confirm" : kind.get().wire(),
            card.step());
        return Optional.of(logins.collapse(entry, before, null, card));
    }


    private LoginCardState pick(LoginEntry entry, String stuckTab, WayKind kind) {
        if (entry.ways.opened == kind) {
            return logins.current(entry, stuckTab);
        }
        dropNarrow(entry);
        entry.ways.choose(kind);
        JudgeSlot.Result shown = entry.shown;
        if (entry.provider != null || entry.progress.submitted().isPresent()) {
            // 다른 방법으로 이미 시작했다. 첫 로그인 화면으로 돌아가 고른 방법을 찾는다
            return restart(entry) ? reveal(entry, stuckTab, kind, null) : logins.current(entry, stuckTab);
        }
        if (shown != null && shown.judgment() != null && visible(shown.judgment(), kind)) {
            return logins.current(entry, stuckTab);
        }
        return reveal(entry, stuckTab, kind, shown);
    }


    /**
     * 고른 방법이 나오게 로그인 탭의 요소를 누른다. 로그인 탭이 없으면 새로 연다. 새 탭의 화면이 앞서 판단한 화면과 내용이 같으면 그 판단의 번호를 그대로 써
     * 판단 한 번을 아끼고, 다르면 새로 판단한다.
     */
    private LoginCardState reveal(LoginEntry entry, String stuckTab, WayKind kind, JudgeSlot.Result shown) {
        if (entry.tab == null && !cards.openTab(entry, entry.browserKey, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            entry.unpressed = name(entry, shown, option(shown, kind), kind);
            entry.ways.back();
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab).withUnpressed(entry.unpressed);
        }
        LoginTab tab = entry.tab;
        Optional<LoginScreenDigest> read = elements.digest(entry.browserKey, tab.tab()).map(entry::withDialog);
        boolean same = shown != null && shown.judgment() != null && read.filter(now -> now.contentPrint().equals(shown.digest().contentPrint())).isPresent();
        JudgeSlot.Result seen = same ? shown : read.flatMap(now -> judging.nowOn(entry, tab.tab())).orElse(null);
        LoginJudgment judgment = seen == null ? null : seen.judgment();
        if (judgment == null || !judgment.login() || visible(judgment, kind)) {
            return logins.current(entry, stuckTab);
        }
        LoginScreenDigest screen = same ? read.get() : seen.digest();
        JudgedWays.Option option = option(seen, kind);
        Optional<LoginScreenDigest.Element> opener = Optional.ofNullable(option).flatMap(found -> opener(found, screen));
        if (opener.isEmpty() || !press(entry, tab, screen, opener.get())) {
            entry.unpressed = name(entry, seen, option, kind);
            entry.ways.back();
        } else if (kind.onPhone()) {
            entry.ways.opened = kind;
        }
        return logins.current(entry, stuckTab);
    }


    private static JudgedWays.Option option(JudgeSlot.Result result, WayKind kind) {
        return result == null || result.judgment() == null ? null : result.judgment().ways().option(kind).orElse(null);
    }


    /** 그 요소를 누르고 화면이 자리 잡기를 기다린다. 눌리지 않았거나 눌렸는지 모르면 거짓이다. */
    private boolean press(LoginEntry entry, LoginTab tab, LoginScreenDigest screen, LoginScreenDigest.Element element) {
        logins.pressing(entry);
        PressOutcome outcome = screen.docOf(element).map(doc -> elements.attempt(entry.browserKey, tab, doc, element)).orElse(PressOutcome.NOT_SENT);
        if (outcome != PressOutcome.PRESSED) {
            log.info("card login way press skipped site={} outcome={}", entry.site, outcome);
            return false;
        }
        entry.progress = driver.settle(entry.browserKey, tab, entry.progress).progress();
        return true;
    }


    /** 새 코드를 받는다. 판단이 고른 단추가 있으면 누르고, 없으면 로그인 탭을 다시 열어 보이던 방법을 다시 찾는다. */
    private LoginCardState refresh(LoginEntry entry, String stuckTab) {
        Instant now = clock.instant();
        LoginEntry.WayStage stage = entry.ways;
        if (stage.refreshedAt != null && stage.refreshedAt.plus(REFRESH_GAP).isAfter(now)) {
            return logins.current(entry, stuckTab);
        }
        stage.refreshedAt = now;
        stage.renew();
        WayKind kind = stage.onPhone != null ? stage.onPhone : stage.chosen != null ? stage.chosen : WayKind.CODE;
        JudgeSlot.Result shown = entry.shown;
        entry.forgetApproval();
        if (entry.tab == null) {
            if (!cards.openTab(entry, entry.browserKey, stuckTab)) {
                return reveal(entry, stuckTab, kind, shown);
            }
            // 새로 연 로그인 탭에도 시간이 지난 코드가 그대로일 수 있다. 그 화면의 단추를 다시 찾아 누른다
            shown = judging.nowOn(entry, entry.tab.tab()).orElse(null);
        }
        Optional<LoginScreenDigest.Element> button = shown == null || shown.judgment() == null ? Optional.empty()
            : refresher(shown.judgment(), shown.digest());
        if (button.isPresent() && press(entry, entry.tab, shown.digest(), button.get())) {
            return logins.current(entry, stuckTab);
        }
        return restart(entry) ? reveal(entry, stuckTab, kind, null) : logins.current(entry, stuckTab);
    }


    /**
     * 사람이 앱에서 승인했다고 알렸다. 코드를 보인 그 탭에서 판단이 고른 확인 단추를 누르고 바뀐 화면의 카드를 준다. 사이트가 아직 승인되지 않았다고 하면 코드와
     * 단추가 그대로 남아 다시 누를 수 있다.
     */
    private LoginCardState confirm(LoginEntry entry, String stuckTab) {
        JudgeSlot.Result shown = entry.shown;
        String tab = entry.shownTab;
        Optional<LoginScreenDigest.Element> button = tab == null || shown == null ? Optional.empty() : confirmer(entry, shown);
        if (button.isEmpty()) {
            return logins.current(entry, stuckTab);
        }
        logins.pressing(entry);
        if (judging.confirm(entry, tab, shown) == PressOutcome.NOT_SENT) {
            entry.unpressed = LoginScreenDigest.siteMessage(button.get().label(), LoginJudging.held(entry)).orElse("확인");
        }
        return logins.current(entry, stuckTab);
    }


    /** 화면이 앱 승인이 끝났다고 알려 서버가 확인 단추를 스스로 눌러도 되는가. 같은 문서에서 이미 눌렀거나 사람이 브라우저나 원격 화면을 쥔 동안이면 거짓이다. */
    static boolean ready(LoginEntry entry, String tab, JudgeSlot.Result result) {
        JudgedWays.Confirm confirm = result.judgment().ways().confirm();
        return confirm != null && confirm.ready() && !entry.screenHeld && !entry.taken.getAsBoolean() && confirmer(entry, result).isPresent()
            && !entry.confirmed.contains(LoginJudging.confirmKey(tab, result));
    }


    /**
     * 앱에서 마친 뒤 눌러도 되는 확인 단추다. 그 사이트의 로그인 화면에서 값을 내기 전이고, 코드를 보여도 되는 화면이며, 동의를 묻는 화면이나 동의 글이 든 단추가 아닐
     * 때만이다. 이 카드가 코드나 QR 을 보인 적이 있고 화면이 그 사이트여야 한다. 결제 승인 화면의 단추를 판단이 잘못 골라도 눌리지 않게 하려는 것이다. 아니면 빈 값이다.
     */
    static Optional<LoginScreenDigest.Element> confirmer(LoginEntry entry, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        if (judgment == null || judgment.ways().confirm() == null || !judgment.login() || !STAGES.contains(judgment.stage()) || judgment.consent() != null
            || entry.provider != null || entry.progress.submitted().isPresent() || !showable(judgment, digest)
            || entry.ways.onPhone == null || entry.ways.host == null || !LoginSites.belongs(digest.host(), confirmSite(entry))) {
            return Optional.empty();
        }
        return digest.element(judgment.ways().confirm().n())
            .filter(element -> openable(element, digest) && !LoginJudging.mentionsConsent(digest, element, false));
    }


    /** 확인을 눌러도 되는 사이트다. 로그인 탭이 없어 카드의 사이트가 비었으면 이 카드가 코드나 QR 을 보인 화면의 사이트다. 모르면 빈 글이라 누르지 않는다. */
    private static String confirmSite(LoginEntry entry) {
        return entry.site.isEmpty() ? LoginSites.site(entry.ways.host).orElse("") : entry.site;
    }


    /** 방법 목록으로 돌아간다. 지금 화면에 목록이 있으면 카드만 바꾸고, 다른 방법으로 넘어간 뒤면 로그인 탭을 처음 주소로 다시 연다. */
    private LoginCardState back(LoginEntry entry, String stuckTab) {
        boolean here = entry.provider == null && entry.progress.submitted().isEmpty() && (entry.ways.opened != null || asks(entry));
        dropNarrow(entry);
        entry.ways.back();
        entry.methodMissing = true;
        entry.forgetApproval();
        if (!here && entry.tab != null) {
            restart(entry);
        }
        return logins.current(entry, stuckTab);
    }


    /**
     * 코드나 QR 을 카드에 보인 뒤 화면이 바뀌었으면 그 방법만 묻게 한다. 승인한 뒤의 화면에서 방법 목록까지 다시 물으면 판단이 제한 시간을 넘겨 끝을 알아채지 못한다.
     *
     * @return 이번에 묻는 범위를 좁혔으면 참
     */
    static boolean narrow(LoginEntry entry) {
        LoginEntry.WayStage stage = entry.ways;
        if (stage.onPhone == null || stage.opened != null || stage.narrowed || entry.provider != null || entry.progress.submitted().isPresent()) {
            return false;
        }
        stage.narrowed = true;
        stage.opened = stage.onPhone;
        return true;
    }


    /** 고른 방법만 본 판단에는 방법 목록이 없다. 다른 방법을 찾는 동안 쓰지 않게 버린다. */
    private static void dropNarrow(LoginEntry entry) {
        if (entry.ways.opened != null) {
            entry.shown = null;
        }
    }


    /** 로그인 탭을 처음 주소로 다시 열고 앞 방법의 진행과 받은 값을 지운다. 열지 못하면 거짓이다. */
    private boolean restart(LoginEntry entry) {
        logins.pressing(entry);
        entry.ways.opened = null;
        entry.forgetApproval();
        entry.forgetValues();
        if (entry.provider != null) {
            boolean left = steps.leave(entry);
            if (!left && entry.provider.unanswered) {
                ProviderSteps.watchLoginTab(entry);
                entry.unanswered = true;
            }
            return left;
        }
        TabReopen reopened = driver.reopen(entry.browserKey, entry.tab);
        if (reopened != TabReopen.OPENED) {
            // 사이트가 응답하지 않으면 남아 있는 옛 화면 대신 응답 없음 안내와 "다시 해 보기" 를 보인다
            entry.unanswered = reopened == TabReopen.NO_RESPONSE;
            log.info("card login way restart failed site={}", entry.site);
            return false;
        }
        entry.startedOver();
        entry.progress = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        // 입구로 들어온 카드면 처음 주소는 로그인 단추만 있는 화면이다. 방법이 있는 화면까지 다시 들어간다
        LoginEntrance.reenter(entry, judging, driver);
        return true;
    }


    /** 그 번호의 방법이다. 간편 로그인은 단추마다 번호가 달라 여기서 찾지 않는다. */
    static Optional<WayKind> kind(String id) {
        return Stream.of(WayKind.ID, WayKind.CODE, WayKind.QR).filter(kind -> LoginWays.choiceId(kind).equals(id)).findFirst();
    }


    /** 그 방법의 칸이나 코드, 그림이 판단한 화면에 이미 나와 있는가. */
    static boolean visible(LoginJudgment judgment, WayKind kind) {
        return kind == WayKind.ID ? judgment.username() != null || judgment.password() != null : judgment.ways().shows(kind);
    }


    /** 카드에 보인 판단에 사람이 고를 방법이 둘 이상인가. */
    static boolean asks(LoginEntry entry) {
        return entry.shown != null && entry.shown.judgment() != null && entry.shown.judgment().login() && asks(usable(entry, entry.shown));
    }


    private static boolean asks(List<JudgedWays.Option> options) {
        return new JudgedWays(options, null, List.of(), null, null, null).asks();
    }


    /**
     * 방법을 고르거나 앱에 옮길 것이 있는 화면의 카드다. 값을 낸 뒤나 간편 로그인을 따라가는 중이거나, 방법이 하나뿐이고 앱 방법이 아니면 빈 값이고 지금의 단계
     * 카드를 쓴다. 아이디와 비밀번호를 고른 화면이면 빈 값이고 {@link LoginEntry.WayStage#fields} 가 참이다.
     */
    static Optional<LoginCardState> card(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState, LoginScreens elements,
        LoginCards cards, Instant now) {
        LoginEntry.WayStage stage = entry.ways;
        stage.fields = false;
        LoginJudgment judgment = result.judgment();
        if (!judgment.login() || !STAGES.contains(judgment.stage()) || entry.provider != null || entry.progress.submitted().isPresent()) {
            return Optional.empty();
        }
        if (stage.opened != null && !visible(judgment, stage.opened)) {
            // 연 자리에 고른 방법이 없다. 방법 목록까지 다시 판단한다
            stage.opened = null;
            return Optional.of(LoginJudging.judgingState(formState));
        }
        List<JudgedWays.Option> options = usable(entry, result);
        boolean asks = asks(options);
        boolean single = !asks && options.size() == 1 && options.getFirst().kind().onPhone();
        if (!asks && !single) {
            return Optional.empty();
        }
        stage.seen |= asks;
        LoginMethod remembered = stage.asked ? null : cards.rememberedWay(entry.userId, formState.site()).orElse(null);
        WayKind kind = single ? options.getFirst().kind() : picked(stage, judgment, options, remembered);
        if (kind == WayKind.PROVIDER) {
            // 기억한 간편 로그인이다. 웹이 한 번 고르는 지금의 기억한 방식 카드로 간다
            return Optional.empty();
        }
        if (kind != null && visible(judgment, kind)) {
            if (kind == WayKind.ID) {
                stage.fields = true;
                stage.onPhone = null;
                return Optional.empty();
            }
            Optional<LoginCardState> shown = onPhone(entry, tab, result, formState, elements, kind, now);
            if (shown.isPresent()) {
                stage.retried = false;
                return shown;
            }
        }
        if (kind != null && stage.live != null && !entry.judges.limited() && !stage.live.fingerprint().equals(result.digest().fingerprint())) {
            // 판단한 뒤 화면이 바뀌어 글의 자리가 달라졌다. 방법이 없는 것이 아니므로 고른 것을 버리지 않고 새 화면의 판단을 기다린다
            return Optional.of(LoginJudging.judgingState(formState));
        }
        if (kind != null && (stage.chosen == kind || visible(judgment, kind))) {
            // 고른 방법이 화면에 없거나 코드와 그림을 꺼내지 못했다. 한 번만 다시 판단하고, 그래도 없으면 목록에 안내를 단다
            if (!stage.retried) {
                stage.retried = true;
                entry.judges.forget(LoginJudging.printOf(entry, result.digest()));
                return Optional.of(LoginJudging.judgingState(formState));
            }
            entry.unpressed = name(entry, result, options.stream().filter(option -> option.kind() == kind).findFirst().orElse(null), kind);
            stage.back();
        }
        return Optional.of(method(entry, result, formState, options, remembered));
    }


    /** 사람이 고른 방법이 먼저이고, 없으면 기억한 방법이다. 기억한 방법이 지금 화면에 나와 있지 않으면 고르지 않고 목록의 맨 앞에 둔다. */
    private static WayKind picked(LoginEntry.WayStage stage, LoginJudgment judgment, List<JudgedWays.Option> options, LoginMethod remembered) {
        if (stage.chosen != null || remembered == null) {
            return stage.chosen;
        }
        WayKind kind = remembered.wayKind();
        boolean ready = options.stream().anyMatch(option -> matches(option, remembered)) && (kind == WayKind.PROVIDER || visible(judgment, kind));
        return ready ? kind : null;
    }


    private static boolean matches(JudgedWays.Option option, LoginMethod remembered) {
        return option.kind() == remembered.wayKind() && (option.kind() != WayKind.PROVIDER || Objects.equals(option.site(), remembered.providerSite()));
    }


    /** 카드에 올릴 수 있는 방법이다. 지금 누를 수 없는 것과, 보여서는 안 되는 화면의 코드와 QR 을 뺀다. */
    private static List<JudgedWays.Option> usable(LoginEntry entry, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        boolean showable = showable(judgment, digest);
        return judgment.ways().options().stream().filter(option -> showable || !option.kind().onPhone())
            .filter(option -> option.kind() == WayKind.PROVIDER ? provider(entry, result, option).isPresent()
                : visible(judgment, option.kind()) || opener(option, digest).isPresent())
            .toList();
    }


    /** 코드와 QR 을 카드에 보여도 되는 화면인가. 암호화한 연결이 아니거나 결제, 탈퇴 단추가 있는 화면이면 거짓이다. */
    static boolean showable(LoginJudgment judgment, LoginScreenDigest digest) {
        return digest.https()
            && judgment.buttons().stream().noneMatch(button -> button.use() == ButtonUse.PAYMENT || button.use() == ButtonUse.WITHDRAW);
    }


    /** 그 방법을 여는 탭이나 단추다. 다른 호스트로 가는 링크나 지금 눌리지 않는 요소면 빈 값이다. */
    static Optional<LoginScreenDigest.Element> opener(JudgedWays.Option option, LoginScreenDigest digest) {
        return digest.element(option.press()).filter(element -> openable(element, digest));
    }


    /** 새 코드를 받는 단추다. 없거나 누를 수 없으면 빈 값이다. */
    static Optional<LoginScreenDigest.Element> refresher(LoginJudgment judgment, LoginScreenDigest digest) {
        return digest.element(judgment.ways().refresh()).filter(element -> showable(judgment, digest) && openable(element, digest));
    }


    private static boolean openable(LoginScreenDigest.Element element, LoginScreenDigest digest) {
        boolean link = element.link() && !element.href().isEmpty() && !element.href().equals(digest.hostOf(element));
        return !element.disabled() && !Boolean.FALSE.equals(element.pressable()) && digest.docOf(element).isPresent() && !link;
    }


    /** 그 방법의 간편 로그인 선택지다. 번호가 지금 카드의 선택지와 같아 고르기는 간편 로그인의 길이 맡는다. */
    private static Optional<LoginCardState.Choice> provider(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option) {
        return result.digest().element(option.press())
            .map(element -> entry.elementId("provider", entry.shownTab, result.digest().timeOrigin(), element.n(), element.label()))
            .flatMap(id -> LoginJudging.providers(entry, result).stream().filter(choice -> choice.id().equals(id)).findFirst());
    }


    private static LoginCardState method(LoginEntry entry, JudgeSlot.Result result, LoginCardState formState, List<JudgedWays.Option> options,
        LoginMethod remembered) {
        List<JudgedWays.Option> ordered = new ArrayList<>(options);
        if (remembered != null) {
            // 기억한 방법을 맨 앞에 둔다. 나머지는 판단이 정한 쉬운 차례 그대로다
            options.stream().filter(option -> matches(option, remembered)).findFirst().ifPresent(option -> {
                ordered.remove(option);
                ordered.addFirst(option);
            });
        }
        List<LoginWays.Option> shown = ordered.stream()
            .map(option -> option.kind() == WayKind.PROVIDER
                ? provider(entry, result, option).map(choice -> new LoginWays.Option(choice.id(), WayKind.PROVIDER, choice.label(), choice.site()))
                    .orElseThrow()
                : new LoginWays.Option(LoginWays.choiceId(option.kind()), option.kind(), name(entry, result, option), null))
            .toList();
        String why = ordered.getFirst().equals(result.judgment().ways().options().getFirst())
            ? LoginScreenDigest.siteMessage(result.judgment().ways().why(), LoginJudging.held(entry)).orElse(null) : null;
        return LoginJudging.step(entry, formState, LoginStep.METHOD, List.of(), null, null).withWays(new LoginWays(shown, why, null));
    }


    /** 화면의 글에서 온 방법 이름이다. 글이 없거나 쥔 값이 든 글이거나 이름으로 쓰기에 길면 null 이다. */
    private static String name(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option) {
        Optional<String> text = result.masked().text(option.text()).map(LoginScreenDigest.Text::text)
            .or(() -> result.masked().element(option.press()).map(LoginScreenDigest.Element::label));
        return text.filter(found -> !found.isBlank() && found.length() <= LoginMethod.MAX_TEXT)
            .flatMap(found -> LoginScreenDigest.shownText(found, LoginJudging.held(entry), LoginMethod.MAX_TEXT)).orElse(null);
    }


    /** 누르지 못했다는 안내에 쓸 이름이다. 화면에 이름이 없으면 종류의 이름이다. */
    static String name(LoginEntry entry, JudgeSlot.Result result, JudgedWays.Option option, WayKind kind) {
        String shown = result == null || option == null ? null : name(entry, result, option);
        if (shown != null) {
            return shown;
        }
        return switch (kind) {
            case ID -> "아이디로 로그인";
            case CODE -> "앱에 코드 넣기";
            case QR -> "QR 찍기";
            case PROVIDER -> "간편 로그인";
        };
    }


    /**
     * 앱에 옮길 코드나 QR 의 카드다. 단계와 끝을 알아채는 길은 휴대폰 승인 기다리기와 같다. QR 을 골랐어도 코드가 함께 있으면 둘 다 준다. 시간이 지난 화면이면
     * 코드와 그림 없이 시간 지남만 알린다. 꺼내지 못했으면 빈 값이다.
     */
    private static Optional<LoginCardState> onPhone(LoginEntry entry, String tab, JudgeSlot.Result result, LoginCardState formState,
        LoginScreens elements, WayKind kind, Instant now) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        Optional<String> code = code(entry, result);
        boolean rotated = rotated(entry, result, code);
        boolean expired = judgment.expired() && !rotated;
        Optional<String> qr = kind == WayKind.QR && !expired
            ? digest.element(judgment.ways().qr()).flatMap(element -> elements.capture(entry.browserKey, tab, digest.timeOrigin(), element))
            : Optional.empty();
        if (!expired && code.isEmpty() && qr.isEmpty()) {
            return Optional.empty();
        }
        entry.ways.onPhone = kind;
        if (!expired) {
            entry.ways.host = digest.host();
        }
        LoginApproval approval = new LoginApproval(entry.guide(result), rotated ? null : entry.remaining(result, now), expired, List.of(),
            expired ? null : code.orElse(null), qr.orElse(null), REFRESH,
            !expired && confirmer(entry, result).isPresent() ? CONFIRM : null);
        String title = result.masked().text(judgment.title()).map(LoginScreenDigest.Text::text)
            .flatMap(text -> LoginScreenDigest.siteMessage(text, LoginJudging.held(entry))).orElse(null);
        return Optional.of(LoginJudging.step(entry, formState, LoginStep.HUMAN, List.of(), null, approval)
            .withSite(LoginJudging.siteMessage(entry, result, judgment.message()), entry.savedMark()).withHumanTitle(title));
    }


    /**
     * 판단한 뒤 화면의 코드가 바뀌었는가. 바뀐 코드는 바로 보이고, 남은 시간은 옛 코드의 것이라 코드마다 한 번 다시 판단하게 한다. 화면의 시간 글을 서버가 읽지
     * 않으려는 것이다.
     */
    private static boolean rotated(LoginEntry entry, JudgeSlot.Result result, Optional<String> code) {
        LoginEntry.WayStage stage = entry.ways;
        if (code.isEmpty() || code.equals(code(result.judgment(), result.digest()))) {
            return false;
        }
        if (!code.get().equals(stage.rotated) && stage.rotations < MAX_ROTATIONS) {
            stage.rotated = code.get();
            stage.rotations++;
            entry.judges.again(LoginJudging.printOf(entry, result.digest()));
        }
        return true;
    }


    /**
     * 앱에 넣을 코드다. 카드를 읽을 때의 지금 화면에서 판단이 고른 번호의 글을 꺼낸다. 문서가 바뀌었거나 그 번호가 같은 자리의 글인지 알 수 없으면 옛 코드를
     * 보이지 않고 빈 값이다. 보여서는 안 되는 화면이어도 빈 값이다.
     */
    static Optional<String> code(LoginEntry entry, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest judged = result.digest();
        if (!showable(judgment, judged)) {
            return Optional.empty();
        }
        LoginScreenDigest live = entry.ways.live;
        if (live == null) {
            return code(judgment, judged);
        }
        boolean same = live.url().equals(judged.url()) && live.timeOrigin() == judged.timeOrigin() && samePlace(judgment.ways().code(), judged, live);
        return same ? code(judgment, live) : Optional.empty();
    }


    private static Optional<String> code(LoginJudgment judgment, LoginScreenDigest digest) {
        List<String> parts = judgment.ways().code().stream().map(digest::text).flatMap(Optional::stream).map(text -> text.text().strip()).toList();
        boolean spelled = parts.size() > 1 && parts.stream().allMatch(part -> part.length() == 1);
        String joined = String.join(spelled ? "" : " ", parts).strip();
        return joined.isEmpty() || joined.length() > MAX_CODE || parts.size() != judgment.ways().code().size() ? Optional.empty() : Optional.of(joined);
    }


    /** 코드 번호가 두 요약에서 같은 자리인가. 숫자만 바뀌었거나, 코드 말고 다른 글이 숫자를 빼면 모두 그대로일 때다. */
    private static boolean samePlace(List<Integer> code, LoginScreenDigest judged, LoginScreenDigest live) {
        boolean digitsOnly = code.stream().allMatch(n -> shape(judged, n).isPresent() && shape(judged, n).equals(shape(live, n)));
        return digitsOnly || others(code, judged).equals(others(code, live));
    }


    private static Optional<String> shape(LoginScreenDigest digest, Integer n) {
        return digest.text(n).map(LoginWayChoices::shape);
    }


    private static String shape(LoginScreenDigest.Text text) {
        return text.text().replaceAll("\\d", "");
    }


    private static String others(List<Integer> code, LoginScreenDigest digest) {
        return digest.texts().stream().map(text -> text.n() + "\n" + (code.contains(text.n()) ? "" : shape(text))).collect(Collectors.joining("\n"));
    }


    /** 방법이 둘 이상인 화면을 지난 흐름이면 "다른 방법" 을 더한 카드다. 목록을 보이는 중이거나 끝났거나 판단 중이면 그대로다. */
    static LoginCardState withBack(LoginEntry entry, LoginCardState card) {
        boolean none = card.step() == LoginStep.METHOD || card.step() == LoginStep.JUDGING || card.step() == LoginStep.WORKING
            || card.step() == LoginStep.DONE;
        return none || !entry.ways.seen || entry.finished ? card : card.withWays(new LoginWays(List.of(), null, BACK));
    }
}
