package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserApprovedRuns;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 「직접 할게요」 로 브라우저를 쥐고 「돌려주기」 로 놓는 잠금이다. 규칙은 {@code docs/features/browser/browser-cowork/design.md} 의 「PR3
 * 사람 잠금」 과 ADR-20261116 / browser-lock 이 갖는다.
 *
 * <p>잠금은 {@code user_browser.human_held_at} 이고 조건부 갱신으로만 쓴다. 쥔 동안 중계가 에이전트를 거절하도록 열린 중계 연결을
 * 등록받아 회수하는 순간 닫는다. 갱신은 연결을 닫기 전에 커밋한다. 회수한 대화는 알림을 고를 때만 쓰므로 메모리에 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserHumanHold {

    private final UserBrowserRepository browsers;
    private final BrowserApprovedRuns approvedRuns;
    private final BrowserAgentTabs agentTabs;
    private final Clock clock;
    private final PlatformTransactionManager transactions;
    private final BrowserLoginHold loginHold;
    private final ApplicationEventPublisher events;
    /** 브라우저마다 열린 중계 연결을 닫는 함수다. */
    private final Map<Long, Set<Runnable>> relays = new ConcurrentHashMap<>();
    /** 사용자마다 회수한 대화의 공개 번호다. 대화 밖에서 회수했으면 없다. */
    private final Map<Long, String> origins = new ConcurrentHashMap<>();
    /** 버전 때문에 껐다 켜는 동안 사람 잠금을 다음 켜기까지 유지할 사용자다. */
    private final Set<Long> kept = ConcurrentHashMap.newKeySet();


    /**
     * 사람이 브라우저를 쥔다. 이미 쥐었으면 그대로 성공이다.
     *
     * @param origin 대화 패널에서 회수했으면 그 대화의 공개 번호, 아니면 {@code null}
     * @throws ApiException 브라우저가 없으면 {@code BROWSER_NOT_FOUND}, 켜져 있지 않으면 {@code BROWSER_BUSY}, 브라우저를 쓰는 승인한 실행이
     * 도는 중이면 {@code BROWSER_APPROVAL_RUNNING}
     */
    public void takeOver(Long userId, String origin) {
        loginHold.exclusive(userId, () -> {
            takeOverExclusive(userId, origin);
            return null;
        });
    }


    private void takeOverExclusive(Long userId, String origin) {
        UserBrowser browser = owned(userId);
        if (heldNow(browser)) {
            return;
        }
        requireNoApprovedRun(userId);
        if (browser.humanHeldAt() != null) {
            // 끄기가 실패해 남은 지난 잠금이다. 비운 뒤 새로 쥔다
            write(() -> browsers.releaseHumanHold(browser.id()));
        }
        if (write(() -> browsers.holdByHuman(userId, UserBrowserStatus.RUNNING, clock.instant())) == 0) {
            if (heldNow(owned(userId))) {
                return;
            }
            throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser is not running");
        }
        // 잠그는 사이 승인이 실행을 시작했으면 승인 쪽을 살린다(설계의 「회수와 승인의 경쟁」)
        if (approvedRuns.running(userId)) {
            write(() -> browsers.releaseHumanHold(browser.id()));
            throw approvalRunning();
        }
        if (origin != null) {
            origins.put(userId, origin);
        } else {
            origins.remove(userId);
        }
        agentTabs.forget(browser.id());
        kick(browser.id());
        changed(userId);
        log.info("user browser taken over by human id={}", browser.id());
    }


    /**
     * 사람이 쥔 것을 놓는다. 읽은 쥔 시각과 같을 때만 비운다. 부르는 쪽({@code BrowserHandovers})이 사용자 잠금 안에서 부른다.
     *
     * @return 놓은 가져오기의 쥔 시각. 쥐지 않았거나 브라우저가 없으면 비어 있다
     */
    public Optional<Instant> giveBack(Long userId) {
        UserBrowser browser = browsers.findByUserId(userId).filter(UserBrowser::heldByHuman).orElse(null);
        if (browser == null) {
            return Optional.empty();
        }
        Instant heldAt = browser.humanHeldAt();
        origins.remove(userId);
        if (write(() -> browsers.releaseHumanHoldAt(browser.id(), heldAt)) > 0) {
            log.info("user browser given back id={}", browser.id());
        }
        changed(userId);
        return Optional.of(heldAt);
    }


    /** 끄기와 점검이 그 브라우저의 잠금을 푼다. */
    public void release(Long browserId, Long userId) {
        origins.remove(userId);
        kept.remove(userId);
        if (write(() -> browsers.releaseHumanHold(browserId)) > 0) {
            log.info("user browser human hold released id={}", browserId);
        }
        changed(userId);
    }


    /**
     * 사람이 쥔 브라우저를 버전 때문에 껐다 켤 때, 끈 직후 같은 사용자 잠금 구간에서 부른다. 다음 켜기가 사람 잠금을 다시 잡는다
     * (docs/features/browser/browser-service/design.md 의 DECISION13).
     */
    public void keepOnNextStart(Long userId) {
        kept.add(userId);
    }


    /** 다시 켜지 못했다. 유지하려던 표시를 지운다. */
    public void forgetKept(Long userId) {
        kept.remove(userId);
    }


    /**
     * 켜기가 줄을 {@code RUNNING} 으로 저장하기 직전에 같은 사용자 잠금 구간에서 부른다. 유지할 사용자면 아직 {@code STARTING} 인 줄에 사람
     * 잠금을 켜진 시각으로 적는다. 줄이 {@code RUNNING} 으로 저장되는 순간에 이미 사람이 쥔 상태라, 잠금 없이 줄을 읽으며 기다리던 비서 도구도
     * 그사이에 끼어들지 못한다. 그 저장이 실패하면 적은 시각은 다음 켜기의 시각보다 앞서 지난 잠금으로 남고, 쥔 것으로 보지 않는다.
     *
     * @param startedAt 켜기가 줄에 적을 켜진 시각
     */
    public void restoreKept(Long userId, Instant startedAt) {
        if (kept.remove(userId) && write(() -> browsers.holdByHuman(userId, UserBrowserStatus.STARTING, startedAt)) > 0) {
            log.info("user browser human hold kept across restart userId={}", userId);
        }
    }


    /** 사람이 그 사용자의 브라우저를 쥐고 있는가. */
    public boolean held(Long userId) {
        return browsers.findByUserId(userId).map(BrowserHumanHold::heldNow).orElse(false);
    }


    /** 사람이 쥐고 있으면 회수한 대화의 공개 번호다. 대화 밖에서 회수했거나 Control Plane 이 다시 떴으면 비어 있다. */
    public Optional<String> heldFrom(Long userId) {
        return Optional.ofNullable(origins.get(userId));
    }


    /**
     * 사람이 가져갈 때 멈출 것을 등록한다. 회수하면 {@code close} 를 부른다. 돌려받은 핸들을 닫으면 등록을 뺀다. 열린 중계 연결은 연결을 닫는 함수를, 비서의
     * 화면 조작은 그 조작의 번호로 브라우저 서비스에 멈춤을 보내는 함수를 등록한다. 회수가 그 함수를 기다리므로 오래 걸리는 일은 등록하는 쪽이 따로 띄운다.
     */
    public BrowserUsageHandle watch(Long browserId, Runnable close) {
        // 더하기를 같은 키의 맵 갱신 안에서 한다. 다른 연결이 마지막 감시를 빼며 집합을 맵에서 지우는 것과 엇갈려도 등록이 남는다
        relays.compute(browserId, (id, set) -> {
            Set<Runnable> open = set == null ? ConcurrentHashMap.newKeySet() : set;
            open.add(close);
            return open;
        });
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                relays.computeIfPresent(browserId, (id, set) -> {
                    set.remove(close);
                    return set.isEmpty() ? null : set;
                });
            }
        };
    }


    /** 그 브라우저의 열린 중계 연결을 닫는다. 넘기기 카드가 열려 사람 차지가 시작된 때 부른다(docs/features/browser/browser-lock/design.md). */
    public void closeRelays(Long browserId) {
        kick(browserId);
    }


    /** 주인이 바뀌었을 수 있다고 알린다. 실패해도 잠금은 그대로다. 다음 탭 확인과 훑기가 다시 읽는다. */
    private void changed(Long userId) {
        try {
            events.publishEvent(new BrowserOwnerChanged(userId));
        } catch (RuntimeException ex) {
            log.warn("browser owner changed event failed userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    private void kick(Long browserId) {
        Set<Runnable> open = relays.get(browserId);
        if (open == null) {
            return;
        }
        for (Runnable close : List.copyOf(open)) {
            try {
                close.run();
            } catch (RuntimeException ex) {
                log.debug("browser relay close failed id={} error={}", browserId, ex.getClass().getSimpleName());
            }
        }
    }


    /** 조건부 갱신 하나를 짧은 트랜잭션으로 커밋한다. 회수가 연결을 닫기 전에 잠금이 보여야 다시 붙는 연결을 거절한다. */
    private int write(Supplier<Integer> update) {
        Integer changed = new TransactionTemplate(transactions).execute(status -> update.get());
        return changed == null ? 0 : changed;
    }


    private void requireNoApprovedRun(Long userId) {
        if (approvedRuns.running(userId)) {
            throw approvalRunning();
        }
    }


    private static ApiException approvalRunning() {
        return new ApiException(ErrorCode.BROWSER_APPROVAL_RUNNING, "an approved browser run is in progress");
    }


    private static boolean heldNow(UserBrowser browser) {
        return browser.heldByHuman();
    }


    private UserBrowser owned(Long userId) {
        return browsers.findByUserId(userId)
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_NOT_FOUND, "no user browser"));
    }
}
