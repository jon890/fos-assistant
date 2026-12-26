package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.mcp.application.dto.SimpleAuthResult;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.HandoffGuides;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비서가 읽은 간편인증 화면을 Control Plane 동작 줄의 {@code SIMPLE_AUTH} 넘기기로 적는다(docs/features/connectors/chat-service-connection/design.md 의
 * 「PR8 간편인증 카드」). 로그인 넘기기처럼 승인 없이 지난 줄에 넘기기만 적고, 판정한 요소(서명과 화면 글)를 암호문 인자 칸에 둔다. 값은 없다. CDP 를
 * 부르므로 트랜잭션 밖에서 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BrowserSimpleAuthRequester implements SimpleAuthRequests {

    /** 앞 요청이 갔는지 모르는 채 원격 화면으로 넘길 때 비서의 글 대신 카드에 보이는 안내다. 사람이 화면에서 바로 요청하면 두 번 갈 수 있다. */
    static final String CHECK_PHONE = "휴대폰에 온 인증 요청이 없는지 먼저 확인하고 새로 요청해 주세요";

    /** 한 실행의 한 탭에서 사이트가 받지 않은 요청을 이만큼까지만 한다. */
    private static final int MAX_REFUSED = 3;
    /** 고르지 않은 동의가 켜져 요청 전에 멈춘 카드는 이만큼까지만 다시 받는다. 비서가 같은 동의를 거듭 고르는 것을 멈춘다. */
    private static final int MAX_AGREE_CHANGED = 3;

    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final ConversationNotices conversations;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final ConnectorActionBodies bodies;
    private final SimpleAuthScreens screens;
    private final SimpleAuths auths;
    private final BrowserLoginRequests logins;
    private final SessionOwnerResolver owners;
    private final HandoffOpenings openings;


    @Override
    public SimpleAuthResult request(CurrentUser user, Long originExecutionId, String tabId, SimpleAuthRequest request, String guide, boolean previousSettled) {
        AgentExecution origin = executions.findById(originExecutionId).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return new SimpleAuthResult(NO_CONVERSATION);
        }
        Slot slot = slot(user, originExecutionId, tabId);
        if (slot.existing() != null) {
            return new SimpleAuthResult(slot.existing());
        }
        String dedupeKey = slot.dedupeKey();
        SimpleAuthVerdict verdict = screens.judge(BrowserTurnKeys.browser(origin), tabId, request);
        switch (verdict.kind()) {
            case INVALID :
                return new SimpleAuthResult(INVALID);
            case MISSING_SELECT :
                return new SimpleAuthResult(MISSING_SELECT, verdict.reason());
            case MISSING_AGREE :
                return new SimpleAuthResult(MISSING_AGREE, null, null, verdict.toggles());
            case BLOCKED :
                return new SimpleAuthResult(BLOCKED);
            case UNREADABLE :
                return new SimpleAuthResult(UNREADABLE);
            case REMOTE :
                return remote(user, originExecutionId, tabId, verdict.site(), guide, previousSettled, verdict.reason());
            default :
                break;
        }
        // 사람이 없는 실행은 카드만 남기고 보내지 않으므로 앞 요청을 묻지 않는다. 루트로 판정한다. 예약 작업이나 먼저 살펴보기가 맡긴 자식 실행은 자기 줄에 사람 없음 표시가 없다
        boolean unattended = owners.unattendedTree(origin);
        if (!unattended) {
            // 기억을 먼저 읽고 기다리는 카드를 나중에 본다. 그사이 앞 요청이 간 것으로 확인됐으면 묻지 않고 그 카드의 승인 기다림을 알린다
            Optional<Instant> previous = previousSettled ? Optional.empty() : auths.unconfirmedAt(user.id(), verdict.site());
            Optional<SimpleAuthCardState> awaiting = auths.awaiting(user.id(), verdict.site());
            if (awaiting.isPresent()) {
                return new SimpleAuthResult(statusOf(awaiting.get()));
            }
            if (previous.isPresent()) {
                return new SimpleAuthResult(PREVIOUS_UNCONFIRMED, null, previous.get());
            }
        }
        SimpleAuthPlan plan = request.radios().isEmpty() ? verdict.plan() : verdict.plan().withRadios(auths.offered(user.id(), verdict.site(), request.radios()));
        String cleaned = HandoffGuides.clean(guide).orElse(null);
        ConnectorAction written = transactions.execute(status -> write(user, origin, dedupeKey, tabId, plan, cleaned));
        if (unattended) {
            // 사람이 없는 트리에서는 저장한 본인 정보를 꺼내지 않는다. 카드가 남고 사람이 「인증 요청」 을 누르면 채운다
            return new SimpleAuthResult(REQUESTED);
        }
        SimpleAuthAuto sent = auths.auto(BrowserTurnKeys.browser(origin), written.publicId(), verdict.site(), plan, tabId, originExecutionId);
        if (sent == SimpleAuthAuto.NOT_SENT) {
            return new SimpleAuthResult(REQUESTED);
        }
        if (sent == SimpleAuthAuto.AGREE_CHANGED) {
            return new SimpleAuthResult(AGREE_CHANGED, auths.refusal(written.publicId()).orElse(""), null, auths.changedRadios(written.publicId()));
        }
        if (sent == SimpleAuthAuto.REFUSED) {
            return new SimpleAuthResult(REFUSED, auths.refusal(written.publicId()).orElse(""));
        }
        try {
            conversations.post(origin.conversationId(),
                "저장한 본인 정보로 " + LoginSites.withAddress(LoginSites.name(verdict.site()), verdict.site()) + (sent == SimpleAuthAuto.UNSURE
                    ? " 간편인증을 요청하다 응답이 끊겼어요. 휴대폰에 인증 요청이 왔는지 확인해 주세요"
                    : " 간편인증을 요청했어요"));
        } catch (RuntimeException ex) {
            log.warn("simple auth notice failed kind={}", ex.getClass().getSimpleName());
        }
        return new SimpleAuthResult(sent == SimpleAuthAuto.UNSURE ? UNCONFIRMED : APPROVAL);
    }


    @Override
    public String saveForPayment(CurrentUser user, Long originExecutionId, String tabId, String host) {
        AgentExecution origin = executions.findById(originExecutionId).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return NO_CONVERSATION;
        }
        String key = dedupeKey(user, originExecutionId, "payment-identity");
        return actions.findByDedupeKey(key).map(this::existing).orElseGet(() -> {
            transactions.execute(status -> write(user, origin, key, tabId, SimpleAuthPlan.savedForPayment(host),
                "결제 창에 넣을 휴대폰 번호와 생년월일을 알려 주세요."));
            return REQUESTED;
        });
    }


    @Override
    public Optional<String> entryCard(CurrentUser user, Long originExecutionId, String tabId) {
        return Optional.ofNullable(slot(user, originExecutionId, tabId).existing());
    }


    /**
     * 간편인증 칸 앞의 화면에서 확인을 지난 여는 항목을 서버가 대신 눌러 열지 못했을 때다(설계 DECISION14, 「PR8c 여는 항목 대신 누르기」). 같은 실행과 탭의 카드가
     * 이미 있으면 그 카드를 가리키고, 아니면 원격 화면으로 넘겨 사람이 간편인증을 고르게 한다.
     */
    @Override
    public SimpleAuthResult openEntry(CurrentUser user, Long originExecutionId, String tabId, String site, String guide, boolean previousSettled) {
        AgentExecution origin = executions.findById(originExecutionId).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return new SimpleAuthResult(NO_CONVERSATION);
        }
        return entryCard(user, originExecutionId, tabId).map(SimpleAuthResult::new)
            .orElseGet(() -> remote(user, originExecutionId, tabId, site, guide, previousSettled, null));
    }


    @Override
    public Optional<Instant> unconfirmedAt(CurrentUser user, String site) {
        return auths.unconfirmedAt(user.id(), site);
    }


    /** 새 카드를 적을 열쇠이거나, 같은 실행과 탭의 카드가 이미 있으면 그 상태다. */
    private record Slot(String dedupeKey, String existing) {
    }


    /**
     * 사이트가 요청을 받지 않은 카드는 비서가 고쳐 다시 청할 수 있게 건너뛴다. {@link #MAX_REFUSED} 번 받지 않았으면 더 요청하지 않는다. 고르지 않은 동의가
     * 켜져 멈춘 카드는 요청이 나가지 않았으므로 그 수에 넣지 않고 {@link #MAX_AGREE_CHANGED} 번까지 따로 센다.
     */
    private Slot slot(CurrentUser user, Long originExecutionId, String tabId) {
        String base = dedupeKey(user, originExecutionId, tabId);
        String dedupeKey = base;
        int refused = 0;
        int changed = 0;
        while (refused < MAX_REFUSED && changed < MAX_AGREE_CHANGED) {
            Optional<ConnectorAction> action = actions.findByDedupeKey(dedupeKey);
            if (action.isEmpty()) {
                return new Slot(dedupeKey, null);
            }
            UUID card = action.get().publicId();
            if (auths.refusal(card).isEmpty()) {
                return new Slot(null, existing(action.get()));
            }
            if (auths.agreeChanged(card)) {
                changed++;
            } else {
                refused++;
            }
            dedupeKey = Sha256.hex(base + ":" + (refused + changed));
        }
        return new Slot(null, CLOSED);
    }


    private static String dedupeKey(CurrentUser user, Long originExecutionId, String tabId) {
        return Sha256.hex("fos-control-plane:" + ControlPlaneActions.BROWSER_SIMPLE_AUTH + ":" + user.id() + ":" + originExecutionId + ":" + tabId);
    }


    /** 같은 실행과 탭으로 적은 카드의 지금 상태다. */
    private String existing(ConnectorAction action) {
        return action.handoff() != null && action.handoff().closedAt() == null
            ? auths.known(action.userId(), action.publicId()).map(BrowserSimpleAuthRequester::statusOf).orElse(REQUESTED) : CLOSED;
    }


    /** 열린 카드의 지금 단계에 맞는 상태다. 이미 요청한 카드에 본인 정보를 넣어 달라고 하지 않게 한다. */
    private static String statusOf(SimpleAuthCardState card) {
        boolean unsure = SimpleAuths.UNSURE.equals(card.notice());
        return switch (card.step()) {
            case FORM -> REQUESTED;
            case APPROVAL -> unsure ? UNCONFIRMED : APPROVAL;
            case EXPIRED -> unsure ? UNCONFIRMED_ENDED : EXPIRED;
            case DONE -> ENDED;
            case SCREEN -> REMOTE;
        };
    }


    /**
     * 화면이 묻는 칸을 카드로 다 받지 못한다. 사람이 원격 화면에서 한다(스펙 DECISION87). 그 사이트에 앞서 보낸 요청이 갔는지 모르면 휴대폰을 먼저 확인하라는 안내를
     * 카드에 보이고, 비서도 알리게 그 요청을 보낸 때를 함께 돌려준다.
     */
    private SimpleAuthResult remote(CurrentUser user, Long originExecutionId, String tabId, String site, String guide, boolean previousSettled, String reason) {
        Optional<Instant> previous = previousSettled ? Optional.empty() : auths.unconfirmedAt(user.id(), site);
        String status = logins.requestLogin(user, originExecutionId, tabId, previous.isPresent() ? CHECK_PHONE : guide).status();
        return BrowserLoginRequests.REQUESTED.equals(status) ? new SimpleAuthResult(REMOTE, reason, previous.orElse(null)) : new SimpleAuthResult(status);
    }


    private ConnectorAction write(CurrentUser user, AgentExecution origin, String dedupeKey, String tabId, SimpleAuthPlan plan, String guide) {
        Instant now = clock.instant();
        String argsJson = plan.json();
        String toolName = ControlPlaneActions.BROWSER_SIMPLE_AUTH;
        ConnectorAction action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(toolName), toolName, BrowserLoginRequester.DECISION, true, dedupeKey, Sha256.hex(argsJson), now);
        openings.open(action, ActionHandoff.open(HandoffNeed.SIMPLE_AUTH, tabId, now), HandoffNotice.of(ControlPlaneActions.TITLE));
        bodies.sealArgs(action, argsJson);
        bodies.guideHandoff(action, guide);
        return action;
    }
}
