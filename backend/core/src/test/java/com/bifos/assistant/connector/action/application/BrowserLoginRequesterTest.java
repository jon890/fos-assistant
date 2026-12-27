package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.assistantlogin.application.service.AssistantLogins;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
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
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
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
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 에이전트 도구가 로그인 화면을 만나면 저장한 로그인을 써 볼 수 있다고 비서에게 한 번 알리고, 그 밖에는 로그인 카드를 적는지 본다
 * (docs/features/browser/assistant-login/design.md 의 "다른 입구"). 저장소와 브라우저는 대역이다.
 */
@DisplayName("에이전트 도구의 로그인 요청")
class BrowserLoginRequesterTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Long ORIGIN = 31L;
    private static final Long CONVERSATION = 40L;

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final AssistantLogins assistant = mock(AssistantLogins.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ConnectorActionBodies bodies = mock(ConnectorActionBodies.class);
    private final ServiceConnectTabs connectTabs = mock(ServiceConnectTabs.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final SiteChangeRequests siteChanges = mock(SiteChangeRequests.class);
    private final LoginCardChoices choices = mock(LoginCardChoices.class);
    private final ConnectorActionSignals signals = new ConnectorActionSignals(events, notifications, conversations);
    private final BrowserLoginRequester requester = new BrowserLoginRequester(actions, executions,
        Clock.fixed(Instant.parse("2026-12-02T00:00:00Z"), ZoneOffset.UTC), assistant, logins, transactions, bodies, connectTabs, pages,
        new HandoffOpenings(actions, signals, notifications, conversations), siteChanges, cardKeys(), choices, mock(YieldedLoginCards.class));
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
    @DisplayName("사이트 연결이 연 탭의 로그인 신호는 then 을 이어받은 service_connect 줄을 적고, 인자를 암호문 칸으로 봉인한다")
    void connectTabWritesServiceConnectRow() {
        when(connectTabs.take(OWNER, origin, "TAB1")).thenReturn(Optional.of(new RememberedConnect("timetreeapp.com", true)));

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
        onSite("TAB1", "linkedin.com");

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().toolName()).isEqualTo(ControlPlaneActions.BROWSER_LOGIN);
        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("linkedin.com", true).withLoginHost("linkedin.com").json());
    }


    @Test
    @DisplayName("사이트 변경 뒤 연결만 요청한 로그인은 연결 카드와 이어 갈 일 없음 설정을 유지한다")
    void resumesConnectOnlyAfterSiteChoice() {
        var origin = executions.findById(ORIGIN).orElseThrow();
        var connect = new ServiceConnectArgs("naver.com", false);
        when(siteChanges.offer(OWNER, origin, "naver.com", "TAB1", null, connect, false))
            .thenReturn(Optional.of(UUID.randomUUID()), Optional.empty());
        onSite("TAB1", "naver.com");

        assertThat(requester.requestConnect(OWNER, origin, "TAB1", "naver.com", false, false).status())
            .isEqualTo(BrowserLoginRequests.SITE_CHANGE_PENDING);
        assertThat(requester.resumeConnect(OWNER, origin, "TAB1", connect, null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().toolName()).isEqualTo(ControlPlaneActions.SERVICE_CONNECT);
        verify(bodies).sealArgs(saved.get(), connect.withLoginHost("naver.com").json());
    }


    @Test
    @DisplayName("같은 실행과 탭의 줄이 이미 있으면 저장한 로그인을 알리지 않고 그 줄을 가리킨다")
    void existingRowSkipsSavedLogin() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.CLOSED);

    }


    @Test
    @DisplayName("같은 사이트의 열린 로그인 카드가 있으면 탭이 달라도 새 카드로 바꾸고, 새 카드에 이번 비서 글을 두고 사람에게 알린다")
    void openCardOfSameSiteIsReplaced() {
        ConnectorAction open = openCard("TAB0", "kakao.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        onSite("TAB1", "kakao.com");

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", "  카카오톡으로 온 확인을 눌러 주세요 ").status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        assertThat(saved.get().handoff().tab()).isEqualTo("TAB1");
        verify(siteChanges).replaceSameSite(OWNER, open, saved.get());
        verify(bodies).guideHandoff(saved.get(), "카카오톡으로 온 확인을 눌러 주세요");
        verify(notifications).notify(eq(OWNER.id()), any(), eq(HandoffNeed.LOGIN.title()), any(), any(), any());
    }


    @Test
    @DisplayName("로그인 카드를 저장하기 전에 그 하위 작업의 상품 카드를 로그인 뒤 이어 갈 수 있는 상태로 맞춘다")
    void preparesChoiceBeforeCard() {
        onSite("TAB1", "kakao.com");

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
        onSite("TAB1", "naver.com");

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
        onSite("TAB1", "naver.com");

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(siteChanges, never()).replaceSameSite(any(), any(), any());
    }


    @Test
    @DisplayName("카드를 적는 사이 지금 탭의 사이트를 읽지 못하게 되면 같은 탭의 열린 카드만 새 카드로 바꾼다")
    void unreadableSiteReplacesSameTabOnly() {
        ConnectorAction sameTab = openCard("TAB1", "kakao.com");
        ConnectorAction otherTab = openCard("TAB0", "naver.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(sameTab, otherTab));
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://accounts.kakao.com/login", "accounts.kakao.com")),
            Optional.empty());

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(siteChanges).replaceSameSite(OWNER, sameTab, saved.get());
    }


    @Test
    @DisplayName("다른 하위 작업이 같은 사이트의 로그인 카드를 띄워 두었으면 그 카드를 지금 하위 작업의 새 카드로 바꾼다")
    void openCardOfOtherSubtaskIsReplaced() {
        subtaskRun();
        ConnectorAction open = openCard("TAB0", "naver.com");
        when(actions.findOpenHandoffsOfTool(OWNER.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)).thenReturn(List.of(open));
        onSite("TAB1", "naver.com");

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
        onSite("TAB1", "kakao.com");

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
        onSite("TAB1", "linkedin.com");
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
        onSite("TAB1", "naver.com");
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
    @DisplayName("이 일이 저장한 로그인을 아직 써 보지 않았으면 카드와 알림 없이 saved_login 으로 알리고, 다음에는 카드를 띄운다")
    void savedLoginIsOfferedBeforeCard() {
        onSite("TAB1", "linkedin.com");
        when(assistant.untried(origin, "linkedin.com")).thenReturn(true, false, true, false);

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", "안내")).isEqualTo(LoginCardResult.of(BrowserLoginRequests.SAVED_LOGIN));
        assertThat(saved.get()).isNull();
        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        saved.set(null);
        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "linkedin.com", null, false)).isEqualTo(
            LoginCardResult.of(BrowserLoginRequests.SAVED_LOGIN));
        assertThat(saved.get()).isNull();
        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "linkedin.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
    }


    @Test
    @DisplayName("사이트가 로그인을 막은 화면이면 저장한 로그인을 써 보라고 하지 않고 막힌 카드를 띄운다")
    void blockedSiteSkipsSavedLogin() {
        when(assistant.untried(any(), anyString())).thenReturn(true);

        assertThat(requester.requestLogin(OWNER, ORIGIN, "TAB1", null, true, true).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB2", "example.com", null, true).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(assistant, never()).untried(any(), anyString());
    }


    @Test
    @DisplayName("사이트 연결에서 저장한 로그인을 알리면 그 연결을 기억해, 로그인하지 못하고 다시 알릴 때 연결 카드로 이어 간다")
    void savedLoginKeepsConnect() {
        when(assistant.untried(origin, "naver.com")).thenReturn(true);

        assertThat(requester.requestConnect(OWNER, origin, "TAB1", "naver.com", false, false).status()).isEqualTo(BrowserLoginRequests.SAVED_LOGIN);

        verify(connectTabs).remember(OWNER.id(), ORIGIN, "TAB1", "naver.com", false);
        verify(actions, never()).saveAndFlush(any());
    }


    /** 그 탭이 그 사이트의 화면을 보고 있다. */
    private void onSite(String tab, String site) {
        when(pages.read(any(), eq(tab))).thenReturn(Optional.of(new LoginPage("https://" + site + "/login", site)));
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
    @DisplayName("PR10: 로그인 주소로 알렸는데 쓸 수 있는 저장한 로그인이 없으면 그 탭으로 줄을 적고, 진행 기록을 그 사이트의 판단 전으로 둔다")
    void loginUrlWithoutSavedWritesUnjudgedRow() {

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "coupang.com", "로그인해 주세요", false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        ConnectorAction row = saved.get();
        assertThat(row.toolName()).isEqualTo(ControlPlaneActions.BROWSER_LOGIN);
        assertThat(row.handoff().need()).isEqualTo(HandoffNeed.LOGIN);
        assertThat(row.handoff().tab()).isEqualTo("TAB1");
        verify(logins).unjudged(eq(row.publicId()), eq(browser(OWNER.id())), eq("coupang.com"));
        verify(bodies).guideHandoff(row, "로그인해 주세요");
        verify(pages, never()).screen(any(), anyLong(), any(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("카드를 내기 전 판단에서 막힌 화면이면 판단 전 카드와 지금 화면의 카드 모두에 막힘을 남긴다")
    void blockedFirstScreenMarksNewCard() {
        when(pages.siteBlocked(browser(OWNER.id()), "TAB1", "example.org")).thenReturn(true);
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, false);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        onSite("TAB2", "example.org");
        when(pages.siteBlocked(browser(OWNER.id()), "TAB2", null)).thenReturn(true);
        requester.requestLogin(OWNER, ORIGIN, "TAB2", null, true, false);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }


    @Test
    @DisplayName("도구가 막힘으로 판단했으면 카드를 내는 사이 화면이 바뀌어도 로그인 주소의 카드, 지금 화면의 카드, 연결 카드에 모두 막힘을 남긴다")
    void judgedBlockReachesEveryCard() {
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, true);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        onSite("TAB2", "example.org");
        requester.requestLogin(OWNER, ORIGIN, "TAB2", null, true, true);
        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());

        AgentExecution origin = executions.findById(ORIGIN).orElseThrow();
        onSite("TAB3", "example.org");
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
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://nid.naver.com/nidlogin.login", "nid.naver.com")));
        when(actions.findOpenHandoffsOfTool(anyLong(), anyString(), anyString())).thenReturn(List.of());

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "naver.com", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("naver.com", true).withLoginHost("nid.naver.com").json());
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
        when(pages.read(browser(OWNER.id()), "TAB1")).thenReturn(Optional.of(new LoginPage("https://accounts.google.com/", "accounts.google.com")));
        when(actions.findOpenHandoffsOfTool(anyLong(), anyString(), anyString())).thenReturn(List.of());

        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "naver.com", null, false);

        verify(bodies).sealArgs(saved.get(), new ServiceConnectArgs("naver.com", true).json());
    }


    @Test
    @DisplayName("사이트 변경을 물어야 하면 선택 카드 번호만 돌려주고 저장한 로그인 안내와 새 카드 생성을 미룬다")
    void choiceComesBeforeSavedLogin() {
        UUID choice = UUID.randomUUID();
        when(siteChanges.offer(any(), any(), anyString(), anyString(), any(), anyBoolean())).thenReturn(Optional.of(choice));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.org", null, false))
            .isEqualTo(new LoginCardResult(BrowserLoginRequests.SITE_CHANGE_PENDING, choice));

        verify(actions, never()).saveAndFlush(any());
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
    }


    @Test
    @DisplayName("로그인 주소로 알린 요청이 판단 전 카드를 적으면 그 카드도 로그인 요청 맥락으로 판단하게 한다")
    void unjudgedCardKeepsLoginRequest() {
        requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false);

        verify(logins).loginRequested(any(), eq(browser(OWNER.id())));
    }


    @Test
    @DisplayName("로그인 주소로 알린 화면에 로그인 칸도 입구도 없으면 카드를 띄우지 않고 비서에게 돌려준다")
    void noCardWhenNoLoginScreen() {
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_OPENED, "https://www.example.com/", true, "example.com"));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, false)).isEqualTo(LoginCardResult.of(BrowserLoginRequests.NOT_OPENED));

        assertThat(saved.get()).isNull();
        verify(logins, never()).unjudged(any(), any(), anyString());
    }


    @Test
    @DisplayName("그 사이트에 이미 로그인돼 있으면 카드 없이 이어 가고, 넘어가는 중이거나 다른 사이트로 옮겨 간 화면이면 카드를 띄운다")
    void noCardOnlyWhenThisSiteIsSignedIn() {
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
    @DisplayName("사이트가 로그인을 막았다고 알린 화면이면 로그인 칸이 없어도 막힌 카드를 남긴다")
    void blockedCardStaysWithoutLoginFields() {
        when(pages.screenForLoginRequest(browser(OWNER.id()), ORIGIN, 1L, "TAB1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_OPENED, "https://www.example.com/", true, "example.com"));

        assertThat(requester.requestLoginAt(OWNER, ORIGIN, "TAB1", "example.com", null, true).status()).isEqualTo(BrowserLoginRequests.REQUESTED);

        verify(logins).siteBlocked(saved.get().publicId(), OWNER.id());
    }
}
