package com.bifos.assistant.connector.action.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.LoginEntrance;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.SiteLoggedIn;
import com.bifos.assistant.connector.action.application.port.LoginCardChoices;
import com.bifos.assistant.connector.action.application.port.SiteChangeRequests;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.connector.site.application.dto.RememberedConnect;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 에이전트 도구가 로그인 화면을 만나면 넘기기 줄을 적기 전에 저장한 로그인으로 다시 로그인하는지 본다(docs/features/browser/in-chat-login/design.md 의
 * 「PR3 같은 실행 안에서 이어 가기」 의 에이전트 도구, 설계 DECISION11). 다시 로그인과 저장소는 대역이다.
 */
@DisplayName("에이전트 도구의 로그인 요청과 다시 로그인")
class BrowserLoginRequesterTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Long ORIGIN = 31L;
    private static final Long CONVERSATION = 40L;

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final LoginEntrance entrance = mock(LoginEntrance.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginAlerts alerts = mock(SavedLoginAlerts.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ConnectorActionBodies bodies = mock(ConnectorActionBodies.class);
    private final ServiceConnectTabs connectTabs = mock(ServiceConnectTabs.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final SiteChangeRequests siteChanges = mock(SiteChangeRequests.class);
    private final LoginCardChoices choices = mock(LoginCardChoices.class);
    private final YieldedLoginCards yields = mock(YieldedLoginCards.class);
    private final ConnectorActionSignals signals = new ConnectorActionSignals(events, notifications, conversations);
    private final BrowserLoginRequester requester = new BrowserLoginRequester(actions, executions, conversations, events,
        Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC), relogin, entrance, logins, alerts, transactions, bodies, connectTabs, pages,
        new HandoffOpenings(actions, signals, notifications, conversations, mock(BrowserHumanHold.class)), siteChanges, cardKeys(), choices, yields);
    private final AtomicReference<ConnectorAction> saved = new AtomicReference<>();

    private final AgentExecution origin = mock(AgentExecution.class);


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(origin.id()).thenReturn(ORIGIN);
        when(origin.treeRootId()).thenReturn(1L);
        when(origin.subtaskId()).thenReturn(null);
        when(origin.userId()).thenReturn(OWNER.id());
        when(origin.conversationId()).thenReturn(CONVERSATION);
        when(origin.agentId()).thenReturn(3L);
        when(executions.findById(ORIGIN)).thenReturn(Optional.of(origin));
        AgentExecution other = mock(AgentExecution.class);
        when(other.userId()).thenReturn(OWNER.id());
        when(other.treeRootId()).thenReturn(1L);
        when(other.subtaskId()).thenReturn(null);
        when(executions.findById(30L)).thenReturn(Optional.of(other));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.empty());
        when(siteChanges.offer(any(), any(), anyString(), anyString(), any(), anyBoolean())).thenReturn(Optional.empty());
        when(siteChanges.replaceSameSite(any(), any(), any())).thenReturn(true);
        when(pages.read(any(), anyString())).thenReturn(Optional.of(new LoginPage("https://www.example.com/login", "www.example.com")));
        when(pages.screenForLoginRequest(any(), anyLong(), any(), anyString(), anyBoolean())).thenReturn(LoginScreenCheck.UNREADABLE);
        when(conversations.publicIdOf(CONVERSATION)).thenReturn(Optional.of(UUID.randomUUID()));
        when(actions.saveAndFlush(any(ConnectorAction.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            if (saved.get().publicId() == null) {
                // 저장할 때 붙는 공개 번호다
                ReflectionTestUtils.setField(saved.get(), "publicId", UUID.randomUUID());
            }
            return call.getArgument(0);
        });
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(
            mock(TransactionStatus.class)));
        doAnswer(call -> {
            ((Consumer<TransactionStatus>)call.getArgument(0)).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
    }


    @Test
    @DisplayName("다시 로그인을 마치면 카드와 알림 줄 없이 탭을 새로 고치고 relogged 를 돌려준다")
    void reloggedWritesNoRow() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "linkedin.com", LoginStep.DONE, null, null));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(conversations, never()).post(anyLong(), anyString());
        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(events).publishEvent(new SiteLoggedIn(OWNER.id(), ORIGIN, List.of(), "linkedin.com"));
        verify(actions, never()).saveAndFlush(any());
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("화면에서 로그인 필요를 확인한 요청은 그 맥락을 저장 로그인 판단에 전달한다")
    void requestedLoginKeepsJudgeContext() {
        when(relogin.attemptRequested(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "linkedin.com", LoginStep.DONE, null, null));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null, true, false, false).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(relogin).attemptRequested(browser(OWNER.id()), "TAB1", ORIGIN);
    }


    @Test
    @DisplayName("저장한 제공자로 바로 로그인하거나 다른 방식으로 넘어가도 알림 줄을 남기지 않는다")
    void directLoginWithoutNotice() {
        Relogin direct = new Relogin(ReloginOutcome.DONE, null, false, "linkedin.com", LoginStep.DONE, null, null)
            .withTries(List.of(ReloginTry.siteValues(ReloginTry.Result.NEXT), new ReloginTry("google.com", "Google", ReloginTry.Result.DONE)));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(direct);

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(conversations, never()).post(anyLong(), anyString());

        Relogin stopped = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "linkedin.com", LoginStep.HUMAN, null, null)
            .withTries(List.of(new ReloginTry("google.com", "Google", ReloginTry.Result.NEXT), new ReloginTry("kakao.com", "카카오", ReloginTry.Result.STOP)));
        when(relogin.attempt(browser(OWNER.id()), "TAB2", ORIGIN)).thenReturn(stopped);
        requester.requestLogin(OWNER, ORIGIN, "TAB2", null);

        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("다시 로그인이 끝나지 않으면 로그인 넘기기 줄을 적어 그 카드 번호를 돌려주고, 카드가 남은 로그인 탭을 이어받는다")
    void failedWritesRowAndAdoptsTab() {
        Relogin settled = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "linkedin.com", LoginStep.HUMAN, null,
            new LoginTab("LOGIN", "www.linkedin.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(settled);

        LoginCardResult card = requester.requestLogin(OWNER, ORIGIN, "TAB1", null);

        ConnectorAction row = saved.get();
        assertThat(card).isEqualTo(new LoginCardResult(BrowserLoginRequests.REQUESTED, row.publicId()));
        assertThat(row.handoff().need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(row.handoff().tab()).isEqualTo("TAB1");
        verify(alerts).blocked(OWNER.id(), settled);
        verify(logins).adopt(eq(row.publicId()), eq(browser(OWNER.id())), eq(settled));
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("사이트 연결이 연 탭의 로그인 신호는 then 을 이어받은 service_connect 줄을 적고, 인자를 암호문 칸으로 봉인한다")
    void connectTabWritesServiceConnectRow() {
        when(connectTabs.take(OWNER, origin, "TAB1")).thenReturn(Optional.of(new RememberedConnect("timetreeapp.com", true)));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("timetreeapp.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        assertThat(row.toolName()).isEqualTo(ControlPlaneActions.SERVICE_CONNECT);
        assertThat(row.handoff().need()).isEqualTo(HandoffNeed.LOGIN);
        verify(bodies).sealArgs(row, new ServiceConnectArgs("timetreeapp.com", true).json());
    }


    @Test
    @DisplayName("사이트 연결이 연 탭이 아니면 로그인할 사이트를 봉인한 browser_login 줄을 적는다")
    void otherTabWritesBrowserLoginRow() {
        when(connectTabs.take(OWNER, origin, "TAB1")).thenReturn(Optional.empty());
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("linkedin.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().toolName()).isEqualTo(ControlPlaneActions.BROWSER_LOGIN);
        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("linkedin.com", true).json());
    }


    @Test
    @DisplayName("사이트 변경 뒤 연결만 요청한 로그인은 연결 카드와 이어 갈 일 없음 설정을 유지한다")
    void resumesConnectOnlyAfterSiteChoice() {
        var origin = executions.findById(ORIGIN).orElseThrow();
        var connect = new ServiceConnectArgs("naver.com", false);
        when(siteChanges.offer(OWNER, origin, "naver.com", "TAB1", null, connect, false))
            .thenReturn(Optional.of(UUID.randomUUID()), Optional.empty());
        when(relogin.attemptRequested(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("naver.com"));

        assertThat(requester.requestConnect(OWNER, origin, "TAB1", "naver.com", false, false).status())
            .isEqualTo(BrowserLoginRequests.SITE_CHANGE_PENDING);
        assertThat(requester.resumeConnect(OWNER, origin, "TAB1", connect, null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().toolName()).isEqualTo(ControlPlaneActions.SERVICE_CONNECT);
        verify(bodies).sealArgs(saved.get(), connect.json());
    }


    @Test
    @DisplayName("연결만 부탁한 연결은 저장한 로그인으로 다시 로그인하면 로그인 카드 없이 연결 알림 줄만 남긴다")
    void connectReloggedPostsConnectedNotice() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null));
        AgentExecution origin = executions.findById(ORIGIN).orElseThrow();

        assertThat(requester.requestConnect(OWNER, origin, "TAB1", "naver.com", false, false).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(conversations).post(CONVERSATION, "연결됐어요. 이제 네이버 (naver.com) 일을 맡겨 주세요.");
        verify(conversations, times(1)).post(anyLong(), anyString());
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("사람 없는 실행의 다시 로그인이 인증번호 화면에서 멈추면 줄과 카드, 알림 줄 없이 로그인 탭을 닫고 unattended 를 돌려준다")
    void reloginOnlyDiscardsTabStoppedAtCode() {
        Relogin needsCode = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "example.com", LoginStep.CODE, null,
            new LoginTab("LOGIN", "login.example.com", () -> {
            }));
        when(relogin.attemptUnattended(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(needsCode);

        assertThat(requester.reloginOnly(OWNER, ORIGIN, "TAB1")).isEqualTo(BrowserLoginRequests.UNATTENDED);

        verify(relogin).discard(browser(OWNER.id()), needsCode);
        verify(relogin, never()).reload(any(), anyString());
        verify(relogin, never()).attempt(any(), anyString(), any());
        verify(actions, never()).saveAndFlush(any());
        verify(logins, never()).adopt(any(), any(), any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("사람 없는 실행의 다시 로그인이 끝나면 멈춘 탭을 새로 고치고 relogged 를, 다시 로그인이 예외로 끝나면 unattended 를 돌려준다")
    void reloginOnlyReloadsWhenDone() {
        when(relogin.attemptUnattended(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "example.com", LoginStep.DONE, null, null));

        assertThat(requester.reloginOnly(OWNER, ORIGIN, "TAB1")).isEqualTo(BrowserLoginRequests.RELOGGED);
        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(relogin, never()).discard(any(), any());

        when(relogin.attemptUnattended(browser(OWNER.id()), "TAB1", ORIGIN)).thenThrow(new IllegalStateException("cdp"));
        assertThat(requester.reloginOnly(OWNER, ORIGIN, "TAB1")).isEqualTo(BrowserLoginRequests.UNATTENDED);
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("줄을 적지 못하면 남은 로그인 탭을 닫고 예외를 그대로 낸다")
    void writeFailureDiscardsTab() {
        Relogin wrong = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.WRONG_PASSWORD, false, "linkedin.com", LoginStep.WRONG, null,
            new LoginTab("LOGIN", "www.linkedin.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(wrong);
        when(actions.saveAndFlush(any(ConnectorAction.class))).thenThrow(new IllegalStateException("duplicate"));

        assertThatThrownBy(() -> requester.requestLogin(OWNER, ORIGIN, "TAB1", null)).isInstanceOf(IllegalStateException.class);

        verify(relogin).discard(browser(OWNER.id()), wrong);
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("같은 사이트의 앞 카드를 새 카드로 바꾸지 못하면 다시 로그인이 남긴 로그인 탭을 닫고 예외를 그대로 낸다")
    void replaceFailureDiscardsTab() {
        ConnectorAction open = openCard("TAB1", "kakao.com");
        when(siteChanges.replaceSameSite(any(), any(), any())).thenReturn(false);
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://accounts.kakao.com/login", "accounts.kakao.com")));
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        Relogin code = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "kakao.com", LoginStep.CODE, null,
            new LoginTab("LOGIN", "accounts.kakao.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(code);

        assertThatThrownBy(() -> requester.requestLogin(OWNER, ORIGIN, "TAB1", null)).isInstanceOf(ApiException.class);

        verify(siteChanges).replaceSameSite(eq(OWNER), eq(open), any());
        verify(relogin).discard(browser(OWNER.id()), code);
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("바꿀 앞 카드를 찾다 실패하면 다시 로그인이 남긴 로그인 탭을 닫고 예외를 그대로 낸다")
    void openCardLookupFailureDiscardsTab() {
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN))
            .thenThrow(new IllegalStateException("connection lost"));
        Relogin code = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "kakao.com", LoginStep.CODE, null,
            new LoginTab("LOGIN", "accounts.kakao.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(code);

        assertThatThrownBy(() -> requester.requestLogin(OWNER, ORIGIN, "TAB1", null)).isInstanceOf(IllegalStateException.class);

        verify(relogin).discard(browser(OWNER.id()), code);
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("같은 실행과 탭의 줄이 이미 있으면 다시 로그인하지 않는다")
    void existingRowSkipsRelogin() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.CLOSED);

        verify(relogin, never()).attempt(any(), anyString(), any());
    }


    @Test
    @DisplayName("성공 알림 줄을 남기지 못해도 탭을 새로 고치고 relogged 를 돌려준다")
    void noticeFailureKeepsRelogged() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "linkedin.com", LoginStep.DONE, null, null));
        doThrow(new IllegalStateException("db")).when(conversations).post(anyLong(), anyString());

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("새로 연 탭에 로그인 칸이 없었으면 줄과 알림 줄 없이 로그인 탭을 닫고 멈춘 탭을 새로 고친 뒤 refreshed 를 돌려준다")
    void noLoginScreenRefreshesStuckTab() {
        Relogin stale = new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, "kakao.com", LoginStep.UNKNOWN, null,
            new LoginTab("LOGIN", "accounts.kakao.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(stale);

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REFRESHED);

        var order = inOrder(relogin);
        order.verify(relogin).discard(browser(OWNER.id()), stale);
        order.verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(actions, never()).saveAndFlush(any());
        verify(conversations, never()).post(anyLong(), anyString());
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("사이트 연결의 탭에 로그인 칸이 없었으면 멈춘 탭을 새로 고치고 연결 탭으로 기억한 뒤 로그인 화면이 아니라고 돌려준다")
    void connectNoLoginScreenIsNotLoginPage() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, "kakao.com", LoginStep.UNKNOWN, null, null));
        AgentExecution origin = executions.findById(ORIGIN).orElseThrow();

        assertThat(requester.requestConnect(OWNER, origin, "TAB1", "kakao.com", true, false).status()).isEqualTo(ServiceConnectRequests.NOT_LOGIN_PAGE);

        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(connectTabs).remember(OWNER.id(), ORIGIN, "TAB1", "kakao.com", true);
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("사이트 연결이 연 탭을 브라우저 도구가 읽다 로그인 칸 없는 새 탭을 만나면 실패가 아니라 refreshed 로 다시 읽게 한다")
    void connectTabNoLoginScreenRefreshesForTool() {
        when(connectTabs.take(OWNER, origin, "TAB1")).thenReturn(Optional.of(new RememberedConnect("kakao.com", true)));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, "kakao.com", LoginStep.UNKNOWN, null, null));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REFRESHED);

        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(connectTabs).remember(OWNER.id(), ORIGIN, "TAB1", "kakao.com", true);
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("다시 로그인이 남긴 로그인 탭은 같은 사이트의 앞 카드를 대신한 새 카드가 이어받는다")
    void replacementAdoptsLeftLoginTab() {
        ConnectorAction open = openCard("TAB1", "kakao.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        Relogin code = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "kakao.com", LoginStep.CODE, null,
            new LoginTab("LOGIN", "accounts.kakao.com", () -> {
            }));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(code);

        LoginCardResult card = requester.requestLogin(OWNER, ORIGIN, "TAB1", null);

        assertThat(card).isEqualTo(new LoginCardResult(BrowserLoginRequests.REQUESTED, saved.get().publicId()));
        verify(siteChanges).replaceSameSite(OWNER, open, saved.get());
        verify(logins).adopt(saved.get().publicId(), browser(OWNER.id()), code);
        verify(logins, never()).adopt(eq(open.publicId()), any(), any());
        verify(relogin, never()).discard(any(), any());
    }


    @Test
    @DisplayName("같은 사이트의 열린 로그인 카드가 있으면 탭이 달라도 새 카드로 바꾸고, 새 카드에 이번 비서 글을 두고 사람에게 알린다")
    void openCardOfSameSiteIsReplaced() {
        ConnectorAction open = openCard("TAB0", "kakao.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("kakao.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", "  카카오톡으로 온 확인을 눌러 주세요 ").status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().handoff().tab()).isEqualTo("TAB1");
        verify(siteChanges).replaceSameSite(OWNER, open, saved.get());
        verify(bodies).guideHandoff(saved.get(), "카카오톡으로 온 확인을 눌러 주세요");
        verify(notifications).notify(eq(OWNER.id()), any(), eq(HandoffNeed.LOGIN.title()), any(), any(), any());
    }


    @Test
    @DisplayName("로그인 카드를 저장하기 전에 그 하위 작업의 상품 카드를 로그인 뒤 이어 갈 수 있는 상태로 맞춘다")
    void preparesChoiceBeforeCard() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("kakao.com"));

        requester.requestLogin(OWNER, ORIGIN, "TAB1", null);

        var order = inOrder(choices, actions);
        order.verify(choices).opening(origin);
        order.verify(actions).saveAndFlush(any());
    }


    @Test
    @DisplayName("같은 탭의 열린 카드라도 그 카드가 다른 사이트에 로그인하는 중이면 바꾸지 않고 새 줄을 적는다")
    void sameTabCardOfOtherLoginSiteStays() {
        ConnectorAction open = openCard("TAB1", "kakao.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("naver.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().toolName()).isEqualTo(ControlPlaneActions.BROWSER_LOGIN);
        verify(siteChanges, never()).replaceSameSite(any(), any(), any());
    }


    @Test
    @DisplayName("승인한 실행이 같은 사이트의 로그인에서 멈춘 줄은 새 로그인 카드로 바꾸지 않는다")
    void waitingApprovalStays() {
        ConnectorAction approved = openCard("TAB0", "naver.com");
        when(approved.status()).thenReturn(ActionStatus.WAITING);
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(approved));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("naver.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(siteChanges, never()).replaceSameSite(any(), any(), any());
    }


    @Test
    @DisplayName("다시 로그인하는 사이 지금 탭의 사이트를 읽지 못하게 되면 같은 탭의 열린 카드만 새 카드로 바꾼다")
    void unreadableSiteReplacesSameTabOnly() {
        ConnectorAction sameTab = openCard("TAB1", "kakao.com");
        ConnectorAction otherTab = openCard("TAB0", "naver.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(sameTab, otherTab));
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://accounts.kakao.com/login", "accounts.kakao.com")),
            Optional.empty());
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped(""));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(siteChanges).replaceSameSite(OWNER, sameTab, saved.get());
    }


    @Test
    @DisplayName("다른 하위 작업이 같은 사이트의 로그인 카드를 띄워 두었으면 그 카드를 지금 하위 작업의 새 카드로 바꾼다")
    void openCardOfOtherSubtaskIsReplaced() {
        subtaskRun();
        ConnectorAction open = openCard("TAB0", "naver.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        when(relogin.attempt(browser(OWNER.id(), "subtask:5"), "TAB1", 32L)).thenReturn(Relogin.skipped("naver.com"));

        LoginCardResult card = requester.requestLogin(OWNER, 32L, "TAB1", null);

        assertThat(card).isEqualTo(new LoginCardResult(BrowserLoginRequests.REQUESTED, saved.get().publicId()));
        assertThat(saved.get().originExecutionId()).isEqualTo(32L);
        verify(siteChanges).replaceSameSite(OWNER, open, saved.get());
    }


    @Test
    @DisplayName("로그인 주소로 알린 요청도 다른 하위 작업의 같은 사이트 카드를 새 카드로 바꾸고, 새 카드에 로그인 요청 맥락을 남긴다")
    void loginAtReplacementKeepsRequestedContext() {
        subtaskRun();
        ConnectorAction open = openCard("TAB0", "naver.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));

        assertThat(requester.requestLoginAt(OWNER, 32L, "TAB1", "naver.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        verify(siteChanges).replaceSameSite(OWNER, open, row);
        verify(logins).unjudged(eq(row.publicId()), eq(browser(OWNER.id(), "subtask:5")), eq("naver.com"));
        verify(logins).loginRequested(row.publicId(), browser(OWNER.id(), "subtask:5"));
    }


    @Test
    @DisplayName("열린 로그인 카드가 여럿이면 다른 사이트의 카드는 두고, 다른 대화의 것이라도 같은 사이트의 카드를 바꾼다")
    void replacesSameSiteCardAcrossConversations() {
        ConnectorAction otherSite = openCard("TAB0", "naver.com");
        ConnectorAction otherConversation = openCard("TAB1", "kakao.com");
        when(otherConversation.conversationId()).thenReturn(99L);
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(
            List.of(otherSite, otherConversation));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("kakao.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(siteChanges).replaceSameSite(OWNER, otherConversation, saved.get());
        verify(siteChanges, never()).replaceSameSite(any(), eq(otherSite), any());
    }


    @Test
    @DisplayName("알림 도구가 판단 전에 보는 같은 실행과 탭의 줄은 열렸으면 login_requested, 닫혔으면 closed, 없으면 빈 값이고 requestLogin 과 같은 키로 찾는다")
    void existingRowByRequestKey() {
        ConnectorAction open = openCard("TAB1", "kakao.com");
        ConnectorAction closed = mock(ConnectorAction.class);
        ActionHandoff shut = ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-02T00:00:00Z"));
        shut.close(Instant.parse("2026-12-02T00:01:00Z"), HandoffOutcome.DONE);
        when(closed.handoff()).thenReturn(shut);
        Map<String, ConnectorAction> rows = new HashMap<>();
        when(actions.findByDedupeKey(anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(0))));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("linkedin.com"));
        requester.requestLogin(OWNER, ORIGIN, "TAB1", null);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(actions).findByDedupeKey(key.capture());
        rows.put(key.getValue(), open);

        assertThat(requester.existing(OWNER, ORIGIN, "TAB1").map(LoginCardResult::status)).contains(BrowserLoginRequests.REQUESTED);
        assertThat(requester.existing(OWNER, ORIGIN + 1, "TAB1")).isEmpty();
        rows.put(key.getValue(), closed);
        assertThat(requester.existing(OWNER, ORIGIN, "TAB1").map(LoginCardResult::status)).contains(BrowserLoginRequests.CLOSED);
    }


    @Test
    @DisplayName("사이트 연결이 연 탭에서 알려 service_connect 키로 적힌 같은 실행과 탭의 열린 로그인 카드도 이미 띄운 카드로 찾고, 다른 실행이나 다른 탭의 카드는 아니다")
    void existingFindsServiceConnectCard() {
        ConnectorAction card = openCard("TAB1", "kakao.com");
        when(card.originExecutionId()).thenReturn(ORIGIN);
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT))
            .thenReturn(List.of(card));

        assertThat(requester.existing(OWNER, ORIGIN, "TAB1").map(LoginCardResult::status)).contains(BrowserLoginRequests.REQUESTED);
        assertThat(requester.existing(OWNER, ORIGIN, "TAB2")).isEmpty();
        assertThat(requester.existing(OWNER, ORIGIN + 1, "TAB1")).isEmpty();
    }


    @Test
    @DisplayName("열린 로그인 넘기기의 멈춘 탭만 기다리는 탭이고, 다른 탭과 조회 실패는 기다리지 않는 탭이다")
    void waitingOnlyForOpenLoginTab() {
        ConnectorAction card = openCard("TAB1", "kakao.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN))
            .thenReturn(List.of(card));

        assertThat(requester.waiting(OWNER.id(), "TAB1")).isTrue();
        assertThat(requester.waiting(OWNER.id(), "TAB2")).isFalse();

        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN))
            .thenThrow(new IllegalStateException("db"));
        assertThat(requester.waiting(OWNER.id(), "TAB1")).isFalse();
    }


    @Test
    @DisplayName("새 로그인 줄에는 비서 글을 줄바꿈을 빈칸으로 바꾸고 40자로 잘라 봉인해 둔다. 카드 제목과 알림 글은 그대로다")
    void newRowKeepsCleanedGuide() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("naver.com"));
        String raw = "휴대폰으로 온\n인증번호 6자리를 넣어 주세요. 그 다음 로그인 상태 유지를 눌러 주세요";

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", raw).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ArgumentCaptor<String> guide = ArgumentCaptor.forClass(String.class);
        verify(bodies).guideHandoff(eq(saved.get()), guide.capture());
        assertThat(guide.getValue()).isEqualTo("휴대폰으로 온 인증번호 6자리를 넣어 주세요. 그 다음 로그인 상태 유…");
        verify(notifications).notify(eq(OWNER.id()), any(), eq(HandoffNeed.LOGIN.title()), any(), any(), any());
    }


    @Test
    @DisplayName("사이트 연결이 연 탭에서 적는 로그인 줄에도 비서 글을 둔다")
    void connectTabRowKeepsGuide() {
        when(connectTabs.take(OWNER, origin, "TAB1")).thenReturn(Optional.of(new RememberedConnect("timetreeapp.com", true)));
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("timetreeapp.com"));

        requester.requestLogin(OWNER, ORIGIN, "TAB1", "아이디와 비밀번호로 로그인해 주세요");

        verify(bodies).guideHandoff(saved.get(), "아이디와 비밀번호로 로그인해 주세요");
    }


    @Test
    @DisplayName("같은 실행과 탭으로 이미 적은 줄을 가리키면 앞 글을 그대로 두고 새 글을 적지 않는다")
    void sameRunAndTabKeepsEarlierGuide() {
        ConnectorAction open = openCard("TAB1", "kakao.com");
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(open));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", "새 안내").status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(bodies, never()).guideHandoff(any(), any());
    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인해 줄을 적지 않으면 비서 글을 버린다")
    void reloggedDropsGuide() {
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null));

        requester.requestLogin(OWNER, ORIGIN, "TAB1", "인증 번호를 넣어 주세요");

        verify(bodies, never()).guideHandoff(any(), any());
    }


    /** 하위 작업 5번의 실행 32번이다. */
    private void subtaskRun() {
        AgentExecution run = mock(AgentExecution.class);
        when(run.userId()).thenReturn(OWNER.id());
        when(run.id()).thenReturn(32L);
        when(run.conversationId()).thenReturn(CONVERSATION);
        when(run.agentId()).thenReturn(3L);
        when(run.subtaskId()).thenReturn(5L);
        when(executions.findById(32L)).thenReturn(Optional.of(run));
    }


    /** 그 사이트에 로그인하는 열린 카드다. */
    private ConnectorAction openCard(String tab, String site) {
        ConnectorAction card = mock(ConnectorAction.class);
        UUID publicId = UUID.randomUUID();
        when(card.id()).thenReturn(90L);
        when(card.userId()).thenReturn(OWNER.id());
        when(card.publicId()).thenReturn(publicId);
        when(card.conversationId()).thenReturn(CONVERSATION);
        when(card.originExecutionId()).thenReturn(30L);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, tab, Instant.parse("2026-12-02T00:00:00Z")));
        when(logins.site(any(), eq(publicId))).thenReturn(Optional.of(site));
        return card;
    }


    @Test
    @DisplayName("PR10: 로그인 주소로 알렸는데 저장한 로그인이 없으면 다시 로그인과 판단 없이 그 탭으로 줄을 적고, 진행 기록을 그 사이트의 판단 전으로 둔다")
    void loginUrlWithoutSavedWritesUnjudgedRow() {
        when(relogin.worthTrying(OWNER.id(), "coupang.com")).thenReturn(false);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", "로그인해 주세요", false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        assertThat(row.toolName()).isEqualTo(ControlPlaneActions.BROWSER_LOGIN);
        assertThat(row.handoff().need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(row.handoff().tab()).isEqualTo("TAB1");
        verify(logins).unjudged(eq(row.publicId()), eq(browser(OWNER.id())), eq("coupang.com"));
        verify(bodies).guideHandoff(row, "로그인해 주세요");
        verify(relogin, never()).attempt(any(), anyString(), any());
        verify(relogin, never()).attemptAtLoginUrl(any(), anyString(), any());
        verify(pages, never()).screen(any(), anyLong(), any(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("카드를 내기 전 판단에서 막힌 화면이면 판단 전 카드와 지금 화면의 카드 모두에 막힘을 남긴다")
    void blockedFirstScreenMarksNewCard() {
        when(relogin.worthTrying(OWNER.id(), "example.org")).thenReturn(false);
        when(pages.siteBlocked(browser(OWNER.id()), "TAB1", "example.org")).thenReturn(true);
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, false);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        when(relogin.attemptRequested(browser(OWNER.id()), "TAB2", ORIGIN)).thenReturn(Relogin.skipped("example.org"));
        when(pages.siteBlocked(browser(OWNER.id()), "TAB2", null)).thenReturn(true);
        requester.requestLogin(OWNER, ORIGIN, "TAB2", null, true, false, false);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }


    @Test
    @DisplayName("이 사이트에 저장한 로그인이 없어 새 카드를 내도, 그 전에 본 화면이 막힘이었으면 카드에 막힘을 남긴다")
    void unsavedSiteKeepsBlockFromReloginJudgment() {
        when(relogin.worthTrying(OWNER.id(), "coupang.com")).thenReturn(true);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("coupang.com").withSiteBlocked());
        when(relogin.siteSaved(OWNER.id(), "coupang.com")).thenReturn(false);

        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", null, false);

        verify(logins).unjudged(eq(saved.get().publicId()), eq(browser(OWNER.id())), eq("coupang.com"));
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }


    @Test
    @DisplayName("도구가 막힘으로 판단했으면 카드를 내는 사이 화면이 바뀌어도 로그인 주소의 카드, 지금 화면의 카드, 연결 카드에 모두 막힘을 남긴다")
    void judgedBlockReachesEveryCard() {
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, true);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        when(relogin.attemptRequested(browser(OWNER.id()), "TAB2", ORIGIN)).thenReturn(Relogin.skipped("example.org"));
        requester.requestLogin(OWNER, ORIGIN, "TAB2", null, true, true, false);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        AgentExecution origin = executions.findById(ORIGIN).orElseThrow();
        when(relogin.attempt(browser(OWNER.id()), "TAB3", ORIGIN)).thenReturn(Relogin.skipped("example.org"));
        requester.requestConnect(OWNER, origin, "TAB3", "example.org", true, true);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }


    @Test
    @DisplayName("같은 실행이 다시 알릴 때 막힘을 보았으면 이미 낸 카드에 남긴다. 그사이 만료된 카드도 같다")
    void secondCallMarksExistingCard() {
        for (boolean closed : List.of(false, true)) {
            ConnectorAction existing = mock(ConnectorAction.class);
            ActionHandoff handoff = mock(ActionHandoff.class);
            when(handoff.closedAt()).thenReturn(closed ? Instant.parse("2026-12-02T00:10:00Z") : null);
            when(existing.handoff()).thenReturn(handoff);
            when(existing.publicId()).thenReturn(UUID.randomUUID());
            when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

            requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", null, true);

            verify(logins).siteBlocked(existing.publicId(), OWNER.id());
        }
    }


    @Test
    @DisplayName("사이트 변경을 먼저 물으면 도구가 본 막힘을 고른 뒤의 카드가 쓰도록 함께 맡긴다")
    void choiceKeepsBlock() {
        UUID choice = UUID.randomUUID();
        when(siteChanges.offer(any(), any(), eq("example.org"), eq("TAB1"), any(), eq(true))).thenReturn(Optional.of(choice));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, true).cardId()).isEqualTo(choice);
        verify(logins, never()).siteBlocked(any(), anyLong());
    }


    @Test
    @DisplayName("줄을 적기 전에 같은 등록 도메인의 로그인 화면 호스트를 인자 끝에 넣는다")
    void writesLoginHostWhenScreenMatchesSite() {
        when(relogin.worthTrying(OWNER.id(), "naver.com")).thenReturn(false);
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://nid.naver.com/nidlogin.login", "nid.naver.com")));
        when(actions.findOpenHandoffsOfTool(anyLong(), anyString(), anyString())).thenReturn(List.of());

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "naver.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("naver.com", true).withLoginHost("nid.naver.com").json());
    }


    @Test
    @DisplayName("다시 로그인이 사이트를 알리지 않아도 요청할 때 읽은 화면의 사이트를 카드에 적는다")
    void writesRequestedSiteWhenReloginHasNone() {
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://login.example.org/", "login.example.org")));
        when(actions.findOpenHandoffsOfTool(anyLong(), anyString(), anyString())).thenReturn(List.of());
        when(relogin.attempt(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped(""));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("example.org", true).withLoginHost("login.example.org").json());
    }


    @Test
    @DisplayName("카드를 내기 전 판단이 막힘이 아니면 새 카드에 막힘을 남기지 않는다")
    void ordinaryFirstScreenDoesNotMarkCard() {
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, false);

        verify(logins, never()).siteBlocked(any(), anyLong());
    }


    @Test
    @DisplayName("로그인 화면의 등록 도메인이 카드 사이트와 다르면 인자 끝에 호스트를 넣지 않는다")
    void omitsLoginHostWhenScreenSiteDiffers() {
        when(relogin.worthTrying(OWNER.id(), "naver.com")).thenReturn(false);
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://accounts.google.com/", "accounts.google.com")));
        when(actions.findOpenHandoffsOfTool(anyLong(), anyString(), anyString())).thenReturn(List.of());

        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "naver.com", null, false);

        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("naver.com", true).json());
    }


    @Test
    @DisplayName("사이트 변경을 물어야 하면 선택 카드 번호만 돌려주고 자동 로그인과 새 카드 생성을 미룬다")
    void choiceComesBeforeRelogin() {
        UUID choice = UUID.randomUUID();
        when(siteChanges.offer(any(), any(), anyString(), anyString(), any(), anyBoolean())).thenReturn(Optional.of(choice));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, false))
            .isEqualTo(new LoginCardResult(BrowserLoginRequests.SITE_CHANGE_PENDING, choice));

        verify(relogin, never()).worthTrying(any(), anyString());
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("PR10: 저장한 로그인이 있으면 쿠키와 상관없이 로그인 주소 화면으로 저장한 로그인을 해 보고, 마치면 다시 없이 로그인했다는 알림 줄과 relogged 다")
    void loginUrlWithSavedLogsIn() {
        when(relogin.worthTrying(OWNER.id(), "linkedin.com")).thenReturn(true);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.DONE, null, false, "linkedin.com", LoginStep.DONE, null, null));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "linkedin.com", null, false).status()).isEqualTo(BrowserLoginRequests.RELOGGED);

        verify(siteChanges).loggedIn(OWNER, "linkedin.com");
        verify(conversations, never()).post(anyLong(), anyString());
        verify(relogin).reload(browser(OWNER.id()), "TAB1");
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("PR10: 첫 판단이 로그인 화면이 아니면(쿠키로 이미 로그인됨) 값을 꺼내지 않고 줄 없이 not_login 이다")
    void loginUrlAlreadyLoggedInIsNotLogin() {
        when(relogin.worthTrying(OWNER.id(), "linkedin.com")).thenReturn(true);
        Relogin notLogin = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN, false, "linkedin.com", LoginStep.NOT_LOGIN, null, null);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(notLogin);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "linkedin.com", null, false).status()).isEqualTo(BrowserLoginRequests.NOT_LOGIN);

        verify(actions, never()).saveAndFlush(any());
        verify(alerts, never()).blocked(anyLong(), any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("PR10: 그 사이트에 저장한 로그인이 있는데 끝나지 않으면(접근 제한, 화면에 없는 제공자) 판단 전 표시 없이 줄을 적어 카드가 그 화면을 판단한다")
    void loginUrlFailedRelogWritesJudgedRow() {
        when(relogin.worthTrying(OWNER.id(), "coupang.com")).thenReturn(true);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("coupang.com"));
        when(relogin.siteSaved(OWNER.id(), "coupang.com")).thenReturn(true);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().handoff().tab()).isEqualTo("TAB1");
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("PR10: 다른 사이트의 저장 줄로 간편 로그인을 해 봤다가 끝나지 않았으면 그 사이트 저장값이 없어도 판단 전 표시 없이 다시 로그인이 남긴 화면을 카드가 이어받는다")
    void loginUrlTriedProviderWithoutSiteRowAdopts() {
        when(relogin.worthTrying(OWNER.id(), "coupang.com")).thenReturn(true);
        Relogin tried = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "coupang.com", LoginStep.CODE, null, null);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(tried);
        when(relogin.siteSaved(OWNER.id(), "coupang.com")).thenReturn(false);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        verify(logins).adopt(row.publicId(), browser(OWNER.id()), tried);
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("PR10: 다른 사이트의 저장 줄만 있어 이 사이트에서 저장한 로그인을 해 보지 못했으면(접근 제한 화면 등) 저장한 로그인이 없을 때처럼 판단 전 줄을 적어 기본 칸 카드를 낸다")
    void loginUrlOtherSiteSavedOnlyWritesUnjudgedRow() {
        when(relogin.worthTrying(OWNER.id(), "coupang.com")).thenReturn(true);
        Relogin skipped = Relogin.skipped("coupang.com");
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(skipped);
        when(relogin.siteSaved(OWNER.id(), "coupang.com")).thenReturn(false);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", "로그인해 주세요", false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        assertThat(row.handoff().tab()).isEqualTo("TAB1");
        verify(logins).unjudged(row.publicId(), browser(OWNER.id()), "coupang.com");
        verify(logins, never()).adopt(any(), any(), any());
        verify(alerts, never()).blocked(anyLong(), any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("PR10: 같은 실행과 사이트로 적은 줄이 있으면 새 줄 없이 그 줄의 상태를 가리킨다")
    void loginUrlSecondCallSameRow() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(existing.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-02T00:00:00Z")));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB2", "coupang.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        assertThat(requester.existingAt(OWNER, ORIGIN, "coupang.com").map(LoginCardResult::status)).contains(BrowserLoginRequests.REQUESTED);

        verify(actions, never()).saveAndFlush(any());
        verify(relogin, never()).worthTrying(anyLong(), anyString());
    }


    @Test
    @DisplayName("로그인 주소로 알린 요청이 판단 전 카드를 적으면 그 카드도 로그인 요청 맥락으로 판단하게 한다")
    void unjudgedCardKeepsLoginRequest() {
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false);

        verify(logins).loginRequested(any(), eq(browser(OWNER.id())));
    }


    @Test
    @DisplayName("로그인 입구만 있는 화면이면 카드를 띄우기 전에 들어가고, 들어간 로그인 탭을 카드가 이어받는다")
    void entranceIsEnteredBeforeCard() {
        Relogin found = new Relogin(ReloginOutcome.LOGIN_ENTRANCE, null, false, "example.com", LoginStep.CREDENTIALS, null, null);
        Relogin entered = new Relogin(ReloginOutcome.FAILED, null, false, "example.com", LoginStep.CREDENTIALS, null,
            new LoginTab("LOGIN", "member.example.com", () -> {
            }));
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(true);
        when(relogin.attemptAtLoginUrl(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(found);
        when(entrance.enter(browser(OWNER.id()), "TAB1", "example.com", ORIGIN)).thenReturn(entered);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(logins).adopt(saved.get().publicId(), browser(OWNER.id()), entered);
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("저장한 로그인이 없어 다시 로그인을 건너뛴 지금 화면도 앞선 판단이 로그인 입구였으면 들어가 보고, 들어가지 못하면 카드 없이 알린다")
    void notEnteredWritesNoCard() {
        Relogin skipped = Relogin.skipped("example.com");
        when(relogin.attemptRequested(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(skipped);
        when(entrance.enter(browser(OWNER.id()), "TAB1", "example.com", ORIGIN))
            .thenReturn(new Relogin(ReloginOutcome.NOT_OPENED, null, false, "example.com", LoginStep.NOT_LOGIN, null, null));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null, true, false, true).status()).isEqualTo(BrowserLoginRequests.NOT_OPENED);

        verify(actions, never()).saveAndFlush(any());
        verify(logins, never()).loginRequested(any(), any());
    }


    @Test
    @DisplayName("판단한 화면이 로그인 입구가 아니면 새 로그인 탭을 열지 않고 지금처럼 카드를 띄운다")
    void ordinaryLoginScreenSkipsEntrance() {
        when(relogin.attemptRequested(browser(OWNER.id()), "TAB1", ORIGIN)).thenReturn(Relogin.skipped("example.com"));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null, true, false, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(entrance, never()).enter(any(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인 저장을 끈 사이트도 로그인 주소로 알린 화면이 로그인 입구뿐이면 들어간 뒤 카드를 띄운다")
    void entranceIsEnteredWhenSavingIsOff() {
        Relogin entered = new Relogin(ReloginOutcome.FAILED, null, false, "example.com", LoginStep.CREDENTIALS, null,
            new LoginTab("LOGIN", "member.example.com", () -> {
            }));
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(false);
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://www.example.com/", true, "example.com", false, true));
        when(entrance.enter(eq(browser(OWNER.id())), eq("TAB1"), eq("example.com"), eq(ORIGIN))).thenReturn(entered);

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(relogin, never()).attemptAtLoginUrl(any(), any(), any());
        verify(logins).adopt(saved.get().publicId(), browser(OWNER.id()), entered);
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("로그인 저장을 끈 사이트에서 알린 화면에 로그인 칸도 입구도 없으면 카드를 띄우지 않고 비서에게 돌려준다")
    void noCardWhenSavingIsOffAndNoLoginScreen() {
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(false);
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_OPENED, "https://www.example.com/", true, "example.com"));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false)).isEqualTo(LoginCardResult.of(BrowserLoginRequests.NOT_OPENED));

        assertThat(saved.get()).isNull();
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("로그인 저장을 끈 사이트가 이미 로그인돼 있으면 카드 없이 이어 가고, 넘어가는 중이거나 다른 사이트로 옮겨 간 화면이면 카드를 띄운다")
    void noCardOnlyWhenThisSiteIsSignedIn() {
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(false);
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true)).thenReturn(notLogin("example.com", true),
            notLogin("example.org", true), notLogin("example.com", false));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false)).isEqualTo(LoginCardResult.of(BrowserLoginRequests.NOT_LOGIN));
        assertThat(saved.get()).isNull();
        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
    }


    private static LoginScreenCheck notLogin(String site, boolean signedIn) {
        return new LoginScreenCheck(ScreenVerdict.NOT_LOGIN, "https://www." + site + "/", true, site, false, false, signedIn);
    }


    @Test
    @DisplayName("로그인 저장을 끈 사이트가 로그인을 막았다고 알린 화면이면 로그인 칸이 없어도 막힌 카드를 남긴다")
    void blockedCardStaysWhenSavingIsOff() {
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(false);
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_OPENED, "https://www.example.com/", true, "example.com"));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, true).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }


    @ParameterizedTest(name = "코드나 승인만 있는 화면 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앱 코드나 휴대폰 승인만 있는 로그인 화면이면 아이디 칸이 있는 기본 카드 대신, 화면을 판단하는 카드를 띄운다")
    void codeOnlyScreenDoesNotAskIdFirst(boolean codeOnly) {
        when(relogin.worthTrying(OWNER.id(), "example.com")).thenReturn(false);
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true)).thenReturn(
            new LoginScreenCheck(ScreenVerdict.LOGIN, "https://www.example.com/login", true, "example.com", false, false, false, codeOnly));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(logins, times(codeOnly ? 0 : 1)).unjudged(saved.get().publicId(), browser(OWNER.id()), "example.com");
        verify(logins).loginRequested(saved.get().publicId(), browser(OWNER.id()));
    }
}
