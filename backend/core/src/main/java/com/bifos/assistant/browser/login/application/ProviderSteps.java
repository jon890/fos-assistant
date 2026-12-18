package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 카드에서 고른 간편 로그인 단추를 누르고 계정 로그인 탭을 따라가 끝을 본다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭,
 * 팝업」, 설계 DECISION27, DECISION28).
 *
 * <p>누른 뒤 로그인 탭이 연 새 탭이나 팝업({@code openerId}), 또는 다른 등록 도메인으로 옮겨 간 같은 탭이 1초 그대로면 계정 로그인 탭으로 삼는다. 팝업은
 * 찾자마자 로그인 잠금의 지킬 탭에 넣는다. 계정 단계 뒤 원래 사이트 화면이 안정되면 그 화면을 판단 모델에 맡긴다. 진행 기록의
 * 잠금을 쥔 쪽이 트랜잭션 밖에서 부른다. 주소와 화면 글은 로그에 넣지 않는다.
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
    private final AccountPicks picks;
    private final BrowserLoginLink service;
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;


    /** 읽기 간격, 후보가 그대로여야 하는 시간, 끝 화면이 그대로여야 하는 시간, 기다림의 상한이다. */
    private record Timing(Duration poll, Duration stable, Duration ended, Duration limit) {
        static final Timing DEFAULT = new Timing(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(15));
    }


    /** 기다리는 시간을 바꾼다. 테스트가 쓴다. */
    void timing(Duration poll, Duration stable, Duration ended, Duration limit) {
        this.timing = new Timing(poll, stable, ended, limit);
    }


    /**
     * 로그인 탭에서 고른 글의 단추 모양 요소가 하나뿐일 때 누르고 계정 로그인 탭을 따라간다. 같은 글의 단추가 없거나 둘 이상이거나 누르지 못하면 빈 값이고
     * 진행 기록은 그대로다.
     * 누르면 {@link LoginEntry#provider} 를 두고 판정을 돌려준다. 계정 로그인 탭에 쓸 수 있는 계정 사이트 저장값이 있으면 넣는다.
     *
     * @param chosen 고른 단추의 제공자 이름표와 글
     * @param options 고를 때 화면에 있던 간편 로그인 단추들. 끝나면 방식과 함께 기록한다
     * @param count 저장값을 넣을 때 계정 사이트 줄의 시도로 세는가. 사람이 「다시 요청」 으로 다시 누를 때는 세지 않는다(스펙 DECISION58)
     * @param userSelected 사용자가 이 흐름에서 카드의 제공자 선택지를 골랐는가
     */
    Optional<Judged> press(LoginEntry entry, LoginMethod.Option chosen, List<LoginMethod.Option> options, boolean count, boolean userSelected) {
        Long userId = entry.userId;
        Optional<RunningBrowser> running = tabs.running(userId);
        Optional<LoginForm> before = driver.inspect(userId, entry.tab.tab());
        Optional<LoginScreenDigest.Element> button = elements.digest(userId, entry.tab.tab())
            .flatMap(digest -> LoginScreens.button(digest, chosen.name(), chosen.label()));
        if (running.isEmpty() || before.isEmpty() || button.isEmpty()) {
            return Optional.empty();
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id());
            ProviderWatch watch = ProviderWatch.open(service, new Target(browser.browser().containerId(), browser.cdp()), entry.tab.tab(), entry.site,
                System::nanoTime)) {
            // 비서의 다시 로그인이면 간편 로그인 단추를 누르기 전에 사람이 가져갔는지 다시 본다. 카드에서 사람이 고른 누르기는 늘 지나간다
            if (!watch.ready() || entry.taken.getAsBoolean()) {
                return Optional.empty();
            }
            entry.pressed();
            if (!elements.pressLabel(userId, entry.tab, entry.site, chosen.name(), chosen.label())) {
                return Optional.empty();
            }
            entry.provider = new ProviderStage(chosen, options, before.get().timeOrigin(), userSelected);
            log.info("provider login pressed site={}", entry.site);
            return Optional.of(follow(entry, browser, watch, count));
        }
    }


    /**
     * 계정 로그인 탭에 값을 넣은 뒤의 판정을 끝까지 본다. 계정 로그인 탭이 계정 로그인 호스트를 떠났거나(끝 또는 다른 화면) 닫혔으면(알 수 없음) 사이트로
     * 돌아왔는지 기다린다. 그 밖의 단계(인증번호, 틀림, 휴대폰 승인)는 그대로다.
     */
    Judged afterFill(LoginEntry entry, Judged given) {
        if (entry.provider != null && entry.provider.returned != null) {
            entry.progress = given.progress();
            Judged site = judgeReturned(entry, given.form());
            return new Judged(site.step(), site.form(), site.progress(), given.submitted());
        }
        Judged judged = entry.provider == null || entry.provider.sameSite ? given : accountRule(given);
        boolean sameSiteDone = entry.provider != null && entry.provider.sameSite && judged.step() == LoginStep.DONE;
        if (entry.provider == null || sameSiteDone || (judged.step() != LoginStep.DONE && judged.step() != LoginStep.UNKNOWN)) {
            return judged;
        }
        Optional<RunningBrowser> running = tabs.running(entry.userId);
        if (running.isEmpty() || (judged.step() == LoginStep.UNKNOWN && !accountEnded(entry.provider, driver.loginPages(entry.userId, entry.tab.tab())))) {
            // 계정 화면이 아직 바뀌는 중이다. 제출한 진행을 그대로 돌려줘 뒤이은 승인 화면을 알아보게 한다
            return judged;
        }
        // 받은 값을 넣고 제출했는지와 제출한 진행은 끝을 본 판정에도 그대로 둔다. 진행 기록이 제출한 값만 저장 후보로 삼는다
        Judged end = awaitEnd(entry, deadline(timing.limit()));
        return new Judged(end.step(), end.form(), end.progress(), judged.submitted());
    }


    /**
     * 카드가 읽은 계정 로그인 탭의 판정을 간편 로그인의 끝 규칙으로 바꾼다. 계정 단계가 끝났으면(팝업이 닫혔거나 계정 사이트를 떠났으면) 사이트로 돌아왔는지
     * 잠깐 본다. 끝나지 않았는데 계정 로그인 호스트를 떠나 끝으로 읽힌 판정(같은 계정 사이트의 다른 인증 호스트)은 끝이 아니라 알 수 없음으로 돌려준다.
     */
    Judged settle(LoginEntry entry, Judged given) {
        if (entry.provider == null || entry.provider.sameSite) {
            return given;
        }
        if (entry.provider.returned != null) {
            if (given.form() == null && !entry.provider.returned.tab().equals(entry.tab.tab())) {
                return awaitEnd(entry, deadline(timing.ended().plus(timing.stable())));
            }
            return judgeReturned(entry, given.form());
        }
        Judged judged = accountRule(given);
        Optional<RunningBrowser> running = tabs.running(entry.userId);
        if (running.isPresent() && accountEnded(entry.provider, driver.loginPages(entry.userId, entry.tab.tab()))) {
            return awaitEnd(entry, deadline(timing.ended().plus(timing.stable())));
        }
        return judged.step() == LoginStep.DONE && !entry.provider.sameSite ? new Judged(LoginStep.UNKNOWN, judged.form(), judged.progress(), judged.submitted()) : judged;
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
                gone = driver.close(entry.userId, popup.getKey(), clear);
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
        Optional<RunningBrowser> running = tabs.running(entry.userId);
        entry.provider.lateUnchecked = false;
        if (running.isEmpty() || entry.tab == null) {
            return;
        }
        try {
            driver.loginOpeners(entry.userId, entry.tab.tab()).forEach((tab, opener) -> {
                if (opener.equals(entry.tab.tab()) && !entry.provider.popups.containsKey(tab)) {
                    entry.provider.popups.put(tab, loginHold.guard(entry.userId, tab));
                }
            });
        } catch (RuntimeException ex) {
            // 늦은 팝업이 있는지 모르면 닫힌 것으로 보지 않고 다음 점검에서 다시 찾는다
            entry.provider.lateUnchecked = true;
            log.warn("provider late popup lookup failed cause={}", FailureCause.trace(ex));
        }
    }


    /**
     * 다시 요청이다. 팝업을 닫고 로그인 탭을 처음 주소로 다시 연 뒤 같은 글의 단추를 다시 누른다(설계 「PR7 고른 단추와 새 탭, 팝업」 의 다시 요청). 다시 연
     * 화면에 같은 글의 단추가 없으면 빈 값이고 간편 로그인 진행은 지운다. 저장값을 넣어도 시도로 세지 않는다.
     */
    Optional<Judged> again(LoginEntry entry) {
        ProviderStage stage = entry.provider;
        close(entry, Set.of("username", "password", "code"));
        if (!stage.popups.isEmpty() || !driver.reopen(entry.userId, entry.tab)) {
            return Optional.empty();
        }
        if (stage.account != null) {
            stage.account.release().close();
        }
        entry.provider = null;
        entry.progress = driver.progress(entry.userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        return press(entry, new LoginMethod.Option(stage.name, stage.label, stage.site), stage.options, false, stage.userSelected);
    }


    /** 누른 뒤 계정 로그인 탭이나 끝을 찾는다. 상한 안에 못 찾으면 알 수 없음이고 카드가 원격 화면을 연다. */
    private Judged follow(LoginEntry entry, RunningBrowser browser, ProviderWatch watch, boolean count) {
        ProviderStage stage = entry.provider;
        long deadline = deadline(timing.limit());
        Map<String, Seen> seen = new HashMap<>();
        End end = new End();
        while (System.nanoTime() < deadline) {
            sleep(timing.poll());
            List<CdpTarget> pages = driver.loginPages(entry.userId, entry.tab.tab());
            Set<String> alive = pages.stream().map(CdpTarget::id).collect(Collectors.toSet());
            for (String popup : watch.created()) {
                if (alive.contains(popup) && !stage.popups.containsKey(popup)) {
                    stage.popups.put(popup, loginHold.guard(entry.userId, popup));
                }
            }
            // 팝업의 최상위가 사이트와 다른 등록 도메인으로 갔으면 계정 단계를 거친 것이다
            watch.accountStep(pages.stream().anyMatch(page -> stage.popups.containsKey(page.id()) && !site(page.url()).isEmpty()
                && !site(page.url()).equals(entry.site)));
            stage.accountStep |= watch.accountStep();
            long now = System.nanoTime();
            for (CdpTarget page : pages) {
                if (!page.id().equals(entry.tab.tab()) && !stage.popups.containsKey(page.id())) {
                    continue;
                }
                String pageSite = site(page.url());
                Seen last = seen.get(page.id());
                if (last == null || !last.site().equals(pageSite)) {
                    seen.put(page.id(), new Seen(pageSite, now));
                    continue;
                }
                if (now - last.since() < timing.stable().toNanos() || pageSite.isEmpty() || (page.id().equals(entry.tab.tab()) && pageSite.equals(entry.site))) {
                    continue;
                }
                if (!pageSite.equals(entry.site)) {
                    return account(entry, page, pageSite, browser.browser().id(), count);
                }
                if (!stage.accountStep) {
                    // 계정 단계 없이 사이트 도메인에 남은 팝업이다. 간편 로그인이 아니라 그 탭의 단계를 카드가 보인다
                    stage.account = new LoginTab(page.id(), WebHosts.host(page.url()), () -> {
                    }, null);
                    stage.accountSite = entry.site;
                    stage.sameSite = true;
                    entry.progress = driver.progress(entry.userId, stage.account.loginHost(), Optional.empty(), 0, Set.of());
                    return driver.judge(entry.userId, stage.account, entry.progress);
                }
            }
            if (stage.accountStep) {
                Optional<Judged> returned = end.reached(entry, pages);
                if (returned.isPresent()) {
                    return returned.get();
                }
            }
        }
        log.info("provider login account tab not found site={}", entry.site);
        return new Judged(LoginStep.UNKNOWN, null, entry.progress);
    }


    /** 계정 로그인 탭을 정하고 캐시와 서비스 워커 없이 새로 고친 뒤 판정한다. 넣을 수 있는 계정 사이트 저장값이 있으면 넣는다. */
    private Judged account(LoginEntry entry, CdpTarget page, String accountSite, Long browserId, boolean count) {
        ProviderStage stage = entry.provider;
        String host = WebHosts.host(page.url());
        BrowserUsageHandle hold = loginHold.hold(entry.userId, browserId, site -> LoginSites.cookieDomain(site, host));
        stage.account = new LoginTab(page.id(), host, hold, page.url());
        stage.accountSite = accountSite;
        entry.progress = driver.progress(entry.userId, host, Optional.empty(), 0, Set.of());
        if (!driver.reopen(entry.userId, stage.account)) {
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        Judged judged = accountRule(driver.judge(entry.userId, stage.account, entry.progress));
        log.info("provider login account tab site={} step={}", accountSite, judged.step());
        if (!fields(judged)) {
            return judged.step() == LoginStep.DONE ? afterFill(entry, judged) : pickAccount(entry, judged, count);
        }
        return fillAccount(entry, judged, count);
    }


    /**
     * 판정 식이 로그인 호스트를 벗어났다고 본 계정 로그인 탭({@code LEFT})을 계정 단계의 끝({@code DONE})으로 읽는다. 간편 로그인의 팝업이 계정 사이트를 떠난
     * 것을 보는 규칙이라 이 클래스에만 남긴다. 사이트 자체 로그인의 끝은 판단이 정한다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」).
     */
    static Judged accountRule(Judged judged) {
        return judged.step() == LoginStep.LEFT ? new Judged(LoginStep.DONE, judged.form(), judged.progress(), judged.submitted()) : judged;
    }


    /** 판정이 계정 로그인 칸(아이디와 비밀번호나 아이디)의 화면인가. */
    private static boolean fields(Judged judged) {
        return judged.form() != null && (judged.step() == LoginStep.CREDENTIALS || judged.step() == LoginStep.USERNAME);
    }


    /**
     * 계정 로그인 칸이 아닌 계정 로그인 탭을 판단해, 로그인한 적 있는 조합의 계정 고르기면 서버가 맞는 항목을 고르고({@link AccountPicks}) 끝을 기다린다. 고른
     * 뒤 계정 로그인 칸이 나오면(로그아웃된 계정) 저장값으로 넣는다. 고르지 않은 계정 고르기와 동의 화면은 그 단계로 멈춘다. 다른 방식으로 넘어가지 않는다(설계
     * 「PR9 저장한 방식으로 바로 로그인」 의 결과 표). 판단이 없으면 지금 판정 그대로다.
     */
    private Judged pickAccount(LoginEntry entry, Judged judged, boolean count) {
        LoginTab account = entry.provider.account;
        // 계정 탭이 로그인 뒤 유지 질문이면 먼저 누르고 다시 판단한다(login-keep 설계 「길마다 켜는 자리」). 켠 사이트는 제공자의 등록 도메인이다
        return switch (picks.afterAccountTab(entry, account.tab(), fill.keepSteps(entry, account, fill.judgeNow(entry, account.tab())))) {
            case CONSENT -> new Judged(LoginStep.CONSENT, judged.form(), entry.progress);
            case ACCOUNT -> new Judged(LoginStep.ACCOUNT, judged.form(), entry.progress);
            case OTHER -> judged;
            case PRESSED -> {
                Judged after = accountRule(driver.settle(entry.userId, account, entry.progress));
                yield fields(after) ? fillAccount(entry, after, count) : afterFill(entry, after);
            }
        };
    }


    /** 계정 로그인 칸에 넣을 수 있는 계정 사이트 저장값이 있으면 넣고 끝을 본다. 넣지 않으면 그 판정 그대로이고 카드가 칸을 보인다. */
    private Judged fillAccount(LoginEntry entry, Judged judged, boolean count) {
        String accountSite = entry.provider.accountSite;
        Optional<ProviderFill> filled = fill.provider(entry, judged.form(), judged.step(), count);
        if (filled.isEmpty()) {
            return judged;
        }
        Judged last = null;
        try {
            // 팝업이 스스로 닫히면 넣은 직후의 판정은 알 수 없음이다. 사이트로 돌아왔는지 본 뒤에 작업 기록의 결과를 채운다
            Judged result = afterFill(entry, filled.get().judged());
            // 원래 사이트가 남은 단계에서 거부했더라도 계정 사이트의 저장값이 거부된 것은 아니다
            last = entry.provider.returned != null && result.step() != LoginStep.DONE
                ? new Judged(LoginStep.UNKNOWN, null, result.progress(), result.submitted()) : result;
            SavedLoginFill.confirmed(entry, fill.result(entry.userId, accountSite, last), last);
            return result;
        } finally {
            fill.finishProvider(filled.get(), last);
        }
    }


    /** 계정 단계가 끝나고 사이트로 돌아온 화면이 그대로일 때까지 기다린다. 상한을 넘으면 알 수 없음이다. */
    private Judged awaitEnd(LoginEntry entry, long deadline) {
        End end = new End();
        while (System.nanoTime() < deadline) {
            sleep(timing.poll());
            List<CdpTarget> pages = driver.loginPages(entry.userId, entry.tab.tab());
            if (accountEnded(entry.provider, pages)) {
                Optional<Judged> returned = end.reached(entry, pages);
                if (returned.isPresent()) {
                    return returned.get();
                }
            }
        }
        return new Judged(LoginStep.UNKNOWN, null, entry.progress);
    }


    /**
     * 계정 단계가 끝났는가. 계정 로그인 탭이 없으면 계정 단계가 있었는지, 있으면 그 탭이 닫혔거나 계정 사이트 밖으로 나갔는지다(설계 「끝」 의 조건 1).
     * 새 문서로 바뀌는 중이라 호스트가 없는 주소는 아직 나가지 않은 것으로 본다.
     */
    private static boolean accountEnded(ProviderStage stage, List<CdpTarget> pages) {
        if (stage.account == null) {
            return stage.accountStep;
        }
        return pages.stream().filter(page -> page.id().equals(stage.account.tab())).findFirst()
            .map(page -> WebHosts.host(page.url())).map(host -> !host.isEmpty() && !LoginSites.belongs(host, stage.accountSite)).orElse(true);
    }


    /** 등록 도메인이다. 공개 접미사 아래가 아니면 호스트 그대로, 호스트가 없으면 빈 글이다. */
    private static String site(String url) {
        String host = WebHosts.host(url);
        return LoginSites.site(host).orElse(host);
    }


    private static long deadline(Duration limit) {
        return System.nanoTime() + limit.toNanos();
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("provider login wait interrupted", ex);
        }
    }


    /** 후보 탭의 사이트와 그 사이트로 처음 본 때다. */
    private record Seen(String site, long since) {
    }


    /** 원래 사이트의 화면을 모델에 넘긴 결과다. 계정 단계 판단이나 로그인 칸 유무로 완료를 정하지 않는다. */
    private Judged judgeReturned(LoginEntry entry, LoginForm form) {
        if (form == null || !form.https() || !LoginSites.belongs(form.host(), entry.site)) {
            return new Judged(LoginStep.UNKNOWN, null, entry.progress);
        }
        LoginStep step = SavedLoginFill.stepOf(entry, fill.judgeNow(entry, entry.working().tab())
            .filter(result -> result.digest().https() && LoginSites.belongs(result.digest().host(), entry.site)), true);
        return new Judged(step, form, entry.progress);
    }


    /** 계정 단계에서 원래 사이트 화면으로 돌아온 탭을 카드의 판단과 조작 대상으로 바꾼다. */
    private Judged returnToSite(LoginEntry entry, CdpTarget page, LoginForm form) {
        if (entry.watch != null) {
            entry.watch.run();
            entry.watch = null;
        }
        entry.stopDialogs();
        LoginTab returned = page.id().equals(entry.tab.tab()) ? entry.tab
            : new LoginTab(page.id(), form.host(), () -> {
            }, page.url());
        LoginForm.Progress fresh = driver.progress(entry.userId, returned.loginHost(), Optional.empty(), 0, Set.of());
        if (entry.provider.returned == null) {
            entry.returnedTo(returned, fresh);
        } else {
            entry.provider.returned = returned;
            entry.progress = fresh;
        }
        return judgeReturned(entry, form);
    }


    /** 원래 사이트의 문서가 안정되었는지만 확인한다. 로그인 여부는 화면을 읽은 모델이 정한다. */
    private final class End {
        private String tab;
        private double origin;
        private long since;


        Optional<Judged> reached(LoginEntry entry, List<CdpTarget> pages) {
            ProviderStage stage = entry.provider;
            for (CdpTarget page : pages) {
                boolean siteTab = page.id().equals(entry.tab.tab()) || stage.popups.containsKey(page.id());
                if (!siteTab || !LoginSites.belongs(WebHosts.host(page.url()), entry.site)) {
                    continue;
                }
                Optional<LoginForm> form = driver.inspect(entry.userId, page.id());
                if (form.isEmpty() || !form.get().https()) {
                    continue;
                }
                // 같은 문서에 머문 로그인 탭보다 사이트로 돌아온 팝업을 먼저 본다
                if (page.id().equals(entry.tab.tab()) && form.get().timeOrigin() == stage.pressOrigin
                    && pages.stream().anyMatch(other -> stage.popups.containsKey(other.id()) && LoginSites.belongs(WebHosts.host(other.url()), entry.site))) {
                    continue;
                }
                long now = System.nanoTime();
                if (!page.id().equals(tab) || form.get().timeOrigin() != origin) {
                    tab = page.id();
                    origin = form.get().timeOrigin();
                    since = now;
                    return Optional.empty();
                }
                if (now - since >= timing.ended().toNanos()) {
                    return Optional.of(returnToSite(entry, page, form.get()));
                }
                return Optional.empty();
            }
            tab = null;
            return Optional.empty();
        }
    }
}
