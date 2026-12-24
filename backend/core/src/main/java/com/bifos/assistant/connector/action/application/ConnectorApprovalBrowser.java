package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 「내 브라우저」 를 쓰는 플러그인의 승인 줄을 승인하기 전에 그 카드를 만든 일의 브라우저를 켠다. 켜지 못하면 줄을 건드리지 않고
 * {@code CONNECTOR_BROWSER_UNAVAILABLE} 로 거절해 사람이 다시 승인할 수 있게 한다. 뜻은
 * {@code docs/features/browser/browser-cowork/spec.md} 의 REQ2 와 설계의 「PR1 승인할 때 브라우저를 켜지 못하면」 이 갖는다.
 *
 * <p>승인 트랜잭션보다 먼저 부른다. 켜기는 {@code start-timeout} 까지 걸려 그동안 DB 연결과 사용자 행 잠금을 쥐지 않게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorApprovalBrowser {

    /** 켜지 못한 까닭 가운데 잠시 뒤 다시 승인하면 풀릴 수 있는 것이다. 기능이 꺼진 {@code BROWSER_DISABLED} 는 그대로 둔다. */
    private static final Set<ErrorCode> UNAVAILABLE = Set.of(
        ErrorCode.BROWSER_CAPACITY,
        ErrorCode.BROWSER_START_FAILED,
        ErrorCode.BROWSER_BUSY,
        ErrorCode.BROWSER_STOP_FAILED,
        ErrorCode.BROWSER_NOT_FOUND);

    /** 요청 밖에서 계속 실행하는 승인이 차례를 쥐는 상한이다. 원고 저장 worker 의 저장보다 길다 */
    static final Duration HOLD_MAX = Duration.ofMinutes(15);
    /** 그 실행이 끝났는지 다시 보는 간격이다 */
    static final Duration HOLD_POLL = Duration.ofSeconds(5);

    private final ConnectorActionRepository actions;
    private final ConnectorCatalogCache catalog;
    private final UserBrowserService browsers;
    private final BrowserOwnership owners;
    private final BrowserQueuedApprovals queue;
    private final Clock clock;
    private final UserBrowserRevival revival;
    private final CardBrowserKeys keys;


    /**
     * 그 줄이 요청자의 기다리는 브라우저 플러그인 승인인가. 줄이 없거나 남의 것이거나 기다림이 아니거나 시간이 지났으면 거짓이고, 뒤의 승인 판정이 지금 응답을 그대로 낸다.
     *
     * @return 참이면 실행을 {@link #approveInTurn} 으로 한다. 그 안에서 브라우저를 켠다
     * @throws ApiException 그 일의 브라우저를 사람이 넘겨받아 쓰고 있으면 {@code CONNECTOR_BROWSER_HELD}(spec DECISION26)
     */
    public boolean require(CurrentUser user, UUID actionId) {
        Optional<ConnectorAction> waiting = actions.findByPublicId(actionId)
            .filter(action -> Objects.equals(action.userId(), user.id()))
            .filter(action -> action.status() == ActionStatus.PENDING)
            .filter(action -> action.expiresAt() != null && action.expiresAt().isAfter(clock.instant()));
        if (waiting.isEmpty() || !usesBrowser(waiting.get().connectorId())) {
            return false;
        }
        // 돈이 걸린 승인이 사람의 조작과 엉키지 않게 승인을 쓰지 않는다. 줄은 기다림 그대로라 카드를 마친 뒤 다시 승인한다
        if (owners.human(keys.of(waiting.get()))) {
            throw new ApiException(
                ErrorCode.CONNECTOR_BROWSER_HELD, "the user browser is held by the person for this approval");
        }
        return true;
    }


    /** 자리를 받은 뒤 승인 트랜잭션보다 먼저 브라우저를 켜고 활동을 기록한다. */
    private void start(BrowserKey browserKey, UUID actionId) {
        try {
            revival.ensureUsable(browserKey, BrowserUse.AUTOMATION);
        } catch (ApiException ex) {
            if (!UNAVAILABLE.contains(ex.code())) {
                throw ex;
            }
            log.warn("browser unavailable for approval actionId={} code={}", actionId, ex.code());
            throw unavailable(ex);
        } catch (RuntimeException ex) {
            log.warn("browser unavailable for approval actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            throw unavailable(ex);
        }
        browsers.touch(browserKey);
    }


    /**
     * 승인 줄의 열쇠로 브라우저 차례를 청한다. 차례면 {@code run} 의 결과이고, 아니면 줄에 세워 차례가 올 때 새 스레드에서 {@code run} 을 부르고 비어
     * 있다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). {@code run} 은 그 줄이 아직 기다림인지 스스로 다시 본다.
     */
    public <T> Optional<T> inTurn(Long userId, UUID actionId, Supplier<T> run) {
        return inTurn(userId, actionId, run, () -> log.info("browser turn wait gave up for approval actionId={}", actionId));
    }


    /** 위와 같고, 너무 오래 기다려 포기하면 {@code onGaveUp} 을 부른다. 그 길의 "브라우저를 쓸 수 없음" 처리다. */
    public <T> Optional<T> inTurn(Long userId, UUID actionId, Supplier<T> run, Runnable onGaveUp) {
        return queue.enter(browserOf(userId, actionId), BrowserTurnKeys.action(actionId), run, onGaveUp);
    }


    /**
     * {@link #inTurn} 과 같고, 플러그인이 브라우저를 쓰면 {@code run} 전에 브라우저를 켠다. 줄에 섰으면 지금 승인 줄에 기다리는 모양을 붙여 낸다. 승인 단추의
     * 응답이다.
     *
     * @throws ApiException 켜지 못했으면 {@code CONNECTOR_BROWSER_UNAVAILABLE}, 기능이 꺼졌으면 {@code BROWSER_DISABLED}. 승인 줄은 기다림 그대로다
     */
    public ConnectorActionView approveInTurn(CurrentUser user, UUID actionId, Supplier<ConnectorActionView> run) {
        ConnectorAction action = actions.findByPublicId(actionId).orElseThrow(ConnectorActionDetails::notFound);
        return inTurn(user.id(), actionId, () -> {
            if (usesBrowser(action.connectorId())) {
                start(keys.of(action), actionId);
            }
            return run.get();
        }).orElseGet(() -> ConnectorActionDetails.view(action, ConnectorActionDetails.readManifest(catalog, action.connectorId()))
            .withBrowserQueue(queue(user.id(), actionId).orElse(null)));
    }


    /**
     * 차례를 쥐고 도는 승인 실행 안에서 부른다. 승인 줄이 요청 밖에서 계속 실행(원고 저장 worker)하는 동안 차례를 쥐고, 줄이 {@code EXECUTING} 에서 벗어나거나
     * {@link #HOLD_MAX} 가 지나면 놓는다. 기다림은 흐른 시간으로 센다.
     *
     * @param refresh 줄 상태를 보기 전마다 부른다. 실행의 결과를 받아 줄을 끝내는 길이다(원고 저장은 worker 에게 묻는다). 화면이 결과를 묻지 않아도 줄이 끝나게 한다.
     * 실패해도 다음 간격에 다시 부른다
     */
    public void holdWhileExecuting(Long userId, UUID actionId, Runnable refresh) {
        queue.handOff(browserOf(userId, actionId), BrowserTurnKeys.action(actionId), "browser-approval-hold", () -> {
            long until = System.nanoTime() + HOLD_MAX.toNanos();
            while (System.nanoTime() < until && refreshed(actionId, refresh) && executing(actionId)) {
                try {
                    Thread.sleep(HOLD_POLL.toMillis());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
    }


    /** 결과를 받아 본다. 실패는 경고만 남기고 상태 확인으로 넘어간다. 늘 참이다. */
    private static boolean refreshed(UUID actionId, Runnable refresh) {
        try {
            refresh.run();
        } catch (RuntimeException ex) {
            log.warn("approval execution refresh failed actionId={} kind={}", actionId, ex.getClass().getSimpleName());
        }
        return true;
    }


    private boolean executing(UUID actionId) {
        try {
            return actions.findByPublicId(actionId).map(action -> action.status() == ActionStatus.EXECUTING).orElse(false);
        } catch (RuntimeException ex) {
            // 읽지 못한 것은 끝난 것이 아니다. 실행은 계속 브라우저를 쓸 수 있으므로 차례를 쥔 채 다음 간격에 다시 읽는다. 상한은 그대로 센다
            log.warn("approval execution state read failed actionId={} kind={}", actionId, ex.getClass().getSimpleName());
            return true;
        }
    }


    /**
     * 그 승인 실행이 차례를 쥐고 도는 길 안이면 차례를 쥔 채 {@code task} 를 새 스레드로 넘기고 참이다. 아니면 아무것도 하지 않고 거짓이라 부른 쪽이 차례 없이
     * 돌린다.
     */
    public boolean continueInTurn(Long userId, UUID actionId, String name, Runnable task) {
        return queue.handOffIfRunning(browserOf(userId, actionId), BrowserTurnKeys.action(actionId), name, task);
    }


    /** 그 승인 실행이 지금 차례를 쥐고 도는가. {@link #continueInTurn} 으로 넘긴 일 안에서도 참이다. */
    public boolean inOwnTurn(Long userId, UUID actionId) {
        return queue.running(browserOf(userId, actionId), BrowserTurnKeys.action(actionId));
    }


    /** 그 승인 줄이 브라우저 차례를 기다리는 모양이다. */
    public Optional<BrowserQueueView> queue(Long userId, UUID actionId) {
        return queue.state(browserOf(userId, actionId), BrowserTurnKeys.action(actionId));
    }


    /**
     * 그 카드의 브라우저가 {@code since} 전부터 지금까지 켜져 있는가. 이어 가기는 그때 남긴 탭이 있어야 하므로 켜지 않고 묻기만 한다
     * (browser-cowork spec REQ9). 다시 켜졌거나 자리를 비운 브라우저에는 그 탭이 없다.
     */
    public boolean runningSince(ConnectorAction action, Instant since) {
        return browsers.get(keys.of(action)).filter(browser -> browser.runningSince(since)).isPresent();
    }


    /**
     * 그 일이 본 화면이 이제 없는가. 화면을 확인한 뒤 브라우저를 다시 켰거나 자리를 비웠으면 참이다. 브라우저를 쓰지 않는 플러그인은 늘 거짓이다.
     */
    public boolean screenPassedSince(BrowserKey browserKey, String connectorId, Instant observedAt) {
        return browsers.get(browserKey).map(browser -> browser.screenSince() != null && browser.screenSince().isAfter(observedAt))
            .orElseGet(() -> ControlPlaneActions.CONNECTOR_ID.equals(connectorId) || usesBrowser(connectorId));
    }


    /** {@link #screenPassedSince(BrowserKey, String, Instant)} 와 같고, 그 승인 줄을 만든 일의 브라우저를 본다. */
    public boolean screenPassedSince(ConnectorAction action, Instant observedAt) {
        return screenPassedSince(keys.of(action), action.connectorId(), observedAt);
    }


    /** 사람이 넘기기 카드로 그 일의 브라우저를 넘겨받아 쓰고 있는가. */
    public boolean held(BrowserKey browserKey) {
        return owners.human(browserKey);
    }


    public boolean held(ConnectorAction action) {
        return held(keys.of(action));
    }


    /**
     * 그 플러그인이 「내 브라우저」 를 쓰는가. 읽지 못하면 켜지 않고 지나간다. 그때는 이 판정이 없던 때처럼 실행이 중계에 닿을 때
     * 브라우저가 켜진다.
     */
    private boolean usesBrowser(String connectorId) {
        try {
            return catalog.find(connectorId).map(manifest -> manifest.ownerBrowser()).orElse(false);
        } catch (RuntimeException ex) {
            log.warn("connector {} catalog read failed: {}", connectorId, ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 그 승인이 쓰는 브라우저다. 차례를 쥐고 도는 동안은 DB 를 읽지 않아, 읽기가 실패해도 쥔 차례를 이어 간다. */
    private BrowserKey browserOf(Long userId, UUID actionId) {
        return queue.runningBrowser(BrowserTurnKeys.action(actionId)).filter(browserKey -> browserKey.userId().equals(userId))
            .orElseGet(() -> browserOfCard(userId, actionId));
    }


    private BrowserKey browserOfCard(Long userId, UUID actionId) {
        return actions.findByPublicId(actionId).filter(action -> Objects.equals(action.userId(), userId)).map(keys::of)
            .orElseGet(() -> new BrowserKey(userId, BrowserTurnKeys.action(actionId)));
    }


    private static ApiException unavailable(RuntimeException cause) {
        return new ApiException(
            ErrorCode.CONNECTOR_BROWSER_UNAVAILABLE, "the user browser could not be started for this approval", cause);
    }
}
