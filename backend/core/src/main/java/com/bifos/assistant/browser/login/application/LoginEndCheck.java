package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.BrowserCurrentScreen;
import com.bifos.assistant.browser.login.application.dto.EndCheckVerdict;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.JudgeKeys;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 같은 호스트에 머무는 로그인의 끝 확인이다(docs/features/browser/in-chat-login/design.md 의 「PR8 로그인 끝」, 설계 DECISION40, 스펙 DECISION71).
 *
 * <p>판단이 끝이라고 본 로그인 탭이 처음 로그인 호스트 밖이면 끝이다. 머물면 로그인 잠금이 지키는 탭을 하나 더 열어 로그인 탭의 처음 주소를 캐시 없이 다시
 * 열고, 그 화면과 로그인 탭 화면을 함께 판단한다. 처음 주소가 로그인 칸 없는 서비스 화면이면 끝이다. 확인 탭은 판단 결과와 상관없이 바로 닫고, 닫힌 것을 확인하지 못하면 지킴을 쥔 채 다음 점검에서 다시 닫는다. 결과는
 * 로그인 탭 화면의 지문마다 진행 기록의 판단 자리에 한 번만 두고, 호출 상한(20번)에 함께 센다. 처음 주소가 없거나, 확인 탭을 열지 못하거나, 판단이
 * 실패하면 끝이 아니고 사람이 "로그인을 마쳤어요" 를 누른다. 주소와 화면 글은 로그에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginEndCheck {

    /** 다른 판단이 끝나기를 기다리는 상한이다. 판단 실행의 상한(20초)보다 조금 길다. */
    private static final Duration WAIT = Duration.ofSeconds(25);
    private static final String KEY = "end:";
    /** 닫기를 확인하지 못한 확인 탭이다. 탭 번호가 열쇠다. */
    private final Map<String, CheckTab> unclosed = new ConcurrentHashMap<>();

    private final BrowserTabControl tabs;
    private final BrowserCurrentScreen screens;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserLoginDriver driver;
    private final LoginElements elements;
    private final LoginJudge judge;
    private final BackgroundTasks tasks;
    private final Clock clock;


    /**
     * 다시 로그인이 끝 확인을 지금 받는다. 다른 판단이 돌면 끝나기를 기다린다.
     *
     * @param login 끝이라고 본 로그인 탭(간편 로그인이면 계정 로그인 탭이 아닌 로그인 탭)의 판단
     */
    boolean confirm(LoginEntry entry, JudgeSlot.Result login) {
        if (left(entry, login)) {
            return true;
        }
        String key = KEY + JudgeKeys.of(login.digest(), entry.presses);
        Optional<JudgeSlot.Result> found = entry.judges.result(key);
        try {
            if (found.isEmpty()) {
                JudgeSlot.Start start = entry.judges.begin(key, clock.instant(), false);
                if (start == JudgeSlot.Start.RUNNING) {
                    entry.judges.await(key, WAIT);
                    start = entry.judges.begin(key, clock.instant(), false);
                }
                if (start == JudgeSlot.Start.STARTED) {
                    check(entry, LoginJudging.ask(entry, JudgeQuestion.END_CHECK), login, key);
                }
                found = entry.judges.result(key);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
        return found.map(JudgeSlot.Result::judgment).map(LoginEndCheck::ended).orElse(false);
    }


    /** 카드의 끝 확인이다. 결과가 없으면 뒤에서 시작하고 {@link EndCheckVerdict#PENDING} 이다. 호출 상한이면 끝이 아니다. */
    EndCheckVerdict card(LoginEntry entry, JudgeSlot.Result login) {
        if (left(entry, login)) {
            return EndCheckVerdict.DONE;
        }
        String key = KEY + JudgeKeys.of(login.digest(), entry.presses);
        Optional<JudgeSlot.Result> found = entry.judges.result(key);
        if (found.isPresent()) {
            return Optional.ofNullable(found.get().judgment()).map(LoginEndCheck::ended).orElse(false) ? EndCheckVerdict.DONE : EndCheckVerdict.NOT_DONE;
        }
        JudgeSlot.Start start = entry.judges.begin(key, clock.instant(), false);
        if (start == JudgeSlot.Start.LIMIT) {
            return EndCheckVerdict.NOT_DONE;
        }
        if (start == JudgeSlot.Start.STARTED) {
            // 가릴 값은 진행 기록의 잠금을 쥔 지금 복사한다. 뒤에서 도는 사이 카드가 닫혀 값이 지워져도 판단 요약에서 가린다
            LoginJudgeAsk ask = LoginJudging.ask(entry, JudgeQuestion.END_CHECK);
            try {
                tasks.start("login-end-check", () -> check(entry, ask, login, key));
            } catch (RuntimeException ex) {
                log.warn("로그인 끝 확인을 띄우지 못했다: failure={}", ex.getClass().getSimpleName());
                entry.judges.end(key, new JudgeSlot.Result(null, login.digest(), clock.instant()));
                return EndCheckVerdict.NOT_DONE;
            }
        }
        return EndCheckVerdict.PENDING;
    }


    /**
     * 로그인 탭이 로그인 호스트를 떠났는가. 떠났으면 끝 확인 없이 끝이다. 로그인 호스트는 진행이 기록한 호스트(값을 넣고 제출한 문서의 호스트)가 그 사이트
     * 아래면 그것이고, 아니면(제출 전, 간편 로그인의 계정 사이트) 로그인 탭의 처음 호스트다. 같은 등록 도메인의 다른 호스트에서 넣었으면 그 호스트에 남은
     * 화면을 끝으로 보지 않는다(설계 「PR9 값을 넣는 범위」).
     */
    private static boolean left(LoginEntry entry, JudgeSlot.Result login) {
        if (entry.tab == null) {
            return false;
        }
        String recorded = entry.progress.loginHost();
        String loginHost = recorded != null && LoginSites.belongs(recorded, entry.site) ? recorded : entry.tab.loginHost();
        return !login.digest().host().equals(loginHost);
    }


    /** 처음 주소 화면이 로그인 칸 없는 서비스 화면인가. 판단은 로그인 화면이 아니라고 보거나 끝이라고 본다. 로그인 뒤 유지 질문도 끝이다(login-keep 설계 DECISION13). */
    private static boolean ended(LoginJudgment judgment) {
        return !judgment.login() || judgment.stage() == JudgeStage.DONE || judgment.stage() == JudgeStage.KEEP_ASK;
    }


    /** 확인 탭을 열어 판단하고 결과를 판단 자리에 둔다. 던지지 않는다. */
    private void check(LoginEntry entry, LoginJudgeAsk ask, JudgeSlot.Result login, String key) {
        Optional<LoginJudgment> judged = Optional.empty();
        try {
            judged = startPage(entry).flatMap(start -> judge.judgeEnd(ask, login.digest(), start));
        } catch (RuntimeException ex) {
            log.warn("로그인 끝 확인 실패: site={}, failure={}", entry.site, ex.getClass().getSimpleName());
        } finally {
            entry.judges.end(key, new JudgeSlot.Result(judged.orElse(null), login.digest(), clock.instant()));
        }
        log.info("로그인 끝 확인: site={}, done={}", entry.site, judged.map(LoginEndCheck::ended).orElse(false));
    }


    /** 지킬 탭을 하나 더 열어 처음 주소를 다시 열고 그 화면 요약을 읽는다. 탭은 읽은 뒤 바로 닫는다. 열지 못하면 빈 값이다. */
    private Optional<LoginScreenDigest> startPage(LoginEntry entry) {
        LoginTab tab = entry.tab;
        Optional<RunningBrowser> running = tabs.running(entry.userId);
        if (tab == null || tab.startUrl() == null || running.isEmpty()) {
            return Optional.empty();
        }
        RunningBrowser browser = running.get();
        String created = null;
        BrowserUsageHandle guard = null;
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            created = screens.openTemporary(browser);
            guard = loginHold.guard(entry.userId, created);
            LoginTab check = new LoginTab(created, tab.loginHost(), guard, tab.startUrl());
            return driver.reopen(entry.userId, check) ? elements.digest(entry.userId, created) : Optional.empty();
        } finally {
            close(entry.userId, created, guard);
        }
    }


    /** 확인 탭을 닫는다. 닫힌 것을 확인했을 때만 지킴을 놓고, 아니면 지킴을 쥔 채 다음 점검에서 다시 닫는다. 던지지 않는다. */
    private void close(Long userId, String created, BrowserUsageHandle guard) {
        if (created == null) {
            return;
        }
        boolean gone = false;
        try {
            gone = driver.close(userId, created, Set.of());
        } catch (RuntimeException ex) {
            log.warn("로그인 끝 확인 탭을 닫지 못했다: failure={}", ex.getClass().getSimpleName());
        }
        if (gone) {
            unclosed.remove(created);
            if (guard != null) {
                guard.close();
            }
        } else {
            unclosed.put(created, new CheckTab(userId, guard));
        }
    }


    /** 닫힌 것을 확인하지 못한 확인 탭을 다시 닫는다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void retryClose() {
        unclosed.forEach((created, left) -> close(left.userId(), created, left.guard()));
    }


    /** 닫기를 확인하지 못한 확인 탭의 주인과 지킴이다. */
    private record CheckTab(Long userId, BrowserUsageHandle guard) {
    }
}
