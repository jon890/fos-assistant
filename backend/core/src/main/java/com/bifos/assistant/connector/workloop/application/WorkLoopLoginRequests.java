package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangePlan;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Duration;
import com.bifos.assistant.connector.action.application.port.SiteChangeRequests;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.application.port.ServiceConnectResumes;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.application.dto.SiteChangeTarget;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.time.Clock;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.ObjectProvider;

/** 새 로그인 전에 다른 사이트 로그인만 기다리는 일을 찾아 선택 카드로 넘긴다. */
@Service
@RequiredArgsConstructor
public class WorkLoopLoginRequests implements SiteChangeRequests {

    /** 카드 없이 로그인된 사이트로 바꿨을 때 비서에게만 보내는 글이다. 사용자 메시지로 저장하지 않는다. */
    private static final String ALREADY_SIGNED_IN = "사용자가 로그인할 사이트를 %s 로 바꾸기로 골랐다. 이미 로그인된 것으로 보여 로그인 카드는 띄우지 않았다. "
        + "열어 둔 탭의 화면을 다시 읽고 맡은 일을 이어 간다. 앞에서 읽은 화면과 요소 번호는 오래됐으니 쓰지 않는다. 다시 읽은 화면이 로그인을 요구하면 로그인이 필요하다고 다시 알린다.";
    /** 연결하려고 바꾼 사이트의 화면에 로그인 칸이 없었을 때 비서에게만 보내는 글이다. 연결 확인은 연결 도구만 하므로 그 도구를 다시 부르게 한다. */
    private static final String CONNECT_AGAIN = "사용자가 연결할 사이트를 %s 로 바꾸기로 골랐다. 열어 둔 탭에 로그인 칸이 보이지 않아 로그인 카드는 띄우지 않았다. "
        + "service_connect 를 url=그 사이트의 로그인 주소, then=%s 로 다시 불러 연결을 마친다. 앞에서 읽은 화면과 요소 번호는 오래됐으니 쓰지 않는다. 연결을 확인하기 전에는 연결됐다고 말하지 않는다.";
    /** 연결한 뒤 할 일이 남았을 때만 {@link #CONNECT_AGAIN} 에 덧붙인다. */
    private static final String THEN_WORK = " 도구가 이미 로그인됐거나 연결됐다고 답해도 거기서 끝내지 않고 맡은 일을 이어 간다.";
    /** 바꾼 사이트에 써 보지 않은 저장한 로그인이 있을 때 비서에게만 보내는 글이다. */
    private static final String SAVED_LOGIN = "사용자가 로그인할 사이트를 %s 로 바꾸기로 골랐다. 로그인 카드는 띄우지 않았다. " + BrowserLoginRequests.USE_SAVED + " 로그인한 뒤 맡은 일을 이어 간다.";

    private final Subtasks work;
    private final DelegatedAsks asks;
    private final SubtaskOfferWaits offers;
    private final ReloginGate gate;
    private final AppUserRepository users;
    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final BrowserLogins logins;
    private final CardLoginFinish loginFinish;
    private final ConnectorActionBodies bodies;
    private final SiteChanges changes;
    private final ConnectorHandoffs handoffs;
    private final WorkLoopSiteChanges workChanges;
    private final ObjectProvider<BrowserLoginRequests> loginRequests;
    private final ObjectProvider<ServiceConnectResumes> connections;
    private final WorkLoopLoginWaits loginWaits;
    private final ConnectorHandoffRepository handoffRows;
    private final Clock clock;
    private final BrowserHumanCharge charge;
    private final LoginPages pages;
    private final ConversationNotices notices;
    private final CardBrowserKeys keys;
    private final ObjectProvider<HandoffLoginContinuation> continuation;
    private final YieldedLoginCards yields;


    @Override
    public Optional<UUID> offer(CurrentUser user, AgentExecution origin, String site, String tabId, String guide, ServiceConnectArgs connect,
        boolean siteBlocked) {
        if (origin.conversationId() == null) {
            return Optional.empty();
        }
        if (!origin.userId().equals(user.id()) || protectedScreen(user.id())) {
            throw BrowserLogins.busy();
        }
        if (!gate.enterExpiry(user.id())) {
            throw BrowserLogins.busy();
        }
        try {
            return work.locked(user.id(), now -> {
                users.findByIdForUpdate(user.id()).orElseThrow(BrowserLogins::busy);
                var conflicts = conflicts(user, site);
                var targets = conflicts.stream().flatMap(a -> waiting(a).stream()).toList();
                if (!targets.isEmpty()) {
                    return Optional.of(changes.offer(origin, site, tabId, guide, targets, connect, siteBlocked));
                }
                for (var card : conflicts) {
                    close(card, HandoffOutcome.STOPPED, null, !Objects.equals(tabId, card.handoff().tab()));
                }
                return Optional.empty();
            });
        } finally {
            gate.leaveExpiry(user.id());
        }
    }


    @Override
    public void loggedIn(CurrentUser user, String site) {
        if (site == null || site.isBlank()) {
            return;
        }
        boolean reserved = gate.enterExpiry(user.id());
        try {
            work.locked(user.id(), now -> {
                users.findByIdForUpdate(user.id()).orElseThrow(BrowserLogins::busy);
                var current = charge.read(user.id());
                if (current.startedAt() != null) {
                    boolean defer = !reserved || protectedScreen(user.id());
                    handoffRows.findOpenHandoffsSince(user.id(), current.startedAt()).stream()
                        .filter(a -> a.handoff().need() == HandoffNeed.LOGIN && a.status() == null)
                        .filter(a -> loginSite(a).filter(site::equals).isPresent())
                        .forEach(a -> {
                            // 카드의 로그인 탭이 다른 사이트로 열렸을 수 있다. 성공은 카드의 사이트에 로그인했을 때만 적는다
                            boolean onCardSite = LoginReopens.loggedInTo(a, site);
                            if (!defer) {
                                close(a, HandoffOutcome.DONE, null, false);
                                if (onCardSite) {
                                    handoffRows.confirmClosedLogin(a.id(), user.id());
                                }
                            } else if (onCardSite) {
                                handoffRows.confirmLogin(a.publicId(), user.id());
                            }
                        });
                }
                return true;
            });
        } finally {
            if (reserved) {
                gate.leaveExpiry(user.id());
            }
        }
    }


    private Optional<String> loginSite(ConnectorAction card) {
        card.attachOpener(bodies);
        return logins.site(keys.of(card), card.publicId()).or(() -> ServiceConnectArgs.loginSiteOf(card));
    }


    private void close(ConnectorAction card, HandoffOutcome outcome, UUID replacement, boolean releaseTab) {
        if (handoffRows.closeLogin(card.id(), card.userId(), card.loginActivityAt(), clock.instant(), outcome, replacement) != 1) {
            throw BrowserLogins.busy();
        }
        handoffs.finishClosed(card, releaseTab, outcome);
    }


    private boolean protectedScreen(Long userId) {
        var current = charge.read(userId);
        return current.approved() || current.human() && current.activeAt() != null
            && current.activeAt().isAfter(clock.instant().minus(Duration.ofMinutes(10)));
    }


    private List<ConnectorAction> conflicts(CurrentUser user, String site) {
        var current = charge.read(user.id());
        if (current.startedAt() == null) {
            throw BrowserLogins.busy();
        }
        return handoffRows.findOpenHandoffsSince(user.id(), current.startedAt()).stream()
            // 새 부탁에 자리를 내준 카드는 새 카드가 뜬 뒤에 닫는다
            .filter(action -> action.handoff().need() == HandoffNeed.LOGIN && !yields.yielded(action))
            .filter(action -> {
                if (action.status() == ActionStatus.EXECUTING || action.status() == ActionStatus.WAITING) {
                    throw BrowserLogins.busy();
                }
                return !site.equals(loginSite(action).orElseThrow(BrowserLogins::busy));
            })
            .toList();
    }


    private List<SiteChangeTarget> waiting(ConnectorAction card) {
        var result = new ArrayList<SiteChangeTarget>();
        target(card).ifPresent(result::add);
        for (var row : subtasks.loginFollowers(card.userId(), card.publicId(), card.originExecutionId())) {
            if (!otherWait(card, row) && result.stream().noneMatch(target -> target.subtaskId().equals(row.id()))) {
                result.add(new SiteChangeTarget(card.publicId(), row.id(), row.currentExecutionId(), row.updatedAt(), texts.name(row)));
            }
        }
        return result;
    }


    private Optional<SiteChangeTarget> target(ConnectorAction action) {
        AgentExecution execution = executions.findById(action.originExecutionId())
            .filter(e -> action.userId().equals(e.userId()) && Objects.equals(action.conversationId(), e.conversationId()))
            .orElseThrow(BrowserLogins::busy);
        if (execution.subtaskId() == null) {
            return Optional.empty();
        }
        var row = subtasks.findById(execution.subtaskId()).filter(s -> action.userId().equals(s.userId())).orElseThrow(BrowserLogins::busy);
        if (row.status().terminal() || !handoffRows.inCurrentAttempt(row.id(), execution.id())) {
            return Optional.empty();
        }
        if (row.status() != SubtaskStatus.PAUSED) {
            throw BrowserLogins.busy();
        }
        return otherWait(action, row) ? Optional.empty()
            : Optional.of(new SiteChangeTarget(action.publicId(), row.id(), row.currentExecutionId(), row.updatedAt(), texts.name(row)));
    }


    private boolean otherWait(ConnectorAction action, DelegatedSubtask row) {
        return asks.asking(List.of(row)) || offers.of(row.id(), row.updatedAt()).human()
            || handoffRows.findOfSubtask(row.id()).stream().filter(a -> !a.id().equals(action.id()))
                .anyMatch(a -> a.status() == ActionStatus.EXECUTING || a.status() == ActionStatus.WAITING
                    || a.status() == ActionStatus.PENDING && (a.expiresAt() == null || a.expiresAt().isAfter(clock.instant()))
                    || a.status() == ActionStatus.UNKNOWN && a.acknowledgedAt() == null
                    || a.handoff() != null && a.handoff().need() != null && a.handoff().closedAt() == null);
    }


    /** 요청한 줄이 이미 끝났거나 새 시도로 바뀌었다면 이전 선택으로 로그인을 시작하지 않는다. */
    private boolean currentAttempt(AgentExecution origin) {
        return origin.subtaskId() == null || subtasks.findById(origin.subtaskId())
            .filter(row -> row.userId().equals(origin.userId()) && !row.status().terminal() && handoffRows.inCurrentAttempt(row.id(), origin.id())).isPresent();
    }


    /** 새 대상이 생기면 앞선 동의를 옮기지 않는다. 이미 끝난 대상은 건너뛴다. */
    public boolean accept(CurrentUser user, AgentExecution origin, SiteChangePlan plan, UUID choiceId) {
        if (!currentAttempt(origin) || protectedScreen(user.id())) {
            return false;
        }
        var conflicts = conflicts(user, plan.site());
        var current = conflicts.stream().flatMap(a -> waiting(a).stream()).toList();
        if (!plan.targets().containsAll(current)) {
            changes.offer(origin, plan.site(), plan.tabId(), plan.guide(), current, plan.connect(), plan.siteBlocked());
            return false;
        }
        if (current.isEmpty()) {
            return true;
        }
        var ids = current.stream().map(SiteChangeTarget::subtaskId).toList();
        var first = actions.findByPublicId(current.getFirst().handoffId()).orElseThrow(BrowserLogins::busy);
        var stopped = workChanges.stop(first, ids, clock.instant()).stream().flatMap(group -> group.subtaskIds().stream()).toList();
        if (!stopped.containsAll(ids)) {
            throw BrowserLogins.busy();
        }
        for (var action : conflicts) {
            if (plan.targets().stream().anyMatch(target -> target.handoffId().equals(action.publicId()))) {
                close(action, HandoffOutcome.STOPPED, choiceId, !Objects.equals(plan.tabId(), action.handoff().tab()));
            }
        }
        notices.save(origin.conversationId(), "로그인할 사이트를 바꿔 이전 로그인을 기다리던 일을 그만뒀어요.").ifPresent(saved -> TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                notices.publish(origin.conversationId(), saved);
            }
        }));
        return true;
    }


    boolean alreadyRequested(CurrentUser user, AgentExecution origin, SiteChangePlan plan) {
        return plan.connect() == null ? loginRequests.getObject().existingAt(user, origin.id(), plan.site()).isPresent()
            : connections.getObject().hasConnect(user, origin, plan.site());
    }


    /** 저장한 탭이 다른 사이트로 바뀌었으면 그 화면에서 인증하지 않는다. */
    public void resume(CurrentUser user, AgentExecution origin, SiteChangePlan plan) {
        String site = plan.site();
        String tabId = plan.tabId();
        if (!currentAttempt(origin) || protectedScreen(user.id()) || pages.read(BrowserTurnKeys.browser(origin), tabId)
            .filter(page -> site.equals(LoginSites.site(page.host()).orElse(page.host()))).isEmpty()) {
            throw BrowserLogins.busy();
        }
        LoginCardResult result = plan.connect() == null
            ? loginRequests.getObject().requestLoginAt(user, origin.id(), tabId, site, plan.guide(), plan.siteBlocked())
            : connections.getObject().resumeConnect(user, origin, tabId, plan.connect(), plan.guide(), plan.siteBlocked());
        if (result.is(BrowserLoginRequests.CLOSED) || result.is(BrowserLoginRequests.NO_CONVERSATION)) {
            throw new ApiException(ErrorCode.PLAN_CHANGED, "login request changed");
        }
        if (result.is(BrowserLoginRequests.NOT_OPENED)) {
            // 로그인 화면까지 들어가지 못해 카드가 없다. 실패로 알려야 사용자에게 로그인을 다시 요청하라는 안내가 보인다
            throw new ApiException(ErrorCode.PLAN_CHANGED, "login screen not opened");
        }
        if (origin.subtaskId() == null) {
            // 하위 작업은 주기 점검이 이어 가지만, 대화의 비서는 선택 카드를 띄우며 답을 마쳤다. 이어 줄 카드가 없으므로 여기서 깨운다
            withoutCard(plan, result).ifPresent(text -> continuation.getObject().continueQuietly(user, origin.conversationId(), origin.id(), text));
        }
    }


    /** 카드 없이 끝나 비서를 깨워야 하면 비서에게 줄 글이다. 카드를 띄웠거나 더 할 일이 없으면 빈 값이다. */
    private static Optional<String> withoutCard(SiteChangePlan plan, LoginCardResult result) {
        ServiceConnectArgs connect = plan.connect();
        if (connect != null && result.is(ServiceConnectRequests.NOT_LOGIN_PAGE)) {
            return Optional.of(CONNECT_AGAIN.formatted(plan.site(), connect.then()) + (connect.then() ? THEN_WORK : ""));
        }
        if (result.is(BrowserLoginRequests.SAVED_LOGIN)) {
            return Optional.of(SAVED_LOGIN.formatted(plan.site()));
        }
        return result.is(BrowserLoginRequests.NOT_LOGIN) ? Optional.of(ALREADY_SIGNED_IN.formatted(plan.site())) : Optional.empty();
    }


    @Override
    public boolean replaceSameSite(CurrentUser user, ConnectorAction earlier, ConnectorAction replacement) {
        if (earlier.handoff() == null || replacement.publicId() == null) {
            return false;
        }
        if (!user.id().equals(earlier.userId()) || !user.id().equals(replacement.userId()) || !gate.enterExpiry(user.id())) {
            return false;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                gate.leaveExpiry(user.id());
            }
        });
        users.findByIdForUpdate(user.id()).orElseThrow(BrowserLogins::busy);
        var targets = waiting(earlier);
        if (protectedScreen(user.id()) || loginWaits.move(user.id(), targets, replacement.publicId(), replacement.originExecutionId()) != targets.size()) {
            return false;
        }
        // 진행 기록은 카드를 마무리하며 지워지므로 먼저 읽는다
        boolean remembered = loginFinish.siteBlocked(keys.of(earlier), earlier.publicId());
        if (handoffRows.closeLogin(earlier.id(), user.id(), earlier.loginActivityAt(), clock.instant(), HandoffOutcome.SUPERSEDED, replacement.publicId()) != 1) {
            return false;
        }
        keepBlocked(user, earlier, replacement, remembered);
        return handoffs.finishClosed(earlier, !Objects.equals(earlier.handoff().tab(), replacement.handoff().tab()), HandoffOutcome.SUPERSEDED);
    }


    /** 사이트가 막은 로그인을 새 카드가 대신해도 막힘을 잃지 않는다. 앞 카드를 닫은 뒤에 읽어, 닫기 직전에 적힌 막힘도 본다. */
    private void keepBlocked(CurrentUser user, ConnectorAction earlier, ConnectorAction replacement, boolean remembered) {
        if (remembered || LoginCardDispatch.BLOCKED.equals(handoffRows.loginDispatch(earlier.id()))) {
            handoffRows.blockLogin(replacement.publicId(), user.id());
        }
    }
}
