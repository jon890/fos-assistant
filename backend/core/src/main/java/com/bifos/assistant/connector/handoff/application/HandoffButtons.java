package com.bifos.assistant.connector.handoff.application;

import org.springframework.context.ApplicationEventPublisher;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.handoff.domain.ConnectedTexts;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionAwaitingReady;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.approval.domain.PaymentBundleHandoffs;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest.GiveBack;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 넘기기 카드의 단추가 그 카드 하나를 닫는다(spec REQ3, REQ4). 닫기는 열린 줄에만 시각을 적는 조건부 갱신이라, 같은 카드를 두 창에서 눌러도
 * 처음 닫은 요청만 일을 이어 간다(spec DECISION15). 웹은 글을 보내지 않는다.
 *
 * <p>「그만할래요」 와 「사지 않을래요」 는 웹이 글을 보내지 않는다. 「이 일은 그만할게요」 같은 글을 비서에게 보내면 대화에 함께 있던 다른 일을 멈추라는
 * 뜻으로 읽을 수 있어서다(2026-12-04 운영에서 한 사이트 카드의 그만두기가 다른 에이전트에 맡긴 일을 멈췄다). 대신 여기서 사이트 이름과 다른 일은 두라는
 * 안내로 비서의 마무리 turn 을 연다({@link HandoffStopReplies}). 열지 못하면 그 사이트의 일만 그만뒀다는 알림 줄을 남긴다.
 *
 * <p>「다 했어요」 는 닫기 전에 이어 갈 수 있는지 본다. 남긴 탭이 없어졌거나 연결이 끊겼으면 카드를 닫고 대화에 알림 줄을 남긴 뒤 이어 가지 않는다.
 * 로그인 카드는 탭이 없어도 서버가 로그인 마침을 확인했으면 이어 가고, 확인하지 못했는데 비서 turn 의 카드를 두고 사람이 이미 다음 메시지를 보냈으면
 * 실패 없이 {@code MOVED_ON} 으로 닫는다. 로그인을 확인한 카드 뒤에 사람의 글이 있으면 그 글을 비서에게 함께 주고, 하던 일을 이어 갈지 비서가 정한다.
 * 탭 확인은 CDP 를 부르므로 트랜잭션 밖에서 한다. 표는 {@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」 가 갖는다.
 *
 * <p>하위 작업 실행의 넘기기는 글을 보내지 않는다. 닫으면 {@code RESUMED} 를 주고 그 하위 작업이 같은 session 으로 이어 간다
 * (docs/features/agent/multi-task-card/design.md 의 「멈춤과 조용한 이어 가기」). 비서 turn 의 넘기기도 종류와 상관없이 「다 했어요」 면 서버가 사용자 메시지 없이
 * 카드를 띄운 답을 이어 가고 {@code RESUMED} 를 준다. 이어 가는 실행을 시작하지 못하면 카드를 닫지 않거나 다시 연다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandoffButtons {

    static final String PURCHASE_SCREEN_MISSING = "이 카드는 주문서를 열었던 화면을 확인할 수 없어 이어 갈 수 없어요. 주문서를 다시 준비해 주세요.";
    static final String TAB_GONE = "화면이 닫혀 이어 갈 수 없어요. 다시 맡겨 주세요.";
    static final String CONNECTION_GONE = "연결이 끊겨 이어 갈 수 없어요. 「외부 서비스 연결」을 확인한 뒤 다시 맡겨 주세요.";
    /** 이어 가는 실행을 시작하지 못해 카드가 남았을 때의 안내다. */
    static final String PRESS_AGAIN = "작업을 이어 가지 못했어요. 카드에서 다시 눌러 주세요.";
    /** 그만둔 뒤의 알림 줄 끝 말이다. 마무리 turn 을 열지 못했을 때 대화의 다른 일은 그대로라는 것을 사람과 다음 turn 의 비서에게 함께 알린다. */
    static final String OTHERS_KEPT = "다른 일은 그대로 이어 가요.";

    /** 로그인됐는지 확인하지 못한 채 사람이 이어서 하기를 고른 뒤 비서에게 주는 글이다. 로그인을 마쳤다고 알리지 않는다. */
    static final String LOGIN_UNCONFIRMED = "사용자가 로그인을 마쳤다고 했지만 로그인됐는지 확인하지 못했어요. 지금 화면을 다시 읽고 멈춘 단계부터 이어서 해 주세요. "
        + "로그인이 안 돼 있으면 로그인을 다시 요청해 주세요. 다른 일은 그대로 두세요.";
    /** 사이트가 막은 로그인 카드를 사람이 마쳤다고 닫았지만 서버가 로그인을 확인하지 못한 뒤 비서에게 주는 글이다. 같은 사이트에 다시 로그인하게 하지 않는다. */
    static final String LOGIN_BLOCKED = "사용자가 로그인을 마쳤다고 했지만, 앞서 사이트가 로그인을 막았고 로그인됐는지 확인하지 못했어요. 지금 화면을 다시 읽어 주세요. "
        + "로그인돼 있으면 멈춘 단계부터 이어서 해 주세요. 로그인이 안 돼 있으면 같은 사이트에 다시 로그인하거나 로그인을 요청하지 말고, 멈춘 까닭을 사용자에게 알려 주세요. "
        + "다른 일은 그대로 두세요.";

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final ConnectorConnectionRepository connections;
    private final BrowserLeftTabs tabs;
    private final ConversationNotices conversations;
    private final HandoffLoginContinuation loginContinuation;
    private final CardLoginFinish logins;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskScheduler subtasks;
    private final HandoffSiteNames siteNames;
    private final HandoffStopReplies stopReplies;
    private final ConnectorConnectionService connectionService;
    private final HandoffLoginJudgeRuns judgeRuns;
    private final ChatMessageRepository messages;
    private final HandoffLoginTurns loginTurns;
    private final SubtaskOfferWaits offerWaits;
    private final ConnectionReadyFollowUps readyFollowUps;
    private final ConnectedPlugins plugins;
    private final ContinuedRuns runs;
    private final ApplicationEventPublisher events;
    /** 결제 묶음 전이. 구현이 이 클래스보다 위 하위 기능이라 늦게 꺼낸다(결제 넘기기 설계 DECISION37). */
    private final ObjectProvider<PaymentFlowHooks> paymentFlows;
    private final CardBrowserKeys keys;
    private final InstructionSets instructions;
    private final ChatService chat;


    /**
     * 주인의 대화에 있는 넘기기 하나를 닫는다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다.
     *
     * @throws ApiException 그 대화의 넘기기가 아니면 {@code CONVERSATION_NOT_FOUND}. 남의 대화 경로와 같은 응답이다
     */
    public HandoffCloseResult close(CurrentUser user, Long conversationId, UUID handoffId, HandoffCloseOutcome outcome) {
        return view(user, conversationId, handoffId, outcome).result();
    }


    /**
     * {@link #close} 와 같고 응답 모양으로 돌려준다.
     *
     * @throws ApiException 그 대화의 넘기기가 아니면 {@code CONVERSATION_NOT_FOUND}
     */
    public HandoffCloseView view(CurrentUser user, Long conversationId, UUID handoffId, HandoffCloseOutcome outcome) {
        ConnectorAction action = actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() != null)
            .orElseThrow(HandoffButtons::notFound);
        if (action.handoff().closedAt() != null) {
            return new HandoffCloseView(HandoffCloseResult.ALREADY_CLOSED);
        }
        if (outcome == HandoffCloseOutcome.RETRY) {
            return new HandoffCloseView(retry(action));
        }
        if (outcome == HandoffCloseOutcome.DONE_UNCONFIRMED) {
            if (action.handoff().need() != HandoffNeed.LOGIN) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "only a login handoff can continue unconfirmed");
            }
            // 사람만 누르는 단추라 카드를 다시 다룬 것이다
            loginTurns.touched(action);
            // 그사이 로그인이 확인됐으면 확인된 마침으로 닫는다
            boolean confirmed = logins.continueUnconfirmed(keys.of(action), handoffId);
            return close(user, conversationId, handoffId, action, HandoffCloseOutcome.DONE, false, true, confirmed ? null : LoginProof.UNCONFIRMED);
        }
        if (outcome == HandoffCloseOutcome.DONE_AUTO) {
            if (action.handoff().need() != HandoffNeed.LOGIN) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "only a login handoff can finish by itself");
            }
            // 앱에서 승인만 한 때도 이 길로 온다. 사람의 조작으로 적지 않는다
            return close(user, conversationId, handoffId, action, HandoffCloseOutcome.DONE, false, false, null);
        }
        if (outcome == HandoffCloseOutcome.DONE) {
            // 거절돼 카드가 남으면 뒤에 서버가 닫을 때 사람이 카드를 다시 다룬 것으로 알린다. 로그인 카드가 아니면 아무것도 적지 않는다
            loginTurns.touched(action);
        }
        return close(user, conversationId, handoffId, action, outcome, false, true, null);
    }


    /**
     * 서버가 확인한 마침(끝난 로그인)으로 그 카드를 「다 했어요」 와 같은 길로 닫는다. 대화의 답 카드(하위 작업이 아닌 카드)이고 카드 뒤에
     * 사람이 그 대화에 글을 보냈으면 이어 가지 않고 {@code MOVED_ON} 으로 닫는다(스펙 DECISION32). 로그인을 확인한 로그인 카드는 닫고 그 글을 비서에게 함께 줘
     * 이어 갈지 비서가 정한다({@link #laterWords}).
     * 결제 묶음의 카드는 글을 보냈든 아니든 응답한 것으로 남기고 주문 내역만 읽는다. 확정 단추를 누르지 않고 같은 결제를 다시 제출하지 않는다.
     *
     * @return 닫은 결과
     */
    public HandoffCloseView closeByServer(CurrentUser user, ConnectorAction card) {
        return closeOnScreen(user, card, null);
    }


    /** 서버가 로그인 마침을 이미 확인해 적어 둔 카드를 닫는다. {@link #closeByServer} 와 같고 화면을 다시 확인하지 않는다. */
    public HandoffCloseView closeConfirmed(CurrentUser user, ConnectorAction card) {
        return closeOnScreen(user, card, LoginProof.CONFIRMED);
    }


    private HandoffCloseView closeOnScreen(CurrentUser user, ConnectorAction card, LoginProof known) {
        if (card.handoff() == null || card.handoff().closedAt() != null || !Objects.equals(card.userId(), user.id())) {
            return new HandoffCloseView(HandoffCloseResult.ALREADY_CLOSED);
        }
        if (PaymentBundleHandoffs.closedByBundle(card)) {
            return paymentView(paymentFlows.getObject().givenBack(card));
        }
        if (!assistantDecides(card) && subtaskExecutions.findSubtaskId(card.originExecutionId()) == null && movedOn(user, card)) {
            handoffs.close(card, false, HandoffOutcome.MOVED_ON);
            return new HandoffCloseView(HandoffCloseResult.ALREADY_CLOSED);
        }
        return close(user, card.conversationId(), card.publicId(), card, HandoffCloseOutcome.DONE, true, false, known);
    }


    /**
     * @param quiet 대화의 카드 단추가 아닌 길이 닫는다. 화면을 보던 사람이 없을 수 있어, 이어 가지 못해 카드를 되돌리면 알림도 다시 낸다
     * @param pressed 사람이 카드에서 직접 눌렀다. 답을 받지 못한 글이 있어도 그 뜻대로 이어 간다
     * @param known 로그인됐는지를 이미 아는 로그인 카드의 근거다. null 이면 닫기 전에 화면으로 확인한다
     */
    private HandoffCloseView close(CurrentUser user, Long conversationId, UUID handoffId, ConnectorAction action, HandoffCloseOutcome outcome,
        boolean quiet, boolean pressed, LoginProof known) {
        if (PaymentBundleHandoffs.closedByBundle(action)) {
            // 결제 묶음의 마침 단추다. 결제 요청 전의 그만두기는 일을 끝내고, 그 밖은 결제 결과를 확인한다.
            Optional<Runnable> tell = outcome == HandoffCloseOutcome.STOP ? stopReplies.beforeOrderSheetStop(user, action) : Optional.empty();
            PaymentFlowHooks.FinishResult result = paymentFlows.getObject().finished(action, outcome == HandoffCloseOutcome.DONE);
            if (result == PaymentFlowHooks.FinishResult.STOPPED) {
                // 이 요청이 처음 그만뒀다. 커밋한 뒤에 알린다. 이미 닫혔거나 결제 결과를 확인하러 갔으면 알리지 않는다
                tell.ifPresent(Runnable::run);
            }
            return paymentView(result);
        }
        if (action.handoff().need() == HandoffNeed.PAYMENT_AUTH) {
            HandoffOutcome closed = outcome == HandoffCloseOutcome.DONE ? HandoffOutcome.DONE : HandoffOutcome.STOPPED;
            // 결제 요청을 이미 보냈다. 닫은 뒤 서버가 결과만 읽고, 탭을 잃었으면 결과 불명으로 남긴다.
            return new HandoffCloseView(handoffs.close(action, false, closed)
                ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED);
        }
        HandoffNeed need = action.handoff().need();
        boolean loginDone = outcome == HandoffCloseOutcome.DONE && need == HandoffNeed.LOGIN;
        LoginProof proof = !loginDone ? null : known != null ? known
            : logins.confirmApproval(keys.of(action), handoffId, action.handoff().tab(), action.originExecutionId(), () -> tabGone(action));
        if (proof == LoginProof.TRUSTED && LoginCardDispatch.BLOCKED.equals(actions.loginDispatch(action.id()))
            && logins.confirmBlocked(keys.of(action), handoffId, action.handoff().tab(), action.originExecutionId())) {
            // 사람의 말만으로는 막힘을 풀지 않는다. 막힌 뒤 실제로 로그인했으면 화면을 보고 풀 수 있게 한다
            proof = LoginProof.CONFIRMED;
        }
        // 다른 사이트에 로그인돼 있던 것으로는 이 카드 사이트의 막힘을 풀지 않는다. 아래의 플러그인 확인이 로그인 기록을 끝내므로 그 전에 읽는다
        boolean siteConfirmed = proof == LoginProof.CONFIRMED && loginTurns.onCardSite(action);
        if (loginDone && ServiceConnectArgs.of(action).filter(ServiceConnectArgs::forPlugin).isPresent()) {
            // 칸이 없는 플러그인의 로그인을 마쳤다. 연결이 쓸 수 있는 상태가 되게 확인 도구를 한 번 더 돈다. 아직 로그인 전이면 아래가 이어 가 비서가 화면을 본다
            // 로그인 잠금이 남아 있으면 확인 도구의 브라우저 접근이 거절되므로 먼저 로그인 기록을 끝내 탭과 잠금을 놓는다
            logins.release(handoffId, true);
            Optional<LoginProof> verified = reverify(user, ServiceConnectArgs.connectorOf(action));
            proof = verified.orElse(proof);
            siteConfirmed = verified.map(LoginProof.CONFIRMED::equals).orElse(siteConfirmed);
        }
        if (siteConfirmed) {
            // 닫고 나면 확인한 성공인지 사용자의 말인지 구분할 수 없다. 앞 카드의 막힘은 확인한 성공으로만 푼다(LoginReopens)
            loginTurns.confirmedOnSite(action);
        }
        Optional<String> blocked = outcome == HandoffCloseOutcome.DONE ? blocked(action) : Optional.empty();
        Optional<String> screenNote = outcome == HandoffCloseOutcome.DONE ? loginTurns.resumeNote(action) : Optional.empty();
        boolean tabGone = blocked.filter(TAB_GONE::equals).isPresent();
        // DONE 은 서버가 확인했거나 값 칸이라 사람의 말을 믿을 때만 나간다. 확인한 것이 아닌데 그사이 탭이 닫혔으면 사람의 말도 믿지 않는다
        boolean unconfirmed = loginDone && (proof == null || !proof.done() || tabGone && proof != LoginProof.CONFIRMED);
        if (tabGone && (screenNote.isPresent() || loginDone && !unconfirmed)) {
            // 다른 작업이 화면을 써 까닭과 함께 이어 가거나, 서버가 로그인 마침을 확인했다. 로그인은 탭이 아니라 브라우저에 남으므로 탭이 없어도 이어 간다(multi-task-card 「대화가 넘어간 로그인 카드」)
            blocked = Optional.empty();
        }
        boolean loginTabGone = loginDone && blocked.filter(TAB_GONE::equals).isPresent();
        Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
        if ((loginTabGone || quiet && unconfirmed) && subtaskId == null && assistantDecides(action) && movedOn(user, action)) {
            // 로그인을 확인하지 못했는데 사람이 이미 다음 메시지로 넘어갔다. 실패로 남기지 않고, 옛 답을 이어 가 같은 일을 다시 하지도 않는다
            handoffs.close(action, false, HandoffOutcome.MOVED_ON);
            return new HandoffCloseView(HandoffCloseResult.ALREADY_CLOSED);
        }
        HandoffOutcome closed = outcome == HandoffCloseOutcome.STOP ? HandoffOutcome.STOPPED
            : blocked.isPresent() ? HandoffOutcome.UNAVAILABLE : unconfirmed ? HandoffOutcome.DONE_UNCONFIRMED : HandoffOutcome.DONE;
        boolean usable = false;
        if (closed == HandoffOutcome.DONE && connectsPlugin(action)) {
            ConnectorReadiness ready = plugins.readinessOf(action.userId(), ServiceConnectArgs.connectorOf(action), action.agentId());
            if (ready != ConnectorReadiness.USABLE && ready != ConnectorReadiness.GONE) {
                return new HandoffCloseView(awaitReady(action, subtaskId, ready));
            }
            usable = ready == ConnectorReadiness.USABLE;
        }
        if (subtaskId != null && closed != HandoffOutcome.UNAVAILABLE) {
            return new HandoffCloseView(closeOfSubtask(user, action, closed, subtaskId));
        }
        if (HandoffOutcome.continues(closed)) {
            // 대화와 카드의 종류와 상관없이 서버가 사용자 메시지 없이 같은 답을 이어 간다(multi-task-card 스펙 DECISION26, DECISION35)
            String siteReference = siteNames.reference(action);
            // 성공을 확인했으면 위에서 막힘을 성공으로 바꿨다. 사이트의 막힘이 남아 있으면 다시 로그인하게 하는 글을 주지 않는다
            boolean siteBlocked = need == HandoffNeed.LOGIN && LoginCardDispatch.BLOCKED.equals(actions.loginDispatch(action.id()));
            String notDone = siteBlocked ? named(siteReference, LOGIN_BLOCKED) : unconfirmed ? named(siteReference, LOGIN_UNCONFIRMED) : null;
            String fixed = screenNote.map(note -> notDone != null ? notDone + " " + note + " 사용자에게 그 까닭도 알려 주세요."
                : "[" + siteReference + "] 사용자가 확인 카드를 마쳤어요. " + note + " 지금 화면을 다시 읽고 할 수 있는 데부터 이어 가세요. 사용자에게 그 까닭도 알려 주세요.")
                .orElseGet(() -> notDone != null ? notDone : handoffs.simpleAuthRefusal(action).map(refused -> named(siteReference, refused)).orElse(null));
            // 대화가 바빠 미루면 그사이 온 글도 담게 이어 가는 실행을 열 때 읽는다
            Supplier<String> text = () -> (fixed != null ? fixed : ConnectedTexts.resume(action, siteReference, () -> requests(action)))
                + laterWords(user, action, pressed, fixed == null && ConnectedTexts.listsRequests(action));
            LoginContinuationRequest request = new LoginContinuationRequest(user, conversationId, action.originExecutionId(), text, () -> {
                if (!pressed && leftUnanswered(user, action)) {
                    // 알림 줄도 남기지 않는다. 그 글 뒤에 줄이 생기면 다시 시도가 막힌다
                    handoffs.close(action, false, HandoffOutcome.MOVED_ON);
                    return false;
                }
                boolean didClose = handoffs.close(action, false, closed);
                if (didClose) {
                    handoffs.releaseSimpleAuth(action);
                    screenNote.ifPresent(note -> notice(conversationId, note));
                }
                return didClose;
            }, handoffId, new GiveBack(() -> {
                if (quiet) {
                    handoffs.giveBackAndNotify(action, closed);
                } else {
                    handoffs.giveBack(action, closed);
                }
            }, PRESS_AGAIN), null, null);
            if (usable) {
                // 연결을 확인했을 때만 연결은 끝났다고 알린다. 로그인을 확인하지 못했거나 연결이 끊겼으면 이어 가기의 기본 글을 그대로 쓴다
                request = request.withFailedNotice(ConnectedTexts.notContinued(handoffs.titleOf(ServiceConnectArgs.connectorOf(action))));
            }
            if (quiet || !need.signIn() && need != HandoffNeed.CONNECTION) {
                // 카드를 띄운 답이 아직 돌면 그 turn 이 닫힐 때 카드를 닫고 이어 간다. 값을 받는 카드의 단추는 답이 끝난 뒤 다시 누르게 거절한다
                return new HandoffCloseView(loginContinuation.resumeWhenIdle(request, () -> {
                    if (!quiet && handoffs.stillOpen(action)) {
                        // 카드는 닫지 않았다. 다시 누르라고 알린다. 미루는 사이 다른 길로 닫혔으면 누를 카드가 없다
                        handoffs.changed(action);
                        notice(conversationId, PRESS_AGAIN);
                    }
                }) ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED);
            }
            return new HandoffCloseView(loginContinuation.resume(request));
        }
        if (!handoffs.close(action, false, closed)) {
            return new HandoffCloseView(HandoffCloseResult.ALREADY_CLOSED);
        }
        if (blocked.isPresent()) {
            notice(conversationId, blocked.get());
            return new HandoffCloseView(HandoffCloseResult.UNAVAILABLE);
        }
        return new HandoffCloseView(stopped(user, action, siteNames.shown(action)));
    }


    /** 카드 뒤에 사람의 글이 있을 때 이어 갈지 비서가 정하는 카드인가. 승인한 주문서 채우기가 로그인에서 멈춘 줄은 그 승인이 이어 가므로 뺀다. */
    private static boolean assistantDecides(ConnectorAction action) {
        return action.handoff().need() == HandoffNeed.LOGIN && action.status() != ActionStatus.WAITING;
    }


    /**
     * 카드가 뜨거나 사람이 마지막으로 다룬 뒤 쓴 글이 답을 받지 못한 채 마지막 줄로 남았는가. 이어 간 답이 그 글 뒤에 저장되면 그 글의 다시 시도가 막히고, 그 글이 하던 일을 그만두게 했을 수도 있어 이어 가지
     * 않는다. 사람이 카드에서 직접 누르지 않은 마침에만, 대화의 차례를 잡은 뒤에 본다.
     */
    private boolean leftUnanswered(CurrentUser user, ConnectorAction action) {
        return assistantDecides(action) && movedOn(user, action) && chat.unanswered(action.conversationId());
    }


    /** 그 카드의 일을 부탁한 글부터 지금까지 사용자가 쓴 글이다. 연결 카드의 글에 쓴다. */
    private List<String> requests(ConnectorAction action) {
        return runs.requests(action.originExecutionId(), action.userId(), action.conversationId(), action.createdAt(), null);
    }


    /**
     * 로그인 카드가 뜬 뒤 사용자가 쓴 글과, 하던 일을 이어 갈지 정하는 기준이다(in-chat-login 스펙 REQ48). 서버는 글의 뜻을 읽지 않는다. 카드 뒤에 쓴 글이 없으면 비어 있다.
     *
     * @param pressed 사람이 카드에서 직접 눌러 닫는다
     * @param listed 마침 글이 이미 사용자의 글과 할 일을 정하는 기준을 담았다. 아직 답하지 않은 글만 더한다
     */
    private String laterWords(CurrentUser user, ConnectorAction action, boolean pressed, boolean listed) {
        if (!assistantDecides(action)) {
            return "";
        }
        List<String> waiting = runs.waiting(action.conversationId());
        boolean later = wroteAfter(user, action, action.handoff().at());
        if (waiting.isEmpty() && (listed || !later)) {
            return "";
        }
        InstructionSet set = instructions.current();
        String decide = listed ? "" : ConnectedTexts.decide(set.part(InstructionCatalog.LOGIN_CONTINUE, "rules"),
            runs.requestsWithStops(action.originExecutionId(), action.userId(), action.conversationId(), action.createdAt()), later && (pressed || !movedOn(user, action)));
        return waiting.isEmpty() ? decide : decide + ConnectedTexts.waiting(set.part(InstructionCatalog.LOGIN_CONTINUE, "waiting"), waiting);
    }


    /** 플러그인 연결을 부탁한 카드인가. 승인 줄에 적힌 연결 넘기기는 승인의 수명과 이어 가기를 따로 가지므로 뺀다. */
    private static boolean connectsPlugin(ConnectorAction action) {
        return action.status() == null && (action.handoff().need() == HandoffNeed.CONNECTION
            || ServiceConnectArgs.of(action).filter(ServiceConnectArgs::forPlugin).isPresent());
    }


    /**
     * 연결은 마쳤지만 비서가 그 플러그인을 아직 쓸 수 없는 카드를 기다림으로 닫는다. 비서를 실행하지 않고, 준비가 끝나면 {@code connector.ready} 가 이어 간다. 닫기를
     * 커밋한 뒤 바로 알려, 닫는 사이에 준비가 끝났거나 이미 실패한 것을 바로 끝낸다.
     */
    private HandoffCloseResult awaitReady(ConnectorAction action, Long subtaskId, ConnectorReadiness ready) {
        if (!handoffs.close(action, false, HandoffOutcome.AWAITING_READY)) {
            return HandoffCloseResult.ALREADY_CLOSED;
        }
        if (subtaskId == null && ready != ConnectorReadiness.FAILED) {
            notice(action.conversationId(), ConnectedTexts.WAITING);
        }
        events.publishEvent(new ConnectionAwaitingReady(action.publicId()));
        if (ready == ConnectorReadiness.FAILED) {
            return HandoffCloseResult.UNAVAILABLE;
        }
        return subtaskId == null ? HandoffCloseResult.CONNECTED : HandoffCloseResult.RESUMED;
    }


    /** 자리를 붙잡은 채 카드를 닫는다. 이미 닫혔거나 닫다가 실패하면 이어 갈 실행이 없으므로 붙잡은 자리를 놓는다. */
    private boolean closeHeld(CurrentUser user, ConnectorAction action, HandoffOutcome closed, Optional<BrowserTurnHold> held) {
        boolean done = false;
        try {
            done = handoffs.close(action, false, closed);
            return done;
        } finally {
            if (!done) {
                held.ifPresent(hold -> loginTurns.release(user.id(), hold));
            }
        }
    }


    private static String named(String site, String text) {
        return site == null || site.isBlank() ? text : "[" + site + "] " + text;
    }


    /**
     * 「다시 하기」 는 하위 작업의 막힌 주문서 준비 넘기기만 받는다(docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」). 닫기 사건이
     * 그 하위 작업을 다시 실행하고, 다시 실행 입력이 같은 카드로 준비를 처음부터 다시 하라고 한다({@link ConnectorSubtaskWaits}).
     */
    private HandoffCloseResult retry(ConnectorAction action) {
        Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
        var prepared = subtaskId == null ? null : offerWaits.offerOfHandoff(subtaskId, action.id()).orElse(null);
        if (prepared == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this handoff cannot be retried");
        }
        if (!prepared.live()) {
            // 준비 권한(30분)이 끝나 같은 카드로는 다시 하지 못한다. 그 카드는 시간 지남이라 화면이 다시 찾기를 안내한다
            throw new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "checkout preparation expired");
        }
        return handoffs.close(action, false, HandoffOutcome.RETRY) ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED;
    }


    /** 대화 turn 의 넘기기를 그만두고 닫았다. 이 요청이 처음 닫았으므로 마무리 답은 한 번이다. 비서가 쓰지 못하면 알림 줄이 대신 남는다. */
    private HandoffCloseResult stopped(CurrentUser user, ConnectorAction action, String site) {
        stopJudges(user, action);
        HandoffNeed need = action.handoff().need();
        String stopped = stoppedNotice(site, need);
        if (!stopReplies.start(user, action.conversationId(), action.originExecutionId(), siteNames.reference(action), need, stopped)) {
            notice(action.conversationId(), stopped);
        }
        return HandoffCloseResult.STOPPED;
    }


    /**
     * 로그인을 마친 플러그인의 연결을 빈 값으로 다시 확인한다. 통과하지 못하면 연결 상태를 바꾸지 않는다.
     *
     * @return 로그인됐는지의 근거. 도구가 분명히 답하지 않았으면 빈 값이고 앞서 안 근거를 그대로 쓴다
     */
    private Optional<LoginProof> reverify(CurrentUser user, String connectorId) {
        try {
            if (connectionService.register(user, connectorId, Map.of()).status() == ConnectionStatus.READY) {
                // 연결 화면의 등록과 같이 붙은 곳이 없으면 전문 에이전트를 붙이고 정기 작업을 켠다
                readyFollowUps.afterReady(user, connectorId);
                return Optional.of(LoginProof.CONFIRMED);
            }
            return Optional.empty();
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.CONNECTOR_LOGIN_REQUIRED && ex.code() != ErrorCode.CONNECTOR_CREDENTIAL_REJECTED) {
                // 확인 인프라 장애다. 연결 없이 닫히지 않게 알린다
                throw ex;
            }
            // 아직 로그인 전이다. 연결 상태는 그대로이고 닫기가 이어 간다
            log.info("로그인 뒤 연결 확인이 통과하지 못했다 connector={} code={}", connectorId, ex.code());
            return Optional.of(LoginProof.UNCONFIRMED);
        }
    }


    private static HandoffCloseView paymentView(PaymentFlowHooks.FinishResult result) {
        return new HandoffCloseView(switch (result) {
            case CHECKING -> HandoffCloseResult.CHECKING;
            case STOPPED -> HandoffCloseResult.STOPPED;
            case ALREADY_CLOSED -> HandoffCloseResult.ALREADY_CLOSED;
        });
    }


    /**
     * 그 카드를 띄운 뒤 주인이 그 대화에 메시지를 보냈는가. 카드를 두고 대화로 넘어갔다는 뜻이다. 로그인 카드는 메시지 뒤에 그 카드를 다시 다뤘으면 로그인을
     * 이어 하는 것이라 넘어간 것으로 보지 않는다.
     */
    private boolean movedOn(CurrentUser user, ConnectorAction action) {
        return wroteAfter(user, action, lastHandledAt(action));
    }


    private boolean wroteAfter(CurrentUser user, ConnectorAction action, Instant at) {
        return messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(action.conversationId(), MessageRole.USER, user.id(), at);
    }


    /** 사람이 그 카드를 마지막으로 다룬 시각이다. 다룬 적이 없거나 로그인 카드가 아니면 카드를 띄운 시각이다. */
    private static Instant lastHandledAt(ConnectorAction action) {
        Instant at = action.handoff().at();
        if (action.handoff().need() != HandoffNeed.LOGIN) {
            return at;
        }
        Instant activity = action.loginActivityAt();
        return activity.isAfter(at) ? activity : at;
    }


    /** 그만둔 넘기기의 알림 줄이다. 어느 사이트의 일인지 이름으로 적어 다른 일과 섞이지 않게 한다. */
    static String stoppedNotice(String site, HandoffNeed need) {
        return site + " " + need.stoppedNotice() + " " + OTHERS_KEPT;
    }


    /**
     * 하위 작업 실행의 넘기기는 대화에 글을 보내지 않으므로 답이 늘 {@code RESUMED} 다(multi-task-card 설계 DECISION4, DECISION5). 「다 했어요」 는 닫기
     * 사건을 받은 쪽이 같은 하위 작업을 다시 실행한다. 대화의 서버 이어 가기보다 먼저 본다.
     *
     * <p>「그만할래요」 는 넘기기를 먼저 닫지 않고 줄 그만두기를 거친다. 먼저 닫으면 닫기 사건이 그만두기보다 먼저 다시 실행을 청할 수 있다. 로그인 넘기기는 그
     * 줄만 그만두고, 뒤에 이어지는 줄은 그 줄을 결과 없는 끝난 앞 작업으로 보고 곧바로 시작한다(in-chat-login 스펙 REQ32, DECISION91). 그 밖의 넘기기는 그 줄과 뒤 줄을 그만둔다(multi-task-card
     * 설계 DECISION5). 그만두기의 정리가 이 넘기기를 닫고 남긴 탭도 놓는다. 승인한 실행이 돌면 아무것도 바꾸지 않고 {@code CONNECTOR_ACTION_EXECUTING} 이다.
     */
    private HandoffCloseResult closeOfSubtask(CurrentUser user, ConnectorAction action, HandoffOutcome closed, Long subtaskId) {
        if (closed != HandoffOutcome.STOPPED) {
            // 다시 실행한 하위 작업이 같은 열쇠로 청할 때까지 그 자리를 붙잡는다(browser-lock 설계의 「카드를 닫기 전의 표시」)
            Optional<BrowserTurnHold> held = loginTurns.holdUntilUsed(user.id(), action.originExecutionId());
            return closeHeld(user, action, closed, held) ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED;
        }
        boolean login = action.handoff().need().signIn();
        if (subtasks.stopSubtask(user.id(), subtaskId, login) == SubtaskStopResult.APPROVED_RUNNING) {
            throw new ApiException(ErrorCode.CONNECTOR_ACTION_EXECUTING, "an approved action of this subtask is running");
        }
        // 이미 끝난 줄이라 그만두기가 정리하지 않았으면 남은 카드만 닫는다. 이어 갈 실행이 없으므로 탭도 놓는다
        handoffs.close(action, true, closed);
        stopJudges(user, action);
        if (login) {
            // 그 줄을 기다리던 뒤 줄이 이제 시작할 수 있다
            subtasks.schedule(user.id());
        }
        return HandoffCloseResult.RESUMED;
    }


    /**
     * 그만둔 로그인 넘기기를 낸 실행의 도는 화면 판단을 멈춘다(in-chat-login 설계 「PR8 로그인에서 기다리던 작업만 그만두기」). 판단은 넘기기를 낸 실행으로
     * 찾으므로, 같은 실행의 다른 로그인 넘기기가 열려 있으면 그 카드의 판단일 수 있어 그대로 둔다. 대화의 다른 실행은 건드리지 않는다.
     */
    private void stopJudges(CurrentUser user, ConnectorAction action) {
        if (action.handoff().need() != HandoffNeed.LOGIN || action.originExecutionId() == null) {
            return;
        }
        boolean othersOpen = actions.findOpen(action.conversationId(), user.id()).stream()
            .anyMatch(open -> open.handoff() != null && open.handoff().need() == HandoffNeed.LOGIN && open.handoff().closedAt() == null
                && Objects.equals(open.originExecutionId(), action.originExecutionId()) && !Objects.equals(open.publicId(), action.publicId()));
        if (!othersOpen) {
            judgeRuns.stopFor(action.originExecutionId());
        }
    }


    /** 카드는 이미 닫혔으므로 알림 줄을 남기지 못해도 답은 그대로 준다. 실패하면 로그만 남긴다. */
    private void notice(Long conversationId, String text) {
        try {
            conversations.post(conversationId, text);
        } catch (RuntimeException ex) {
            log.warn("넘기기를 닫은 알림 줄을 남기지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
        }
    }


    /** 이어 갈 수 없는 까닭의 알림 줄이다. 이어 갈 수 있으면 비어 있다. 탭 확인이 CDP 를 부르므로 트랜잭션 밖에서 부른다. [이어 하기] 판정({@link StoppedWorkReads})도 쓴다. */
    Optional<String> blocked(ConnectorAction action) {
        if (action.risk() == ToolRisk.PURCHASE && action.status() == ActionStatus.WAITING
            && action.handoff().tab() == null && action.handoff().need() != HandoffNeed.PAYMENT_AUTH) {
            return Optional.of(PURCHASE_SCREEN_MISSING);
        }
        // 에이전트의 화면 조작은 연결 없이 Control Plane 이 한다
        boolean connected = ControlPlaneActions.owns(action) || connections.findByUserIdAndConnectorId(action.userId(), action.connectorId())
            .filter(connection -> connection.status() != ConnectionStatus.DISCONNECTED)
            .isPresent();
        if (!connected) {
            return Optional.of(CONNECTION_GONE);
        }
        return tabGone(action) ? Optional.of(TAB_GONE) : Optional.empty();
    }


    private boolean tabGone(ConnectorAction action) {
        return action.handoff().tab() != null && action.handoff().need().needsTab()
            && tabs.gone(keys.of(action), action.handoff().tab(), action.handoff().at());
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
