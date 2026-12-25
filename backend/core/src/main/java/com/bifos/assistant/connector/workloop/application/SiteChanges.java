package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.dto.SiteChangeTarget;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeAnswer;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeState;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangePlan;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeView;
import com.bifos.assistant.connector.workloop.domain.type.SiteChoice;
import com.bifos.assistant.connector.workloop.infra.SiteChangeRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 선택은 사용자 잠금 안에서 한 번만 접수하고 로그인 화면은 커밋 뒤에 연다. */
@Service
@Slf4j
@RequiredArgsConstructor
public class SiteChanges {
    private static final String TOOL = "site_change";
    /** 막힘 칸이 생기기 전에 봉인한 선택 카드에는 그 칸이 없다. 막히지 않은 것으로 읽는다. */
    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final ConnectorActionRepository actions;
    private final SiteChangeRepository cards;
    private final ConnectorActionBodies bodies;
    private final ConnectorHandoffs handoffs;
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;
    private final ConversationAccess conversations;
    private final CardPlaceMessages places;
    private final ConversationEntry entry;
    private final ObjectProvider<WorkLoopLoginRequests> requests;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final UserBrowserRepository browsers;
    private final CardBrowserKeys keys;
    private final ReloginGate gate;
    private final Subtasks subtasks;


    @Transactional
    public UUID offer(AgentExecution origin, String site, String tabId, String guide, List<SiteChangeTarget> targets, ServiceConnectArgs connect,
        boolean siteBlocked) {
        if (targets.isEmpty() || origin.conversationId() == null) {
            throw changed();
        }
        users.findByIdForUpdate(origin.userId()).orElseThrow(SiteChanges::changed);
        var ordered = targets.stream().sorted(Comparator.comparing(SiteChangeTarget::handoffId)
            .thenComparing(SiteChangeTarget::subtaskId)).toList();
        var browser = browsers.find(BrowserTurnKeys.browser(origin)).filter(b -> b.status() == UserBrowserStatus.RUNNING).orElseThrow(SiteChanges::changed);
        String args = JSON.writeValueAsString(new SiteChangePlan(site, tabId, guide, browser.id(), browser.startedAt(), ordered, connect, siteBlocked));
        String key = Sha256.hex(TOOL + ":" + origin.userId() + ":" + origin.id() + ":" + site + ":" + (connect == null ? "login" : connect.json()) + ":" + browser.startedAt() + ":" + JSON.writeValueAsString(ordered));
        return actions.findByDedupeKey(key).orElseGet(() -> {
            Instant now = clock.instant();
            var decision = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE);
            var card = ConnectorAction.decided(origin.userId(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
                ControlPlaneActions.hermesTool(TOOL), TOOL, decision, false, key, Sha256.hex(args), now);
            card.siteChoiceUntil(now.plus(Duration.ofDays(1)));
            actions.saveAndFlush(card);
            bodies.sealArgs(card, args);
            handoffs.changed(card);
            return card;
        }).publicId();
    }


    @Transactional(readOnly = true)
    public List<SiteChangeView> list(CurrentUser user, Long conversationId) {
        entry.requireWritable(user, conversationId);
        return views(cards.cards(user.id(), conversationId));
    }


    public SiteChangeView answer(CurrentUser user, Long conversationId, UUID cardId, String word) {
        SiteChoice choice = SiteChoice.of(word).orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "invalid choice"));
        ConnectorAction result = subtasks.locked(user.id(), now -> decide(user, conversationId, cardId, choice));
        if ("PENDING".equals(result.loginDispatch())) {
            dispatch(result);
        }
        return views(List.of(actions.findByPublicId(cardId).orElseThrow(SiteChanges::changed))).getFirst();
    }


    private ConnectorAction decide(CurrentUser user, Long conversationId, UUID cardId, SiteChoice choice) {
        users.findByIdForUpdate(user.id()).orElseThrow(SiteChanges::changed);
        conversations.requireOwnActiveForUpdate(user, conversationId);
        entry.requireWritable(user, conversationId);
        var card = actions.findByPublicIdForUpdate(cardId)
            .filter(a -> user.id().equals(a.userId()) && conversationId.equals(a.conversationId()) && TOOL.equals(a.toolName())
                && ControlPlaneActions.CONNECTOR_ID.equals(a.connectorId()) && a.status() == null && a.bodyErasedAt() == null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "no such card"));
        if (card.decidedAt() != null || !clock.instant().isBefore(card.expiresAt())) {
            return card;
        }
        var plan = plan(card);
        boolean switching = choice == SiteChoice.SWITCH;
        if (switching) {
            BrowserKey browserKey = keys.of(card);
            if (!gate.enterExpiry(browserKey)) {
                throw changed();
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    gate.leaveExpiry(browserKey);
                }
            });
        }
        boolean accepted = !switching || (sameBrowser(card, plan) && requests.getObject().accept(user, origin(card), plan, card.publicId()));
        UUID replacement = accepted ? null : cards.cards(user.id(), conversationId).stream()
            .filter(a -> a.id() > card.id() && a.originExecutionId().equals(card.originExecutionId()) && a.decidedAt() == null)
            .filter(a -> plan(a).site().equals(plan.site())).map(ConnectorAction::publicId).findFirst().orElse(null);
        var answer = new SiteChangeAnswer(accepted ? choice.name() : null, replacement);
        var sealed = bodies.sealChoice(card, JSON.writeValueAsString(answer));
        if (cards.answer(card.id(), user.id(), conversationId, clock.instant(), sealed.content(), sealed.keyId(),
            accepted && switching ? "PENDING" : null) != 1) {
            // 중단할 줄까지 같은 트랜잭션에서 되돌린다.
            throw changed();
        }
        handoffs.changed(card);
        return actions.findByPublicId(cardId).orElseThrow(SiteChanges::changed);
    }


    /** 재기동 전에 이미 로그인 호출을 시작했다면 전송 여부가 불분명하므로 사람에게 새 요청을 안내한다. */
    @EventListener(ApplicationReadyEvent.class)
    public void afterStart() {
        long afterId = 0L;
        while (true) {
            var interrupted = cards.dispatches("CLAIMED", afterId, PageRequest.of(0, 32));
            if (interrupted.isEmpty()) {
                break;
            }
            for (var card : interrupted) {
                afterId = card.id();
                finishDispatch(card, true);
            }
        }
        recover();
    }


    /** 커밋과 로그인 호출 사이에 서버가 내려간 경우에만 다시 획득한다. 제출 여부가 모호한 호출은 재전송하지 않는다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void recover() {
        cards.dispatches("PENDING", 0L, PageRequest.of(0, 32)).forEach(this::dispatch);
    }


    private void dispatch(ConnectorAction card) {
        if (!Boolean.TRUE.equals(transactions.execute(tx -> cards.transition(card.id(), card.userId(), "PENDING", "CLAIMED") == 1))) {
            return;
        }
        finishDispatch(card, false);
    }


    private void finishDispatch(ConnectorAction card, boolean interrupted) {
        String next = "DONE";
        try {
            var owner = users.findById(card.userId()).orElseThrow(SiteChanges::changed);
            var user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
            entry.requireWritable(user, card.conversationId());
            var plan = plan(card);
            var origin = origin(card);
            if (interrupted) {
                // 이미 만들어진 로그인 시도를 먼저 찾는다. 외부 조작을 보냈는지 모르면 재전송하지 않는다.
                if (!requests.getObject().alreadyRequested(user, origin, plan)) {
                    next = "RETRY_REQUEST";
                }
            } else {
                if (!sameBrowser(card, plan)) {
                    throw changed();
                }
                requests.getObject().resume(user, origin, plan);
            }
        } catch (RuntimeException ex) {
            next = "RETRY_REQUEST";
            log.warn("사이트 변경 뒤 로그인 확인 필요 card={} kind={}", card.publicId(), ex.getClass().getSimpleName());
        }
        String completed = next;
        transactions.executeWithoutResult(tx -> cards.transition(card.id(), card.userId(), "CLAIMED", completed));
        handoffs.changed(card);
    }


    private boolean sameBrowser(ConnectorAction card, SiteChangePlan plan) {
        return browsers.find(keys.of(card)).filter(b -> b.status() == UserBrowserStatus.RUNNING
            && b.id().equals(plan.browserId()) && plan.startedAt() != null && plan.startedAt().equals(b.startedAt())).isPresent();
    }


    private AgentExecution origin(ConnectorAction card) {
        return executions.findById(card.originExecutionId())
            .filter(e -> card.userId().equals(e.userId()) && card.conversationId().equals(e.conversationId()))
            .orElseThrow(SiteChanges::changed);
    }


    private SiteChangePlan plan(ConnectorAction card) {
        card.attachOpener(bodies);
        return JSON.readValue(card.argsJson(), SiteChangePlan.class);
    }


    private List<SiteChangeView> views(List<ConnectorAction> found) {
        var answers = places.answersOrOriginsOf(found, ConnectorAction::originExecutionId);
        return found.stream().map(card -> view(card, answers.get(card.originExecutionId()))).toList();
    }


    private SiteChangeView view(ConnectorAction card, Long answerExecutionId) {
        var plan = plan(card);
        var answer = card.decidedAt() == null ? null : JSON.readValue(card.resultText(), SiteChangeAnswer.class);
        SiteChangeState state = state(answer, card.expiresAt(), clock.instant());
        String message = switch (state) {
            case EXPIRED -> "하루가 지나 닫힌 카드예요";
            case SUPERSEDED -> "상황이 바뀌어 다시 확인이 필요해요";
            case OPEN, ANSWERED -> "RETRY_REQUEST".equals(card.loginDispatch()) ? "대화에서 로그인을 다시 요청해 주세요" : null;
        };
        return new SiteChangeView(card.publicId(), plan.site(), plan.targets().stream().map(SiteChangeTarget::name).toList(), state.name(),
            answer == null ? null : answer.choice(), card.expiresAt(), answerExecutionId, answer == null ? null : answer.replacementId(), message);
    }


    static SiteChangeState state(SiteChangeAnswer answer, Instant deadline, Instant now) {
        if (answer != null) {
            return answer.choice() == null ? SiteChangeState.SUPERSEDED : SiteChangeState.ANSWERED;
        }
        return now.isBefore(deadline) ? SiteChangeState.OPEN : SiteChangeState.EXPIRED;
    }


    private static ApiException changed() {
        return new ApiException(ErrorCode.PLAN_CHANGED, "login request changed");
    }
}
