package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import org.springframework.context.ApplicationEventPublisher;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.connector.action.application.dto.SiteLoggedIn;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.scheduling.TaskScheduler;

/** 남긴 탭이 닫힌 로그인 카드의 「다 했어요」 다(docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인 카드」). */
class HandoffButtonsLoginTabTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Instant AT = Instant.parse("2026-12-07T05:19:04Z");
    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final CardLoginFinish logins = mock(CardLoginFinish.class);
    private final SubtaskExecutionRepository subtaskExecutions = mock(SubtaskExecutionRepository.class);
    private final HandoffSiteNames siteNames = mock(HandoffSiteNames.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final HandoffLoginTurns loginTurns = mock(HandoffLoginTurns.class);
    private final ContinuedRuns runs = mock(ContinuedRuns.class);
    private final ChatService chat = mock(ChatService.class);
    private final HandoffButtons buttons = new HandoffButtons(repository, handoffs, mock(ConnectorConnectionRepository.class), tabs,
        conversations, continuation, logins, subtaskExecutions, mock(SubtaskScheduler.class), siteNames, mock(HandoffStopReplies.class),
        mock(ConnectorConnectionService.class), mock(HandoffLoginJudgeRuns.class), messages, loginTurns,
        mock(SubtaskOfferWaits.class), mock(ConnectionReadyFollowUps.class), mock(ConnectedPlugins.class),
        runs, mock(ApplicationEventPublisher.class), new StaticListableBeanFactory().getBeanProvider(PaymentFlowHooks.class), cardKeys(), InstructionTestSupport.sets(), chat);


    /** 비서 turn 의 에이전트 브라우저 로그인 카드다. 남긴 탭은 이미 닫혔다. */
    private UUID goneLoginCard() {
        UUID id = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(id);
        when(action.userId()).thenReturn(7L);
        when(action.conversationId()).thenReturn(40L);
        when(action.originExecutionId()).thenReturn(501L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN));
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", AT));
        when(action.loginActivityAt()).thenReturn(AT);
        when(repository.findByPublicId(id)).thenReturn(Optional.of(action));
        when(tabs.gone(browser(7L), "TAB1", AT)).thenReturn(true);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.UNCONFIRMED);
        when(siteNames.shown(action)).thenReturn("네이버 (naver.com)");
        when(siteNames.reference(action)).thenReturn("naver.com");
        when(handoffs.close(any(ConnectorAction.class), eq(false), any())).thenReturn(true);
        // 비서 turn 의 카드다. 모의 객체의 기본값 0 은 하위 작업 번호로 읽힌다
        when(subtaskExecutions.findSubtaskId(501L)).thenReturn(null);
        return id;
    }


    @Test
    @DisplayName("창 번호가 없는 예전 구매 카드는 사용자에게 주문서를 다시 준비하라고 알린다")
    void oldPurchaseCardRequiresFreshCheckout() {
        UUID id = goneLoginCard();
        var card = repository.findByPublicId(id).orElseThrow();
        when(card.risk()).thenReturn(ToolRisk.PURCHASE);
        when(card.status()).thenReturn(ActionStatus.WAITING);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.DEVICE_CHECK, null, AT));

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);
        verify(conversations).post(40L, HandoffButtons.PURCHASE_SCREEN_MISSING);
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("화면이 넘어간 인증 카드를 마치면 사용자에게 이유가 보이고 비서는 같은 이유를 받아 이어 간다")
    void resumesChangedScreenOnServer() {
        UUID id = goneLoginCard();
        var card = repository.findByPublicId(id).orElseThrow();
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.DEVICE_CHECK, "TAB1", AT));
        String reason = "그사이 다른 작업이 브라우저 화면을 썼어요.";
        when(loginTurns.resumeNote(card)).thenReturn(Optional.of(reason));
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(call -> {
            var request = call.getArgument(0, LoginContinuationRequest.class);
            assertThat(request.text()).startsWith("[naver.com]").contains(reason).doesNotContain("네이버");
            return request.close().getAsBoolean();
        });

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        verify(conversations).post(40L, reason);
    }


    @ParameterizedTest(name = "서버가 로그인을 확인함 {0}, 하위 작업 {1}, 닫은 까닭 {2}")
    @CsvSource({"false,false,DONE_UNCONFIRMED", "false,true,DONE_UNCONFIRMED", "true,false,DONE", "true,true,DONE"})
    @DisplayName("탭이 닫히고 그사이 다른 작업이 브라우저를 쓴 로그인 카드는 이어 가되, 서버가 확인한 로그인이 아니면 로그인을 마친 것으로 남기거나 알리지 않는다")
    void goneLoginTabAfterOtherWorkIsUnconfirmed(boolean loggedIn, boolean subtask, HandoffOutcome outcome) {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        when(loginTurns.resumeNote(card)).thenReturn(Optional.of("그사이 다른 작업이 브라우저 화면을 썼어요."));
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(loggedIn ? LoginProof.CONFIRMED : LoginProof.UNCONFIRMED);
        if (subtask) {
            when(subtaskExecutions.findSubtaskId(501L)).thenReturn(95L);
        }
        when(loginTurns.hold(any(), any())).thenReturn(Optional.empty());
        // 닫기는 실제 코드로 돌려 로그인을 마친 사건이 나가는지까지 본다
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        BrowserLogins records = mock(BrowserLogins.class);
        when(records.site(any(), any())).thenReturn(Optional.of("naver.com"));
        TaskScheduler scheduler = mock(TaskScheduler.class);
        when(scheduler.getClock()).thenReturn(Clock.fixed(AT, ZoneOffset.UTC));
        ConnectorHandoffs closer = ConnectorHandoffsLoginEndTest.handoffs(repository, scheduler, events, records);
        when(repository.close(anyList(), any(), any())).thenReturn(1);
        when(handoffs.close(any(ConnectorAction.class), eq(false), any())).thenAnswer(call -> closer.close(call.getArgument(0), false, call.getArgument(2)));
        when(continuation.resume(any())).thenAnswer(call -> {
            LoginContinuationRequest request = call.getArgument(0);
            if (loggedIn) {
                assertThat(request.text()).contains("사용자가 확인 카드를 마쳤어요");
            } else {
                assertThat(request.text()).contains(HandoffButtons.LOGIN_UNCONFIRMED).contains("그사이 다른 작업이");
            }
            assertThat(request.close().getAsBoolean()).isTrue();
            return HandoffCloseResult.RESUMED;
        });

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(repository).close(anyList(), any(), eq(outcome));
        verify(events, times(loggedIn ? 1 : 0)).publishEvent(any(SiteLoggedIn.class));
    }


    @ParameterizedTest(name = "다른 작업이 브라우저를 씀 {0}")
    @CsvSource({"false", "true"})
    @DisplayName("탭이 닫혀 화면 확인을 지나간 로그인 카드는, 그 직후 브라우저가 내려가는 중이라 탭이 닫히지 않았다고 답해도 로그인을 마친 것으로 닫지 않는다")
    void changedGoneAnswerIsNotDone(boolean usedByOther) {
        UUID id = goneLoginCard();
        when(tabs.gone(any(), any(), any())).thenReturn(true, false);
        when(logins.confirmApproval(any(), any(), any(), any(), any()))
            .thenAnswer(call -> ((BooleanSupplier)call.getArgument(4)).getAsBoolean() ? LoginProof.UNCONFIRMED : LoginProof.TRUSTED);
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        when(loginTurns.resumeNote(card)).thenReturn(usedByOther ? Optional.of("그사이 다른 작업이 브라우저 화면을 썼어요.") : Optional.empty());
        when(continuation.resume(any())).thenAnswer(call -> {
            ((LoginContinuationRequest)call.getArgument(0)).close().getAsBoolean();
            return HandoffCloseResult.RESUMED;
        });

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE_UNCONFIRMED));
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE));
    }


    @Test
    @DisplayName("값 칸이라 사람의 말을 믿은 카드도 닫는 사이 탭이 닫혔으면 로그인을 마친 것으로 닫지 않는다")
    void trustedCardWithGoneTabIsNotDone() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.TRUSTED);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
    }


    @Test
    @DisplayName("화면이 그대로인 기기 인증 카드도 서버가 카드를 띄운 실행의 번호와 사이트 이름을 붙인 글로 이어 가고, 대화가 바쁘면 미루게 한다")
    void continuesCurrentScreenOnServer() {
        UUID id = goneLoginCard();
        var card = repository.findByPublicId(id).orElseThrow();
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.DEVICE_CHECK, "TAB1", AT));
        when(tabs.gone(browser(7L), "TAB1", AT)).thenReturn(false);
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(call -> {
            LoginContinuationRequest request = call.getArgument(0);
            assertThat(request.originExecutionId()).isEqualTo(501L);
            assertThat(request.card()).isEqualTo(id);
            assertThat(request.text()).isEqualTo(HandoffNeed.DEVICE_CHECK.doneFor("naver.com", false));
            verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), any());
            return request.close().getAsBoolean();
        });

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        verify(handoffs).close(card, false, HandoffOutcome.DONE);
        verify(continuation, never()).resume(any());
    }


    @ParameterizedTest(name = "사람이 단추를 누름 {0}")
    @CsvSource({"true", "false"})
    @DisplayName("로그인 카드를 닫은 뒤 이어 가는 실행을 시작하지 못하면 카드를 다시 열고, 서버가 닫은 카드면 알림도 다시 낸다")
    void givesLoginCardBackWhenNotStarted(boolean pressed) {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        List<LoginContinuationRequest> requests = new ArrayList<>();
        when(continuation.resume(any())).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return HandoffCloseResult.RESUMED;
        });
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(call -> requests.add(call.getArgument(0)));

        HandoffCloseResult result = pressed ? buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE) : buttons.closeByServer(OWNER, card).result();

        assertThat(result).isEqualTo(HandoffCloseResult.RESUMED);
        LoginContinuationRequest.GiveBack giveBack = requests.getFirst().giveBack();
        assertThat(giveBack.notice()).isEqualTo(HandoffButtons.PRESS_AGAIN);
        giveBack.reopen().run();
        verify(handoffs, times(pressed ? 1 : 0)).giveBack(card, HandoffOutcome.DONE);
        verify(handoffs, times(pressed ? 0 : 1)).giveBackAndNotify(card, HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("서버가 로그인 마침을 확인했으면 탭이 없어도 실패로 닫지 않고 같은 답을 이어 간다")
    void confirmedLoginContinuesWithoutTab() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(continuation).resume(any());
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("서버가 대신 닫는 로그인 카드는 카드를 띄운 답이 돌고 있을 수 있어 바로 이어 가지 않고 대화가 비면 이어 가도록 미룬다")
    void serverCloseDefersLoginContinuation() {
        UUID id = goneLoginCard();
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();

        assertThat(buttons.closeByServer(OWNER, card).result()).isEqualTo(HandoffCloseResult.RESUMED);

        verify(continuation).resumeWhenIdle(any(), any());
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("사람이 카드를 둔 채 다음 메시지를 보냈으면 탭이 없어도 실패 알림 없이 닫고 옛 답을 이어 가지 않는다")
    void movedOnClosesQuietly() {
        UUID id = goneLoginCard();
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
        verify(continuation, never()).resume(any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("대화에 글을 쓴 뒤 로그인 카드를 다시 다뤘으면, 로그인이 끝난 뒤 비서가 하던 일을 이어 간다")
    void handledCardAfterMessageContinues() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(card.loginActivityAt()).thenReturn(AT.plusSeconds(30));
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);

        assertThat(buttons.closeConfirmed(OWNER, card).result()).isEqualTo(HandoffCloseResult.RESUMED);

        verify(continuation).resumeWhenIdle(any(), any());
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
    }


    @Test
    @DisplayName("그만하라고 쓴 뒤 앱에서 승인하자 웹이 스스로 보낸 마침이 도는 답 때문에 거절되고 서버가 카드를 닫으면, 비서에게 카드를 다시 다뤘다고 알리지 않는다")
    void refusedAutoFinishIsNotHandled() {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        touchMovesActivity(card);
        when(runs.requestsWithStops(501L, 7L, 40L, card.createdAt())).thenReturn(List.of("메일함 정리해 줘", "그만해"));
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resume(any())).thenThrow(new ApiException(ErrorCode.CONVERSATION_BUSY, "answer is still running"));

        assertThatThrownBy(() -> buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE_AUTO)).isInstanceOf(ApiException.class);

        verify(loginTurns, never()).touched(any());
        assertThat(confirmed(card).text()).endsWith("2. 그만해").doesNotContain("[카드 조작]\n");
    }


    @ParameterizedTest(name = "단추 {0}")
    @EnumSource(value = HandoffCloseOutcome.class, names = {"DONE", "DONE_UNCONFIRMED"})
    @DisplayName("글을 쓴 뒤 사람이 마침 단추를 직접 누르면, 그 요청으로 이어 가는 비서에게 카드를 다시 다뤘다고 알리고 거절될 때를 위해 시각도 적는다")
    void pressTellsHandledAtOnce(HandoffCloseOutcome pressed) {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        when(tabs.gone(any(), any(), any())).thenReturn(false);
        messageSentAt(AT.plusSeconds(10));
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        List<LoginContinuationRequest> requests = new ArrayList<>();
        when(continuation.resume(any())).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return HandoffCloseResult.RESUMED;
        });

        buttons.close(OWNER, 40L, id, pressed);

        assertThat(requests.getFirst().text()).contains("[카드 조작]\n");
        verify(loginTurns).touched(card);
    }


    @Test
    @DisplayName("글의 답이 실패한 뒤 사람이 카드에 값을 내 로그인을 끝냈으면, 웹이나 서버가 스스로 닫아도 하던 일을 이어 간다")
    void handledCardContinuesOverUnanswered() {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(card.loginActivityAt()).thenReturn(AT.plusSeconds(30));
        when(chat.unanswered(40L)).thenReturn(true);

        assertThat(confirmed(card).close().getAsBoolean()).isTrue();

        verify(handoffs).close(card, false, HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("사람만 누르는 이어서 하기가 거절돼 카드가 남으면, 뒤에 서버가 닫을 때 비서에게 카드를 다시 다뤘다고 알린다")
    void refusedUnconfirmedPressIsHandled() {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        touchMovesActivity(card);
        ApiException refused = new ApiException(ErrorCode.CONVERSATION_BUSY, "login is still running");
        when(logins.continueUnconfirmed(any(), any())).thenThrow(refused);

        assertThatThrownBy(() -> buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE_UNCONFIRMED)).isSameAs(refused);

        assertThat(confirmed(card).text()).contains("[카드 조작]\n");
    }


    private void touchMovesActivity(ConnectorAction card) {
        when(loginTurns.touched(card)).thenAnswer(call -> {
            when(card.loginActivityAt()).thenReturn(AT.plusSeconds(30));
            return true;
        });
    }


    @Test
    @DisplayName("카드 뒤에 쓴 글이 답을 받지 못한 채 남았으면, 로그인을 확인했어도 이어 가지 않고 알림 줄도 남기지 않아 그 글을 다시 시도할 수 있다")
    void unansweredMessageIsNotCovered() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(chat.unanswered(40L)).thenReturn(true);
        LoginContinuationRequest request = confirmed(card);

        assertThat(request.close().getAsBoolean()).isFalse();

        verify(handoffs).close(card, false, HandoffOutcome.MOVED_ON);
        verify(handoffs, never()).close(card, false, HandoffOutcome.DONE);
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @ParameterizedTest(name = "마침 {0}")
    @CsvSource({"DONE,true", "DONE_UNCONFIRMED,true", "DONE_AUTO,false"})
    @DisplayName("답을 받지 못한 글이 남았어도 사람이 카드에서 직접 눌렀으면 이어 가고, 로그인이 끝난 카드를 웹이 스스로 닫는 마침이면 이어 가지 않는다")
    void pressedCardContinuesOverUnanswered(HandoffCloseOutcome outcome, boolean continued) {
        UUID id = goneLoginCard();
        ConnectorAction card = repository.findByPublicId(id).orElseThrow();
        when(tabs.gone(any(), any(), any())).thenReturn(false);
        messageSentAt(AT.plusSeconds(10));
        when(chat.unanswered(40L)).thenReturn(true);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(continuation.resume(any())).thenAnswer(call -> call.getArgument(0, LoginContinuationRequest.class).close().getAsBoolean()
            ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED);

        assertThat(buttons.close(OWNER, 40L, id, outcome)).isEqualTo(continued ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED);

        verify(handoffs, times(continued ? 0 : 1)).close(card, false, HandoffOutcome.MOVED_ON);
    }


    @Test
    @DisplayName("카드 뒤에 쓴 글이 없으면 카드를 띄운 답이 실패로 끝났어도 전처럼 이어 간다")
    void unansweredOriginStillContinues() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        when(chat.unanswered(40L)).thenReturn(true);

        assertThat(confirmed(card).close().getAsBoolean()).isTrue();

        verify(handoffs).close(card, false, HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("로그인을 확인하지 못한 카드를 마쳤고 뒤에 쓴 글이 있으면, 확인하지 못했다는 글을 남긴 채 기준을 붙이고 로그인이 끝났다고 답하지 못하게 한다")
    void unconfirmedLoginIsNotCalledDone() {
        UUID id = goneLoginCard();
        when(tabs.gone(any(), any(), any())).thenReturn(false);
        messageSentAt(AT.plusSeconds(10));
        List<LoginContinuationRequest> requests = new ArrayList<>();
        when(continuation.resume(any())).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return HandoffCloseResult.RESUMED;
        });

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE_UNCONFIRMED);

        assertThat(requests.getFirst().text()).contains(HandoffButtons.LOGIN_UNCONFIRMED, "로그인이 끝났다고 하지 않는다")
            .doesNotContain(HandoffNeed.LOGIN.done(), "로그인은 끝났고");
    }


    @Test
    @DisplayName("로그인 카드를 그만두면 카드를 다시 다룬 것으로 적지 않는다")
    void stopIsNotHandled() {
        UUID id = goneLoginCard();

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.STOP);

        verify(loginTurns, never()).touched(any());
    }


    @ParameterizedTest(name = "뒤에 쓴 글 {0}")
    @ValueSource(strings = {"어디까지 했어?", "그만해", "그건 됐고 내일 날씨 알려 줘"})
    @DisplayName("대화에 글을 쓴 뒤 카드를 다시 다루지 않고 앱에서 승인만 해도, 서버는 글의 뜻을 가르지 않고 하던 일과 그 글과 정하는 기준을 비서에게 주어 이어 갈지 비서가 정하게 한다")
    void approvalAfterMessageLetsAssistantDecide(String later) {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(runs.requestsWithStops(501L, 7L, 40L, card.createdAt())).thenReturn(List.of("메일함 정리해 줘", later));
        LoginContinuationRequest request = confirmed(card);

        assertThat(request.text()).startsWith(HandoffNeed.LOGIN.doneFor("naver.com", false))
            .contains("로그인 때문에 멈춘 일을 이어 갈지 스스로 정한다")
            .endsWith("[사용자가 쓴 글]\n1. 메일함 정리해 줘\n2. " + later)
            .doesNotContain("[카드 조작]\n", "[아직 답하지 않은 글]\n");
        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
    }


    @Test
    @DisplayName("글을 쓴 뒤 카드를 다시 다뤘어도 그 글을 비서에게 함께 주고, 카드를 다시 다룬 사실도 알린다")
    void handledCardTellsAssistantBoth() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(card.loginActivityAt()).thenReturn(AT.plusSeconds(30));
        when(runs.requestsWithStops(501L, 7L, 40L, card.createdAt())).thenReturn(List.of("메일함 정리해 줘", "그만해"));

        assertThat(confirmed(card).text()).contains("[카드 조작]\n사용자가 마지막 글을 쓴 뒤 이 로그인 카드를 다시 다뤘다.").endsWith("2. 그만해");
    }


    @Test
    @DisplayName("카드가 뜬 뒤 쓴 글이 없으면 정하는 기준을 붙이지 않고 전과 같은 글로 이어 간다")
    void noLaterMessageKeepsDoneText() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();

        assertThat(confirmed(card).text()).isEqualTo(HandoffNeed.LOGIN.doneFor("naver.com", false));
    }


    @Test
    @DisplayName("이어 가기를 미룬 동안 온 글과 다음 차례를 기다리는 글도 이어 가는 실행을 열 때 비서에게 준다")
    void readsMessagesWhenOpened() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        LoginContinuationRequest request = confirmed(card);
        when(runs.requestsWithStops(501L, 7L, 40L, card.createdAt())).thenReturn(List.of("메일함 정리해 줘"));
        when(runs.waiting(40L)).thenReturn(List.of("그만해"));

        assertThat(request.text()).contains("[사용자가 쓴 글]\n1. 메일함 정리해 줘").endsWith("[아직 답하지 않은 글]\n1. 그만해");
    }


    @Test
    @DisplayName("글을 쓴 뒤 앱에서 승인한 로그인을 서버가 두 번 알려도, 카드는 한 번만 닫혀 두 번째는 이어 가지 않는다")
    void approvalContinuesOnce() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));
        when(handoffs.close(any(ConnectorAction.class), eq(false), any())).thenReturn(true, false);
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(call -> call.getArgument(0, LoginContinuationRequest.class).close().getAsBoolean());

        assertThat(buttons.closeConfirmed(OWNER, card).result()).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(buttons.closeConfirmed(OWNER, card).result()).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
    }


    @Test
    @DisplayName("서버가 닫으려는 카드의 로그인을 확인하지 못했고 사람이 이미 글을 보냈으면 전처럼 이어 가지 않는다")
    void unconfirmedServerCloseStaysMovedOn() {
        ConnectorAction card = repository.findByPublicId(goneLoginCard()).orElseThrow();
        messageSentAt(AT.plusSeconds(10));

        assertThat(buttons.closeByServer(OWNER, card).result()).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
        verify(continuation, never()).resumeWhenIdle(any(), any());
    }


    /** 서버가 로그인을 확인해 카드를 닫게 하고, 이어 가는 요청을 돌려준다. */
    private LoginContinuationRequest confirmed(ConnectorAction card) {
        List<LoginContinuationRequest> requests = new ArrayList<>();
        when(continuation.resumeWhenIdle(any(), any())).thenAnswer(call -> requests.add(call.getArgument(0)));
        assertThat(buttons.closeConfirmed(OWNER, card).result()).isEqualTo(HandoffCloseResult.RESUMED);
        return requests.getFirst();
    }


    /** 주인이 그 시각에 대화에 글을 하나 보냈다. */
    private void messageSentAt(Instant sent) {
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(eq(40L), eq(MessageRole.USER), eq(7L), any()))
            .thenAnswer(call -> sent.isAfter(call.getArgument(3)));
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 로그인에서 멈춘 줄은 대화가 넘어가도 닫으면 승인이 이어 가므로 지금처럼 이어 갈 수 없다고 닫는다")
    void waitingApprovalKeepsUnavailable() {
        UUID id = goneLoginCard();
        when(repository.findByPublicId(id).orElseThrow().status()).thenReturn(ActionStatus.WAITING);
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs, never()).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.MOVED_ON));
    }


    @Test
    @DisplayName("하위 작업의 로그인 카드는 대화가 넘어가도 같은 줄의 일이라 지금처럼 이어 갈 수 없다고 닫는다")
    void subtaskCardKeepsUnavailable() {
        UUID id = goneLoginCard();
        when(subtaskExecutions.findSubtaskId(501L)).thenReturn(95L);
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(40L, MessageRole.USER, 7L, AT)).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.UNAVAILABLE));
        verify(conversations).post(40L, HandoffButtons.TAB_GONE);
    }
}
