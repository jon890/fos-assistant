package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginProviderPressFailure;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.ProviderWatch;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 카드에서 고른 간편 로그인 단추를 누르고 판단 답으로 다음 칸을 고른다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」 와 「간편 로그인」).
 *
 * <p>누른 뒤 로그인 탭이 연 팝업과 새 탭({@code openerId})은 찾자마자 로그인 잠금의 지킬 탭에 넣는다. 화면이 바뀌면 판단할 탭(살아 있는 가장 새 탭)을
 * 판단하고, 넘어가는 중인지, 제공자 화면인지 원래 사이트 화면인지, 원래 사이트에 로그인됐는지는 판단 답이 정한다. 서버는 칸 수, 시간, 주소로 끝을 정하지
 * 않는다. 진행 기록의 잠금을 쥔 쪽이 트랜잭션 밖에서 부른다. 주소와 화면 글은 로그에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderSteps {

    private final BrowserTabControl tabs;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserLoginDriver driver;
    private final LoginScreens elements;
    private final SavedLoginFill fill;
    private final BrowserLoginLink service;
    private final LoginJudging judging;
    private final BrowserOwnership owners;
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;

    /** 고리가 누른 뒤 판단 답을 따라가는 상한은 기다림 상한의 이 배수다. 판단 한 번이 몇 초 걸려 화면 몇 개를 거치는 동안을 덮는다. */
    private static final int TRACK_LIMITS = 4;
    /** 접힌 간편 로그인 단추를 펼치려고 여는 탭을 누르는 횟수다. 누르지 못해 새로 판단한 때도 센다. */
    private static final int MAX_UNFOLDS = 2;


    /** 읽기 간격, 넘어가는 중인 화면을 다시 보는 간격, 판단이 넘어가는 중이라고 답할 때 기다리는 상한, 누른 뒤 화면이 바뀌기를 기다리는 상한이다. */
    private record Timing(Duration poll, Duration stable, Duration moving, Duration limit, LongSupplier now) {
        static final Timing DEFAULT = new Timing(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(15), Duration.ofSeconds(15),
            System::nanoTime);
    }


    /** 기다리는 시간을 바꾼다. 테스트가 쓴다. */
    void timing(Duration poll, Duration stable, Duration moving, Duration limit) {
        timing(poll, stable, moving, limit, System::nanoTime);
    }


    void timing(Duration poll, Duration stable, Duration moving, Duration limit, LongSupplier now) {
        this.timing = new Timing(poll, stable, moving, limit, now);
    }


    /**
     * 로그인 탭에서 고른 글의 단추 모양 요소가 하나뿐일 때 누르고 계정 로그인 탭을 따라간다. 그 단추가 접혀 있으면 여는 탭을 먼저 누른다({@link #unfold}).
     * 같은 글의 단추가 없거나 둘 이상이거나 누르지 못하면 빈 값이고 간편 로그인을 시작하지 않는다.
     * 누르면 {@link LoginEntry#provider} 를 두고 판정을 돌려준다. 계정 로그인 탭에 쓸 수 있는 계정 사이트 저장값이 있으면 넣는다.
     *
     * @param chosen 고른 단추의 제공자 이름표와 글
     * @param options 고를 때 화면에 있던 간편 로그인 단추들. 끝나면 방식과 함께 기록한다
     * @param count 저장값을 넣을 때 계정 사이트 줄의 시도로 세는가. 사람이 「다시 요청」 으로 다시 누를 때는 세지 않는다(스펙 DECISION58)
     * @param userSelected 사용자가 이 흐름에서 카드의 제공자 선택지를 골랐는가
     */
    Optional<Judged> press(LoginEntry entry, LoginMethod.Option chosen, List<LoginMethod.Option> options, boolean count, boolean userSelected) {
        BrowserKey browserKey = entry.browserKey;
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return failedPress(entry, chosen.name(), userSelected, LoginProviderPressFailure.TAB_UNAVAILABLE);
        }
        Optional<LoginScreenDigest> digest = elements.digest(browserKey, entry.tab.tab());
        Optional<LoginScreenDigest.Element> button = digest.flatMap(screen -> LoginScreens.button(screen, chosen.name(), chosen.label()));
        boolean folded = button.isPresent() ? !open(button.get()) : entry.remembered != null;
        if (folded) {
            Optional<Unfolded> found = unfold(entry, chosen);
            if (found.isPresent()) {
                return pressOpen(entry, running.get(), found.get().chosen(), found.get().options(), count, userSelected);
            }
        } else if (button.isPresent()) {
            return pressOpen(entry, running.get(), chosen, options, count, userSelected);
        }
        LoginProviderPressFailure reason = button.isPresent() ? LoginProviderPressFailure.BUTTON_UNAVAILABLE
            : digest.isEmpty() ? LoginProviderPressFailure.SCREEN_UNAVAILABLE : LoginProviderPressFailure.BUTTON_NOT_IDENTIFIED;
        return failedPress(entry, chosen.name(), userSelected, reason);
    }


    /** 사람이 실제로 고른 방식에만 까닭을 남긴다. 기억한 방식의 자동 재로그인 흐름은 그대로 둔다. */
    private static Optional<Judged> failedPress(LoginEntry entry, String name, boolean userSelected, LoginProviderPressFailure reason) {
        if (userSelected) {
            entry.unpressed = name;
            entry.unpressedReason = reason;
        }
        return Optional.empty();
    }


    /** 펼친 화면에서 찾은 단추와 그 화면의 간편 로그인 단추들이다. */
    private record Unfolded(LoginMethod.Option chosen, List<LoginMethod.Option> options) {
    }


    /**
     * 접힌 간편 로그인 단추를 펼친다. 판단에 기억한 방식으로 알려, 판단이 스스로 누를 단추로 고른 여는 탭을 누르고 화면을 다시 판단한다. 같은 제공자의 눌리는
     * 단추가 나오면 돌려준다. 누를 탭을 고르지 못했거나 {@link #MAX_UNFOLDS} 번 눌러도 나오지 않으면 빈 값이다. 판단이 원래 사이트의 화면이라고 답하지 않으면 누르지 않는다.
     */
    private Optional<Unfolded> unfold(LoginEntry entry, LoginMethod.Option chosen) {
        String tab = entry.tab.tab();
        entry.remembered = chosen.label();
        LoginMethod wanted = LoginMethod.provider(chosen.label(), chosen.name(), chosen.site(), List.of()).confirmedByUser();
        for (int presses = 0;; presses++) {
            Optional<JudgeSlot.Result> shown = fill.judgeNow(entry, tab).filter(result -> result.judgment() != null && result.judgment().flow().onSite());
            if (shown.isEmpty()) {
                return Optional.empty();
            }
            LoginScreenDigest digest = shown.get().digest();
            List<LoginMethod.Option> options = LoginJudging.offered(entry, shown.get()).stream().map(OfferedProvider::option).toList();
            Optional<LoginMethod.Option> found = options.stream().filter(option -> ReloginOrder.remembers(wanted, option)
                && LoginScreens.button(digest, option.name(), option.label()).filter(ProviderSteps::open).isPresent()).findFirst();
            if (found.isPresent()) {
                return Optional.of(new Unfolded(found.get(), options));
            }
            if (presses == MAX_UNFOLDS || judging.autoPress(entry, entry.tab, shown.get()) == AutoPressResult.NONE) {
                return Optional.empty();
            }
            driver.settle(entry.browserKey, tab);
        }
    }


    /** 접히거나 덮이지 않아 지금 눌리는 요소인가. */
    private static boolean open(LoginScreenDigest.Element element) {
        return !Boolean.FALSE.equals(element.pressable());
    }


    /** 지금 눌리는 간편 로그인 단추를 누르고 계정 로그인 탭을 따라간다. 뜻은 {@link #press} 와 같다. */
    private Optional<Judged> pressOpen(LoginEntry entry, RunningBrowser browser, LoginMethod.Option chosen, List<LoginMethod.Option> options, boolean count,
        boolean userSelected) {
        BrowserKey browserKey = entry.browserKey;
        Optional<LoginForm> before = driver.inspect(browserKey, entry.tab.tab());
        if (before.isEmpty()) {
            return failedPress(entry, chosen.name(), userSelected, LoginProviderPressFailure.SCREEN_UNAVAILABLE);
        }
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id());
            ProviderWatch watch = ProviderWatch.open(service, browser.target(), entry.tab.tab(), entry.site,
                System::nanoTime)) {
            // 비서의 다시 로그인이면 간편 로그인 단추를 누르기 전에 사람이 카드의 화면을 열었는지 다시 본다. 카드에서 사람이 고른 누르기는 늘 지나간다
            if (!watch.ready() || entry.taken.getAsBoolean()) {
                return failedPress(entry, chosen.name(), userSelected, LoginProviderPressFailure.TAB_UNAVAILABLE);
            }
            Optional<Instant> inputBefore = screenInput(entry.browserKey);
            entry.pressed();
            Optional<LoginProviderPressFailure> failure = elements.pressLabel(browserKey, entry.tab, entry.site, chosen.name(), chosen.label());
            if (failure.isPresent()) {
                return failedPress(entry, chosen.name(), userSelected, failure.get());
            }
            entry.choseProvider(new ProviderStage(chosen, options, before.get().timeOrigin(), userSelected));
            entry.provider.inputBefore = inputBefore;
            log.info("provider login pressed site={}", entry.site);
            return Optional.of(follow(entry, browser, watch, count));
        }
    }


    /**
     * 카드나 승인 단추로 값을 넣거나 누른 뒤의 다음 칸을 고리로 정한다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 간편 로그인이 아니면
     * 받은 판정 그대로다. 저장값은 이미 넣은 흐름이라 다시 넣지 않는다. 받은 값을 넣고 제출했는지와 제출한 진행은 그대로 둔다.
     */
    Judged afterFill(LoginEntry entry, Judged given) {
        return afterFill(entry, given, false);
    }


    /**
     * {@link #afterFill} 과 같고, 사람이 카드에서 계정 항목을 누른 뒤다. 아직 값을 넣지 않은 흐름이면 서버가 기억한 계정을 누른 때처럼 고리가 그 계정의 저장값을 한 번
     * 넣는다.
     */
    Judged afterAccount(LoginEntry entry, Judged given) {
        return afterFill(entry, given, entry.provider != null && !entry.provider.filled);
    }


    /** @param fills 고리가 계정 사이트의 저장값을 한 번 넣어도 되는가. 넣으면 그 줄에 시도로 센다 */
    private Judged afterFill(LoginEntry entry, Judged given, boolean fills) {
        if (entry.provider == null) {
            return given;
        }
        Optional<RunningBrowser> running = tabs.running(entry.browserKey);
        if (running.isEmpty()) {
            return notEnded(given);
        }
        entry.provider.filled = !fills;
        entry.provider.passwordOnly = fills;
        // 낸 값이 바로 원래 사이트로 돌려보내면 따라가는 중에 진행 기록이 새로 잡힌다. 그 전에 냈다고 적어야 이 흐름의 제출로 센다
        // 진행 자체는 앞당겨 적지 않는다. 적으면 따라가는 동안 인증번호를 청해도 되는 화면으로 읽혀 한 번 더 요청한다
        if (given.submitted()) {
            entry.markSubmitted();
        }
        boolean wasBack = entry.provider.returned != null;
        LoginTab account = entry.provider.account;
        entry.following = given.submitted();
        Judged after;
        boolean kept;
        try {
            after = track(entry, running.get().browser().id(), deadline(timing.limit().multipliedBy(TRACK_LIMITS)), fills);
            // 탭을 새로 열었으면 account 가 거짓으로 바꾼다
            kept = entry.following;
        } finally {
            entry.following = false;
        }
        if (fills && after.submitted()) {
            // 고리가 저장값을 넣고 끝까지 봤다. 누르기 전의 진행이 아니라 그 결과를 쓴다
            return after;
        }
        LoginForm.Progress progress = given.progress();
        if (!wasBack && entry.provider != null && entry.provider.returned != null) {
            // 이번에 원래 사이트로 돌아왔다. 제공자의 제출 진행을 사이트 화면에 옮기지 않는다
            progress = entry.progress;
        } else if (moved(entry, account)) {
            // 새로 열지 않고 다시 둔 탭이면 낸 값의 결과 화면이다. 낸 기록을 두고 호스트만 바꾼다
            progress = kept ? onHost(entry, entry.provider.account.loginHost(), progress) : entry.progress;
        }
        return new Judged(after.step(), after.form(), progress, given.submitted());
    }


    /** 낸 기록을 그대로 두고 호스트만 바꾼 진행이다. */
    private LoginForm.Progress onHost(LoginEntry entry, String host, LoginForm.Progress before) {
        return driver.progress(entry.browserKey, host, before.submitted(), before.submittedOrigin(), before.filled());
    }


    /** 값을 낸 뒤 계정 로그인 탭을 다시 두었는가. */
    private static boolean moved(LoginEntry entry, LoginTab before) {
        return before != null && entry.provider != null && entry.provider.account != before;
    }


    /**
     * 카드 읽기 전에 간편 로그인의 판단할 탭을 고른다. 판정 식으로 끝을 정하지 않는다. 받은 판정의 끝 표시는 알 수 없음으로 바꾸고, 끝은 부르는 쪽이 판단할 탭의
     * 판단으로 정한다.
     */
    Judged settle(LoginEntry entry, Judged given) {
        noteScreenInput(entry);
        if (entry.provider == null) {
            return given;
        }
        tabs.running(entry.browserKey).ifPresent(running -> {
            entry.provider.current = pick(entry);
            place(entry, running.browser().id());
        });
        return notEnded(given);
    }


    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. 이 카드의 "화면 열기" 가 아닌 다른 화면의 입력도 든다. */
    Optional<Instant> screenInput(BrowserKey browserKey) {
        return owners.lastHumanInput(browserKey);
    }


    /**
     * 간편 로그인 단추를 누른 뒤 사람이 이 카드의 "화면 열기" 가 아닌 다른 카드의 화면으로 입력했는지 본다. 입력했으면 이 카드에서 원격 화면을 연 것과 같이 적어, 사람이 진행한
     * 화면을 새로 열지 않는다. 그 입력으로 끝난 로그인에 카드의 값을 저장하지 않는 것은 {@link LoginEntry} 가 입력 시각으로 지킨다.
     */
    private void noteScreenInput(LoginEntry entry) {
        if (entry.provider != null && !entry.provider.inputBefore.equals(screenInput(entry.browserKey))) {
            entry.provider.screenUsed = true;
        }
    }


    /**
     * 카드 읽기의 판단이 제공자 화면이라고 답한 탭({@link #found})을 첫 판단과 같은 방법으로 계정 로그인 탭으로 둔다. 사이트는 판단 답이 아니라 지금 열린
     * 주소로 정한다. 값 칸이면 넣기 전에 캐시와 서비스 워커 없이 새로 열고, 휴대폰 승인이나 인증번호처럼 이미 진행 중인 단계면 끊기지 않게 그대로 둔다. 그사이
     * 다른 사이트로 옮겨 갔으면 바뀐 화면의 판단을 기다린다.
     */
    private void place(LoginEntry entry, Long browserId) {
        ProviderStage stage = entry.provider;
        LoginTab seen = stage.found;
        if (seen == null) {
            return;
        }
        String url = urlOf(entry, seen);
        if (!seen.tab().equals(stage.current.tab()) || (!url.isEmpty() && !site(url).equals(site(seen.startUrl())))) {
            stage.found = null;
            return;
        }
        account(entry, stage.current, browserId, stage.foundReopens);
    }


    /**
     * 카드 읽기의 판단이 아직 계정 로그인 탭으로 두지 않은 탭을 제공자 화면이라고 답했으면 적어 두고 참이다. 단추를 누른 직후의 판단이 실패하면 고리가 그 탭을
     * 정하지 못한 채 끝나므로, 카드 읽기의 판단({@link LoginJudging})이 부르고 다음 카드 읽기가 {@link #settle} 에서 둔다.
     */
    static boolean found(LoginEntry entry, String tab, JudgeSlot.Result result) {
        ProviderStage stage = entry.provider;
        if (stage == null || result.judgment() == null) {
            return false;
        }
        if (!unplaced(entry, tab, result)) {
            stage.found = null;
            return false;
        }
        stage.foundReopens = opensAfresh(entry, result);
        stage.found = new LoginTab(tab, result.digest().host(), () -> {
        }, result.digest().url());
        stage.returned = null;
        stage.returnedSite = null;
        entry.refreshWatch.run();
        return true;
    }


    /** 판단이 제공자 화면이라고 답했는가. */
    private static boolean provider(JudgeSlot.Result result) {
        return result.judgment().flow().service() == LoginJudgment.Service.PROVIDER;
    }


    /** 판단이 아이디나 비밀번호 칸이라고 답했는가. */
    private static boolean asksFields(JudgeSlot.Result result) {
        JudgeStage stage = result.judgment().stage();
        return stage == JudgeStage.CREDENTIALS || stage == JudgeStage.WRONG;
    }


    /** 판단이 로그인에 할 일이 남은 화면이라고 답했는가. 넘어가는 중이거나, 로그인을 마쳤거나, 로그인 화면이 아니면 거짓이다. */
    private static boolean pending(JudgeSlot.Result result) {
        return switch (LoginJudgment.statusOf(result.judgment(), true)) {
            case HUMAN, NEEDS_VALUES, WRONG_VALUES -> true;
            case MOVING, DONE, NOT_LOGIN -> false;
        };
    }


    /**
     * 카드가 보이거나 서버가 누르거나 값을 넣기 전에, 판단 답을 그대로 쓰면 안 되는 화면인가. 로그인에 할 일이 남은 화면의 주소를 서버가 확인하지 못했고, 판단이
     * 제공자 화면이라고 답하지 않았거나 이미 원래 사이트로 돌아온 뒤이거나 확인된 제공자 주소에 있던 탭이 옮겨 온 동의, 계정 고르기, 사람 할 일이면 참이다. 값을 받으면 안 되는 화면의 값 칸도 참이다
     * ({@link LoginEntry#takesValues}). 화면의 뜻은 판단의 답을 그대로 받고 서버는 주소와 새로 열었는지만 본다. 사용자는 원격 화면에서 실제 주소를 보고 이어 간다.
     */
    static boolean unverified(LoginEntry entry, JudgeSlot.Result result) {
        ProviderStage stage = entry.provider;
        if (stage == null || result.judgment() == null || !pending(result)) {
            return false;
        }
        if (asksFields(result) && !entry.takesValues(result.digest().host())) {
            return true;
        }
        if (!stage.unconfirmed(entry.site, result.digest().host())) {
            return false;
        }
        JudgeStage step = result.judgment().stage();
        return !provider(result) || stage.returned != null || (stage.confirmedOnce() && (step == JudgeStage.CONSENT || step == JudgeStage.ACCOUNT || step == JudgeStage.HUMAN));
    }


    /** 판단한 화면의 주소를 진행에 적는다. 카드가 보일 도메인과 값 넣기의 경계가 쓴다. 넘어가는 중인 화면은 적지 않는다. */
    static void judged(LoginEntry entry, JudgeSlot.Result result) {
        ProviderStage stage = entry.provider;
        if (stage == null || (result.judgment() != null && LoginJudgment.statusOf(result.judgment(), true) == JudgeStatus.MOVING)) {
            return;
        }
        stage.screenHost = result.digest().host();
    }


    /**
     * 계정 로그인 탭으로 둘 화면을 캐시와 서비스 워커 없이 새로 여는가. 서버가 탭을 새로 여는 때는 이 하나뿐이다. 판단이 제공자 화면이라고 답했고, 주소가 누른 서비스의
     * 것이고, 아이디나 비밀번호 칸이 있고, 단추를 누른 뒤 사람이 원격 화면을 쓰지 않았을 때다. 나머지 화면은 다시 열면 한 번 쓰는 주소나 진행 중인 인증이 끊길 수
     * 있어 탭만 정한다.
     */
    private static boolean opensAfresh(LoginEntry entry, JudgeSlot.Result result) {
        ProviderStage stage = entry.provider;
        String host = result.digest().host();
        return provider(result) && asksFields(result) && !stage.screenUsed && !onSite(entry, host) && !stage.unconfirmed(entry.site, host);
    }


    private static boolean onSite(LoginEntry entry, String host) {
        return LoginSites.serviceSite(entry.site, host).isPresent();
    }


    /**
     * 그 탭을 계정 로그인 탭으로 새로 두어야 하는가. 판단이 제공자 화면이라고 답했으면, 아직 두지 않은 탭이거나 둔 탭이 다른 등록 도메인으로 옮겨 갔을 때 참이다.
     * 탭 번호만 보면 카드가 앞 도메인을 실제 주소로 보인다. 새로 열지 않고 둔 탭이 새로 열 화면({@link #opensAfresh})이 됐을 때도 참이다. 값은
     * 새로 연 화면에만 넣는다. 이미 원래 사이트로 돌아온 화면으로 둔 탭은 되돌리지 않고 돌아온 화면 물음의 답을 따른다.
     *
     * <p>판단이 제공자 화면이라고 답하지 않았어도 할 일이 남은 화면의 주소가 원래 사이트와 지금 계정 사이트의 밖이면 참이다. 원래 사이트로 돌아온 것으로 보면 어느
     * 도메인인지 모른 채 그 화면의 단추를 누르게 된다. 로그인을 마친 화면은 원래 사이트가 이름표에 없는 다른 도메인을 쓰는 것일 수 있어 판단의 답을 따른다.
     */
    private static boolean unplaced(LoginEntry entry, String tab, JudgeSlot.Result result) {
        ProviderStage stage = entry.provider;
        if (stage.isReturned(tab, result.digest().host())) {
            return false;
        }
        if (!provider(result)) {
            return pending(result) && stage.outside(entry.site, result.digest().host());
        }
        return stage.account == null || !stage.account.tab().equals(tab) || !site(result.digest().url()).equals(stage.accountSite)
            || (!stage.sameSite && !stage.fresh && opensAfresh(entry, result));
    }


    /** 간편 로그인으로 연 팝업과 새 탭의 칸을 비우고 닫은 뒤 지킴을 놓는다. 닫힌 것을 확인하지 못한 탭은 지킴을 쥔 채 남긴다. 던지지 않는다. */
    void close(LoginEntry entry, Set<String> clear) {
        ProviderStage stage = entry.provider;
        if (stage == null) {
            return;
        }
        adoptLate(entry);
        stage.popups.entrySet().removeIf(popup -> {
            boolean gone;
            try {
                gone = driver.close(entry.browserKey, popup.getKey(), clear);
            } catch (RuntimeException ex) {
                log.warn("provider popup close failed cause={}", FailureCause.trace(ex));
                gone = false;
            }
            if (gone) {
                popup.getValue().close();
            }
            return gone;
        });
    }


    /**
     * 따라가기가 끝난 뒤 늦게 열려 지킬 탭에 들지 못한 팝업과 새 탭(로그인 탭이 연 탭)을 지킬 탭에 넣어, 닫기가 함께 닫고 닫힌 것을 확인할 때까지 잠금과
     * 다시 닫기를 쥐게 한다. 던지지 않는다.
     */
    private void adoptLate(LoginEntry entry) {
        Optional<RunningBrowser> running = tabs.running(entry.browserKey);
        entry.provider.lateUnchecked = false;
        if (running.isEmpty() || entry.tab == null) {
            return;
        }
        try {
            driver.loginOpeners(entry.browserKey, entry.tab.tab()).forEach((tab, opener) -> {
                if (opener.equals(entry.tab.tab()) && !entry.provider.popups.containsKey(tab)) {
                    entry.provider.popups.put(tab, loginHold.guard(entry.browserKey, tab));
                }
            });
        } catch (RuntimeException ex) {
            // 늦은 팝업이 있는지 모르면 닫힌 것으로 보지 않고 다음 점검에서 다시 찾는다
            entry.provider.lateUnchecked = true;
            log.warn("provider late popup lookup failed cause={}", FailureCause.trace(ex));
        }
    }


    /**
     * 다시 요청이다. 팝업을 닫고 로그인 탭을 처음 주소로 다시 연 뒤, 입구를 눌러 들어온 카드면 로그인 화면까지, 들어가지 못한 카드면 간편 로그인 단추가 보이던 화면까지 다시 들어가 같은 글의 단추를 다시 누른다(설계 「PR7 고른 단추와 새 탭, 팝업」 의 다시 요청). 다시 연
     * 화면에 같은 글의 단추가 없으면 빈 값이고 간편 로그인 진행은 지운다. 저장값을 넣어도 시도로 세지 않는다.
     */
    Optional<Judged> again(LoginEntry entry) {
        ProviderStage stage = entry.provider;
        // 팝업을 닫지 못해 다시 열지 않고 끝나도 앞 요청의 응답 없음이 이번 결과로 남지 않게 한다
        stage.unanswered = false;
        close(entry, Set.of("username", "password", "code"));
        if (!stage.popups.isEmpty()) {
            return Optional.empty();
        }
        TabReopen reopened = driver.reopen(entry.browserKey, entry.tab);
        stage.unanswered = reopened == TabReopen.NO_RESPONSE;
        if (reopened != TabReopen.OPENED) {
            return Optional.empty();
        }
        if (stage.account != null) {
            stage.account.release().close();
        }
        entry.provider = null;
        entry.progress = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        LoginEntrance.reenter(entry, judging, driver);
        return press(entry, new LoginMethod.Option(stage.name, stage.label, stage.site), stage.options, false, stage.userSelected);
    }


    /**
     * 누른 뒤 화면이 바뀌기(로그인 탭이 연 팝업이나 새 탭, 로그인 탭의 새 문서, 다른 등록 도메인의 문서 요청)를 기다린 뒤 고리로 다음 칸을 정한다. 이 기다림은
     * 판단을 부를 때만 정하고 끝을 정하지 않는다. 상한 안에 바뀌지 않으면 알 수 없음이고 카드가 원격 화면을 연다.
     */
    private Judged follow(LoginEntry entry, RunningBrowser browser, ProviderWatch watch, boolean count) {
        ProviderStage stage = entry.provider;
        long deadline = deadline(timing.limit());
        while (now() < deadline) {
            sleep(timing.poll());
            Set<String> alive = driver.loginPages(entry.browserKey, entry.tab.tab()).stream().map(BrowserWindow::id).collect(Collectors.toSet());
            for (String popup : watch.created()) {
                if (alive.contains(popup) && !stage.popups.containsKey(popup)) {
                    stage.popups.put(popup, loginHold.guard(entry.browserKey, popup));
                }
            }
            stage.accountStep |= watch.accountStep();
            boolean newDocument = driver.inspect(entry.browserKey, entry.tab.tab()).map(form -> form.timeOrigin() != stage.pressOrigin).orElse(false);
            if (stage.accountStep || newDocument || stage.popups.keySet().stream().anyMatch(alive::contains)) {
                return track(entry, browser.browser().id(), deadline(timing.limit().multipliedBy(TRACK_LIMITS)), count);
            }
        }
        log.info("provider login screen did not change site={}", entry.site);
        return new Judged(LoginStep.UNKNOWN, null, entry.progress);
    }


    /**
     * 판단할 탭을 골라 판단하고, 판단 답으로 다음 칸을 고른다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」 의 경로 표). 넘어가는 중이면
     * 다시 보고, 제공자 화면이면 그 탭을 계정 로그인 탭으로 두고 넣을 수 있는 저장값을 한 번 넣으며, 원래 사이트로 처음 돌아왔으면 돌아온 화면 물음으로 다시
     * 판단한다. 스스로 누를 단추가 있으면 누르고 다시 본다. 그 밖에는 판단의 단계를 돌려준다. 서버는 칸 수, 시간, 주소로 끝을 정하지 않는다.
     */
    private Judged track(LoginEntry entry, Long browserId, long deadline, boolean count) {
        log.info("provider login tracking started");
        return trackUntilDeadline(entry, browserId, deadline, count);
    }


    /** 저장값 제출 뒤에도 같은 상한을 이어 쓰므로 새 추적으로 세지 않는다. */
    private Judged trackUntilDeadline(LoginEntry entry, Long browserId, long deadline, boolean count) {
        ProviderStage stage = entry.provider;
        long movingSince = 0;
        long pressedSince = 0;
        while (now() < deadline) {
            LoginTab tab = pick(entry);
            stage.current = tab;
            Optional<JudgeSlot.Result> shown = fill.judgeNow(entry, tab.tab());
            if (now() >= deadline) {
                return finishAfterDeadline(entry, shown);
            }
            LoginJudgment judgment = shown.map(JudgeSlot.Result::judgment).orElse(null);
            if (shown.isPresent() && judgment == null) {
                judged(entry, shown.get());
                return new Judged(LoginStep.UNKNOWN, null, entry.progress);
            }
            // 화면 요약을 아직 읽지 못한 탭(빈 새 창)은 넘어가는 중과 같이 다시 본다
            JudgeStatus status = judgment == null ? JudgeStatus.MOVING : LoginJudgment.statusOf(judgment, true);
            if (status == JudgeStatus.MOVING) {
                long now = now();
                movingSince = movingSince == 0 ? now : movingSince;
                if (now - movingSince > timing.moving().toNanos()) {
                    log.info("provider login screen kept moving site={}", entry.site);
                    return new Judged(LoginStep.UNKNOWN, null, entry.progress);
                }
                // 같은 화면이라도 다음 번에는 다시 판단한다. 기다리는 동안의 판단은 상한에 세지 않는다
                shown.ifPresent(result -> entry.judges.again(LoginJudging.printOf(entry, result.digest())));
                sleep(timing.stable());
                continue;
            }
            movingSince = 0;
            judged(entry, shown.get());
            boolean provider = provider(shown.get());
            if (unplaced(entry, tab.tab(), shown.get())) {
                if (now() >= deadline) {
                    return finishAfterDeadline(entry, shown);
                }
                // 제공자 화면을 처음 봤거나 다른 등록 도메인으로 옮겨 간 탭이다. 계정 로그인 탭으로 두고 다시 판단한다
                if (!account(entry, tab, browserId, opensAfresh(entry, shown.get()))) {
                    return new Judged(LoginStep.UNKNOWN, null, entry.progress);
                }
                continue;
            }
            if (!provider && stage.account == null && !stage.accountStep && !tab.tab().equals(entry.tab.tab())) {
                // 계정 단계 없이 사이트 도메인에 남은 팝업이다. 간편 로그인이 아니라 그 탭의 일반 로그인으로 본다
                sameSite(entry, tab);
            }
            if (seen(entry, tab.tab(), shown.get(), driver)) {
                continue;
            }
            if (unverified(entry, shown.get())) {
                // 주소를 확인하지 못한 화면이다. 값을 넣거나 누르지 않고 카드 읽기가 실제 도메인과 화면 열기를 보이게 한다
                log.info("provider login screen address unverified site={}", entry.site);
                return new Judged(judgment.stage() == JudgeStage.HUMAN ? LoginStep.HUMAN : LoginStep.UNKNOWN, null, entry.progress);
            }
            if (awaitsPressed(entry, tab, shown.get(), status, pressedSince)) {
                continue;
            }
            if (LoginJudging.pressedStale(entry, tab.tab(), shown.get())) {
                // 사람이 방금 고른 계정이나 동의 단추의 화면이 아직 넘어가지 않았다. 그 화면의 단계로 끝내지 않고 바뀐 화면을 다시 판단한다
                entry.judges.again(LoginJudging.printOf(entry, shown.get().digest()));
                sleep(timing.stable());
                continue;
            }
            if (now() >= deadline) {
                return finishAfterDeadline(entry, shown);
            }
            if (provider && judgment.login() && judgment.stage() == JudgeStage.APPROVAL) {
                judging.keep(entry, tab.tab(), shown.get());
            }
            LoginStep step = SavedLoginFill.stepOf(entry, shown, true);
            // 원래 사이트로 돌아온 뒤에는 판단이 제공자라고 잘못 답해도 계정 로그인 탭이 아니다
            boolean onAccountTab = stage.account != null && stage.returned == null;
            if (provider && onAccountTab && !stage.filled && (step == LoginStep.CREDENTIALS || step == LoginStep.USERNAME)) {
                if (now() >= deadline) {
                    return finishAfterDeadline(entry, shown);
                }
                stage.filled = true;
                // 사람이 고른 계정이 저장한 계정이 아닐 수 있어, 그때는 화면의 계정과 비교하는 비밀번호만의 화면에만 넣는다
                Optional<Judged> filled = stage.passwordOnly && (judgment.username() != null || judgment.password() == null) ? Optional.empty()
                    : fillAccount(entry, browserId, deadline, count);
                if (filled.isPresent()) {
                    return filled.get();
                }
            }
            if (now() >= deadline) {
                return finishAfterDeadline(entry, shown);
            }
            if (judging.autoPress(entry, tab, shown.get()) != AutoPressResult.NONE) {
                pressedSince = now();
                sleep(timing.poll());
                continue;
            }
            log.info("provider login step site={} service={} step={}", entry.site, judgment.flow().service(), step);
            return new Judged(step, null, entry.progress);
        }
        return finishAfterDeadline(entry, Optional.empty());
    }


    /** 전체 상한 뒤에는 판단 답으로 단계만 정한다. 답이 없거나 처음 돌아온 화면의 완료 답 또는 전환 중이라는 답이면 한 번 더 판단한다. */
    private Judged finishAfterDeadline(LoginEntry entry, Optional<JudgeSlot.Result> shown) {
        log.info("provider login tracking deadline reached");
        if (entry.ended || entry.finished) {
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        ProviderStage stage = entry.provider;
        boolean checkedLastScreen = false;
        if (needsLastJudgment(entry, shown)) {
            if (entry.taken.getAsBoolean() || entry.screenHeld) {
                return new Judged(LoginStep.UNKNOWN, null, entry.progress);
            }
            stage.current = pick(entry);
            shown = Optional.empty();
            if (!entry.ended && !entry.finished && !entry.taken.getAsBoolean() && !entry.screenHeld) {
                checkedLastScreen = true;
                log.info("provider login tracking last check started");
                shown = judging.afterProviderDeadline(entry, stage.current.tab());
            }
        }
        if (shown.isEmpty() || entry.ended || entry.finished) {
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        JudgeSlot.Result result = shown.get();
        String tab = stage.current.tab();
        judged(entry, result);
        LoginStep step = SavedLoginFill.stepOf(entry, shown, true);
        String host = result.digest().host();
        boolean originalSite = result.judgment() != null && result.judgment().flow().service() == LoginJudgment.Service.SITE && onSite(entry, host);
        if (step == LoginStep.DONE) {
            if (!originalSite && !(result.judgment().flow().service() == LoginJudgment.Service.SITE && stage.isReturned(tab, host))) {
                entry.judges.forget(LoginJudging.printOf(entry, result.digest()));
                if (entry.shown == result) {
                    entry.shown = null;
                }
                return new Judged(LoginStep.UNKNOWN, null, entry.progress);
            }
        }
        if (originalSite) {
            seen(entry, tab, result, driver);
        }
        entry.shown = result;
        entry.shownTab = tab;
        if (unverified(entry, result) && step != LoginStep.HUMAN) {
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        if (step == LoginStep.DONE) {
            if (checkedLastScreen) {
                log.info("provider login tracking last check completed");
            } else {
                log.info("provider login tracking late answer completed");
            }
        }
        return new Judged(step, null, entry.progress);
    }


    /** 늦게 온 답이 처음 본 복귀 화면의 완료이면 복귀 물음으로 확인한다. 화면이 넘어가는 중이어도 한 번 더 본다. */
    private boolean needsLastJudgment(LoginEntry entry, Optional<JudgeSlot.Result> shown) {
        if (shown.isEmpty()) {
            return true;
        }
        JudgeSlot.Result result = shown.get();
        LoginJudgment judgment = result.judgment();
        if (judgment == null) {
            return false;
        }
        return switch (LoginJudgment.statusOf(judgment, true)) {
            case MOVING -> true;
            case DONE -> {
                boolean firstReturn = judgment.flow().service() == LoginJudgment.Service.SITE && onSite(entry, result.digest().host())
                    && seen(entry, entry.provider.current.tab(), result, driver);
                if (firstReturn) {
                    entry.shown = null;
                }
                yield firstReturn;
            }
            default -> false;
        };
    }


    /**
     * 방금 스스로 누른 단추의 화면이 아직 바뀌지 않았으면 한 번 쉬고 참이다. 부르는 쪽이 바뀐 화면을 다시 판단한다. 넘어가는 중과 같은 상한까지만 기다리고, 기다리는
     * 동안의 판단은 상한에 세지 않는다.
     *
     * @param pressedSince 이 고리가 마지막으로 스스로 누른 때. 누른 적 없으면 0 이다
     */
    private boolean awaitsPressed(LoginEntry entry, LoginTab tab, JudgeSlot.Result shown, JudgeStatus status, long pressedSince) {
        if (pressedSince == 0 || status == JudgeStatus.DONE || !LoginJudging.autoPressed(entry, tab, shown)
            || now() - pressedSince >= timing.moving().toNanos()) {
            return false;
        }
        entry.judges.again(LoginJudging.printOf(entry, shown.digest()));
        sleep(timing.stable());
        return true;
    }


    /**
     * 판단이 본 화면의 서비스로 간편 로그인의 돌아온 탭을 정한다. 제공자 화면이면 돌아온 탭을 비우고, 계정 단계를 거친 뒤 원래 사이트 화면을 처음 봤으면 그 탭을
     * 돌아온 탭으로 둔다. 누르기 전 로그인 탭 화면은 돌아온 것이 아니다. 돌아온 탭을 새로 정했으면 참이고, 부르는 쪽이 돌아온 화면 물음으로 다시 판단한다.
     * 카드 읽기의 판단({@link LoginJudging})도 부른다.
     *
     * <p>돌아온 뒤에는 그 탭이 값을 넣는 탭이다({@link LoginEntry#working()}). 값을 넣고 저장할 줄은 돌아온 화면의 호스트가 든 원래 사이트의 서비스
     * 도메인이고({@link LoginSites#serviceSite}), 돌아온 탭이 그 서비스 안의 다른 호스트로 옮겨 가면 줄과 호스트를 따라 바꾼다. 판단이 계정 사이트
     * 주소의 화면을 원래 사이트라고 잘못 답하면 돌아온 것으로 보지 않는다. 그 밖의 주소면 줄은 원래 사이트로 남아 값 넣기의 경계가 다른 사이트로 거절한다.
     */
    static boolean seen(LoginEntry entry, String tab, JudgeSlot.Result result, BrowserLoginDriver driver) {
        ProviderStage stage = entry.provider;
        LoginJudgment judgment = result.judgment();
        if (stage == null || stage.sameSite || judgment == null) {
            return false;
        }
        LoginJudgment.Service service = judgment.flow().service();
        if (service == LoginJudgment.Service.PROVIDER) {
            if (stage.isReturned(tab, result.digest().host())) {
                return false;
            }
            stage.returned = null;
            stage.returnedSite = null;
            entry.refreshWatch.run();
            return false;
        }
        if (service != LoginJudgment.Service.SITE || (stage.account == null && !stage.accountStep)
            || (tab.equals(entry.tab.tab()) && result.digest().timeOrigin() == stage.pressOrigin)) {
            return false;
        }
        String host = result.digest().host();
        if (stage.onAccount(host) && LoginSites.serviceSite(entry.site, host).isEmpty()) {
            // 판단은 원래 사이트라고 했지만 주소는 아직 계정 사이트다. 값을 넣는 탭과 줄을 원래 사이트로 옮기지 않는다
            return false;
        }
        boolean first = stage.returned == null || !stage.returned.tab().equals(tab);
        if (first || !host.equals(stage.returned.loginHost())) {
            stage.returned = tab.equals(entry.tab.tab()) && host.equals(entry.tab.loginHost()) ? entry.tab : new LoginTab(tab, host, () -> {
            }, null);
            stage.returnedSite = LoginSites.serviceSite(entry.site, host).orElse(entry.site);
            entry.refreshWatch.run();
        }
        if (first) {
            if (driver != null) {
                entry.providerReturned(stage.returned, driver.progress(entry.browserKey, stage.returned.loginHost(), Optional.empty(), 0, Set.of()));
            }
            log.info("provider login returned to site site={} row={}", entry.site, stage.returnedSite);
        }
        return first;
    }


    /** 판단 흐름의 단위 검사가 복귀 탭만 확인할 때 쓰는 호출이다. */
    static boolean seen(LoginEntry entry, String tab, JudgeSlot.Result result) {
        return seen(entry, tab, result, null);
    }


    /**
     * 판단할 탭이다. 로그인 탭이 연 탭 가운데 살아 있는 가장 새 탭이고, 없으면 로그인 탭이다(flow.md 「로그인 고리」 의 서버에 남기는 규칙). 늦게 열린 탭도
     * 지킴에 넣는다. 원래 사이트로 돌아온 팝업이 스스로 닫혔으면 사라진 탭을 계속 보지 않게 한다. 남은 것이 로그인 탭이면 돌아온 탭을 그 탭으로 옮기고,
     * 다른 팝업이면 원래 사이트의 화면인지 모르므로 돌아온 탭을 비워 판단({@link #seen})이 다시 정하게 한다.
     */
    private LoginTab pick(LoginEntry entry) {
        ProviderStage stage = entry.provider;
        adoptLate(entry);
        List<BrowserWindow> pages = driver.loginPages(entry.browserKey, entry.tab.tab());
        Set<String> alive = pages.stream().map(BrowserWindow::id).collect(Collectors.toSet());
        LoginTab picked = picked(entry, pages, alive);
        // 탭 목록을 읽지 못했으면(로그인 탭도 없음) 닫혔는지 모르므로 그대로 둔다
        if (stage.returned != null && alive.contains(entry.tab.tab()) && !alive.contains(stage.returned.tab())) {
            stage.returned = picked.tab().equals(entry.tab.tab()) ? picked : null;
            // 로그인 탭으로 옮겼으면 그 탭의 로그인 호스트가 든 줄이다. 다음 판단이 지금 화면의 호스트로 다시 맞춘다
            stage.returnedSite = stage.returned == null ? null : LoginSites.serviceSite(entry.site, stage.returned.loginHost()).orElse(entry.site);
            entry.refreshWatch.run();
        }
        return picked;
    }


    private static LoginTab picked(LoginEntry entry, List<BrowserWindow> pages, Set<String> alive) {
        ProviderStage stage = entry.provider;
        String newest = stage.popups.keySet().stream().filter(alive::contains).reduce((first, second) -> second).orElse(entry.tab.tab());
        for (LoginTab known : new LoginTab[] {stage.account, stage.returned, entry.tab}) {
            if (known != null && known.tab().equals(newest)) {
                return known;
            }
        }
        String url = pages.stream().filter(page -> page.id().equals(newest)).map(BrowserWindow::url).findFirst().orElse("");
        return new LoginTab(newest, WebHosts.host(url), () -> {
        }, url);
    }


    /**
     * 제공자 화면을 처음 본 탭을 계정 로그인 탭으로 두고 쿠키 지킴을 잡는다. {@code wanted} 이면 캐시와 서비스 워커 없이 새로 연다. 단추를 누른 뒤
     * 사람이 원격 화면을 썼으면 사람이 진행한 로그인을 잃지 않게 새로 열지 않는다. 새로 열지 못하면 거짓이다. 앞 계정
     * 사이트에서 받은 값은 그 사이트의 자리에 남고 새 사이트로 옮기지 않는다({@link ProviderStage#row}).
     */
    private boolean account(LoginEntry entry, LoginTab found, Long browserId, boolean wanted) {
        ProviderStage stage = entry.provider;
        // 판단하는 동안 사람이 입력했을 수 있어 새로 열기 직전에 다시 본다
        noteScreenInput(entry);
        boolean reopen = wanted && !stage.screenUsed;
        // 같은 탭이 제공자로 옮겨 갔으면 로그인 탭의 처음 주소는 원래 사이트다. 지금 탭에 열린 주소로 계정 사이트를 정한다
        String url = urlOf(entry, found);
        String host = WebHosts.host(url);
        if (host.isEmpty()) {
            return false;
        }
        BrowserUsageHandle hold = loginHold.hold(entry.browserKey, browserId, site -> LoginSites.cookieDomain(site, host));
        if (stage.account != null) {
            stage.account.release().close();
        }
        stage.accountSite = site(url);
        stage.screenHost = host;
        stage.account = new LoginTab(found.tab(), host, hold, url);
        // 앞 맥락으로 한 판단의 카드를 더 보이지 않는다. 계정 사이트가 키에 들어 새 맥락으로 다시 판단한다
        entry.shown = null;
        stage.row(stage.accountSite);
        stage.sameSite = false;
        stage.accountStep = true;
        stage.returned = null;
        stage.returnedSite = null;
        log.info("provider login account tab site={} reopen={}", stage.accountSite, reopen);
        if (!reopen) {
            // 앞에서 낸 값의 결과로 이어진 화면일 수 있다. 낸 기록은 두고 호스트만 바꾼다
            entry.progress = onHost(entry, host, entry.progress);
            stage.fresh = false;
            stage.found = null;
            return true;
        }
        // 새로 연 계정 창에는 아직 낸 값이 없다. 앞 화면에 냈다는 것은 흐름의 기록으로 남긴다
        entry.keepSubmitted();
        entry.following = false;
        entry.progress = driver.progress(entry.browserKey, host, Optional.empty(), 0, Set.of());
        stage.fresh = driver.reopen(entry.browserKey, stage.account) == TabReopen.OPENED;
        if (stage.fresh) {
            // 새로 열지 못했으면 적어 둔 채로 두어 카드가 값을 받지 않는다
            stage.found = null;
        }
        return stage.fresh;
    }


    /** 그 탭에 지금 열린 주소다. 읽지 못하면 빈 글이다. */
    private String urlOf(LoginEntry entry, LoginTab tab) {
        return driver.loginPages(entry.browserKey, entry.tab.tab()).stream().filter(page -> page.id().equals(tab.tab())).map(BrowserWindow::url)
            .findFirst().orElse("");
    }


    /** 계정 단계 없이 사이트 도메인에 남은 팝업을 값을 넣을 탭으로 둔다. 그 팝업의 일반 로그인이고 방식은 기록하지 않는다. */
    private void sameSite(LoginEntry entry, LoginTab popup) {
        ProviderStage stage = entry.provider;
        entry.keepSubmitted();
        entry.following = false;
        stage.account = popup;
        stage.accountSite = entry.site;
        stage.sameSite = true;
        entry.progress = driver.progress(entry.browserKey, popup.loginHost(), Optional.empty(), 0, Set.of());
    }


    /**
     * 계정 로그인 칸에 넣을 수 있는 계정 사이트 저장값이 있으면 넣고 고리로 끝까지 본다. 넣지 않으면 빈 값이고 카드가 칸을 보인다. 작업 기록의 결과는 끝까지
     * 본 판정으로 채운다.
     */
    private Optional<Judged> fillAccount(LoginEntry entry, Long browserId, long deadline, boolean count) {
        LoginTab account = entry.provider.account;
        String filledSite = entry.workingSite();
        if (entry.refills(filledSite)) {
            // 그 계정에서 받은 값을 진행 기록이 쥐고 있다. 옛 저장값 대신 부르는 쪽이 그 값을 넣는다(LoginCards.refillRejected)
            return Optional.empty();
        }
        Judged form = driver.judge(entry.browserKey, account, entry.progress);
        if (form.form() == null || (form.step() != LoginStep.CREDENTIALS && form.step() != LoginStep.USERNAME)) {
            return Optional.empty();
        }
        Optional<ProviderFill> filled = fill.provider(entry, form.form(), form.step(), count);
        if (filled.isEmpty()) {
            return Optional.empty();
        }
        Judged last = null;
        try {
            Judged after = trackUntilDeadline(entry, browserId, deadline, count);
            Judged given = filled.get().judged();
            last = new Judged(after.step(), after.form(), moved(entry, account) ? entry.progress : given.progress(), given.submitted());
            // 결과는 값을 넣은 사이트에 적는다. 다른 사이트로 옮겨 간 뒤의 틀림이나 거부는 넣은 값의 결과가 아니다
            boolean elsewhere = last.step() != LoginStep.DONE && !filledSite.equals(entry.workingSite());
            Judged outcome = elsewhere ? new Judged(LoginStep.UNKNOWN, last.form(), last.progress(), last.submitted()) : last;
            SavedLoginFill.confirmed(entry, filledSite, fill.result(entry, filledSite, outcome), outcome);
            return Optional.of(last);
        } finally {
            fill.finishProvider(filled.get(), last);
        }
    }


    /** 판단할 탭의 판단을 거치지 않은 판정은 끝이 아니다. 끝으로 읽힌 판정을 알 수 없음으로 바꾼다. */
    private static Judged notEnded(Judged judged) {
        return judged.step() == LoginStep.DONE ? new Judged(LoginStep.UNKNOWN, judged.form(), judged.progress(), judged.submitted()) : judged;
    }


    /** 등록 도메인이다. 공개 접미사 아래가 아니면 호스트 그대로, 호스트가 없으면 빈 글이다. */
    private static String site(String url) {
        String host = WebHosts.host(url);
        return LoginSites.site(host).orElse(host);
    }


    private long deadline(Duration limit) {
        return now() + limit.toNanos();
    }


    private long now() {
        return timing.now().getAsLong();
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("provider login wait interrupted", ex);
        }
    }
}
