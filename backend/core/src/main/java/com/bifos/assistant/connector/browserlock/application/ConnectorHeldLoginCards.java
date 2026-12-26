package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin.State;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.port.HeldLoginCards;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 같은 대화의 앞 답이 띄운 로그인 카드가 새 글의 turn 을 막았는지 보고, 부탁받으면 그 자리를 넘긴다(docs/features/browser/browser-lock/design.md 의 "열린
 * 로그인 카드의 교체"). 같은 로그인을 다시 부탁한 것인지는 모델이 정하고, 여기서는 바꿔도 되는 카드인지만 본다.
 *
 * <p>카드를 여기서 닫지 않는다. 새 카드가 뜰 때 이미 있는 같은 사이트 카드 바꾸기가 앞 카드를 닫고 기다리던 일을 새 카드로 옮긴다. 새 화면을 열지 못하면 앞 카드가
 * 그대로 남는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorHeldLoginCards implements HeldLoginCards {

    /** 원격 화면을 마지막으로 만진 지 이만큼 안이면 사람이 로그인하는 중으로 본다. */
    static final Duration HANDS_ON = Duration.ofMinutes(1);

    private final BrowserHumanCharge charge;
    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;
    private final UnattendedOrigins unattended;
    private final ChatMessageRepository messages;
    private final ConnectorActionBodies bodies;
    private final CardBrowserKeys keys;
    private final CardLoginFinish finish;
    private final LoginPages pages;
    private final HandoffLogins logins;
    private final ReloginGate gate;
    private final YieldedLoginCards yields;
    private final BrowserTurns turns;
    private final ApplicationEventPublisher events;
    private final Clock clock;


    /** 막은 카드와 그 카드보다 나중에 온 사람의 새 글의 시각, 원격 화면의 마지막 입력 시각이다. */
    private record Held(ConnectorAction card, Instant askedAt, Instant inputAt) {
    }


    @Override
    public Optional<HeldLogin> find(Long userId, Long executionId, boolean replace) {
        return executions.findById(executionId).filter(caller -> userId.equals(caller.userId())).flatMap(caller -> find(caller, replace));
    }


    private Optional<HeldLogin> find(AgentExecution caller, boolean replace) {
        Optional<Instant> asked = askedAt(caller);
        if (asked.isEmpty()) {
            return Optional.empty();
        }
        if (!replace) {
            return held(caller, asked.get()).map(held -> view(held.card(), state(held)));
        }
        Long userId = caller.userId();
        // 카드에 값을 내거나 "다 했어요" 를 누르는 요청이 이 구간에 들어오지 못한다. 이미 도는 요청이 있으면 바꾸지 않는다
        if (!gate.enterExpiry(userId)) {
            return held(caller, asked.get()).map(held -> view(held.card(), State.CHECKING));
        }
        try {
            Optional<Held> held = held(caller, asked.get());
            if (held.isEmpty()) {
                return Optional.empty();
            }
            State state = state(held.get());
            if (state == State.OPEN) {
                handOver(held.get().card(), caller);
                state = State.REPLACED;
            }
            return Optional.of(view(held.get().card(), state));
        } finally {
            gate.leaveExpiry(userId);
        }
    }


    /** 그 카드의 자리를 새 turn 에 넘긴다. 로그인 탭과 잠금을 놓아야 새 turn 의 화면 도구가 "로그인 진행 중" 으로 거절되지 않는다. */
    private void handOver(ConnectorAction card, AgentExecution caller) {
        // 사람이 앞 화면에 적어 둔 값이 있을 수 있다. 새 답이 연 문서와 가릴 수 있게 지금 문서를 함께 남긴다
        double before = Optional.ofNullable(card.handoff().tab()).flatMap(tab -> pages.read(keys.of(card), tab)).map(LoginPage::document).orElse(0.0);
        yields.yieldTo(card, caller.treeRootId(), BrowserTurnKeys.browser(caller), before);
        finish.setAside(card.publicId());
        turns.handOver(caller.userId(), keys.of(card).work(), BrowserTurnKeys.of(caller));
        events.publishEvent(new BrowserOwnerChanged(caller.userId()));
        log.info("login card yielded handoffId={} executionId={}", card.publicId(), caller.id());
    }


    /** 사람의 새 글로 시작한 실행이면 그 글의 시각이다. 예약 작업, 이어 가기, 맡긴 일이면 빈 값이다. */
    private Optional<Instant> askedAt(AgentExecution caller) {
        if (caller.conversationId() == null || caller.subtaskId() != null || caller.parentExecutionId() != null || caller.delegationKey() != null
            || caller.unattended() || unattended.fromUnattendedWork(caller.id()) || questions.continuedFrom(caller.id()).isPresent()) {
            return Optional.empty();
        }
        return questions.messageIdOf(caller.id()).flatMap(messages::findById)
            .filter(message -> message.role() == MessageRole.USER && caller.userId().equals(message.senderUserId())
                && caller.conversationId().equals(message.conversationId()))
            .map(ChatMessage::createdAt);
    }


    /** 지금 브라우저를 붙잡은 것이 같은 대화의 로그인 카드 하나뿐이면 그 카드다. 결제, 승인처럼 다른 카드가 함께 붙잡았으면 빈 값이다. */
    private Optional<Held> held(AgentExecution caller, Instant askedAt) {
        HumanCharge now = charge.read(caller.userId());
        if (!now.human() || now.taken() || now.startedAt() == null) {
            return Optional.empty();
        }
        List<ConnectorAction> holding = handoffs.findOpenHandoffsSince(caller.userId(), now.startedAt()).stream()
            .filter(card -> humanCards.charges(card, now.startedAt(), now.activeAt())).toList();
        if (holding.size() != 1) {
            return Optional.empty();
        }
        ConnectorAction card = holding.getFirst();
        boolean login = card.handoff().need() == HandoffNeed.LOGIN && card.status() == null && card.paymentRootId() == null;
        if (!login || !Objects.equals(card.conversationId(), caller.conversationId()) || !askedAt.isAfter(card.handoff().at())) {
            return Optional.empty();
        }
        card.attachOpener(bodies);
        return Optional.of(new Held(card, askedAt, now.activeAt()));
    }


    private State state(Held held) {
        ConnectorAction card = held.card();
        var key = keys.of(card);
        String dispatch = card.loginDispatch();
        boolean blocked = LoginCardDispatch.BLOCKED.equals(dispatch);
        // 로그인은 끝났어도 저장할 값을 사람에게 다시 받는 중이면 서버가 끝내지 못한다
        boolean reentry = finish.awaitsReentry(key, card.publicId());
        if (dispatch != null && !blocked || !reentry && finish.loggedIn(key, card.publicId()) || finish.inProgress(key, card.publicId())
            || logins.checking(card.publicId())) {
            return State.CHECKING;
        }
        if (reentry || handsOn(held)) {
            return State.HANDS_ON;
        }
        return blocked || finish.siteBlocked(key, card.publicId()) || ServiceConnectArgs.loginSiteOf(card).isEmpty() ? State.FIXED : State.OPEN;
    }


    /** 새 글을 보낸 뒤 카드에 손댔거나, 원격 화면을 방금까지 만졌는가. */
    private boolean handsOn(Held held) {
        Instant recent = clock.instant().minus(HANDS_ON);
        Instant input = held.inputAt();
        return held.card().loginActivityAt().isAfter(held.askedAt()) || input != null && (input.isAfter(held.askedAt()) || input.isAfter(recent));
    }


    private HeldLogin view(ConnectorAction card, State state) {
        String site = ServiceConnectArgs.loginSiteOf(card).map(found -> LoginSites.withAddress(LoginSites.name(found), found)).orElse("");
        boolean delegated = card.originExecutionId() != null
            && executions.findById(card.originExecutionId()).filter(origin -> origin.subtaskId() != null).isPresent();
        return new HeldLogin(state, site, Math.max(0, Duration.between(card.handoff().at(), clock.instant()).toMinutes()), delegated);
    }
}
