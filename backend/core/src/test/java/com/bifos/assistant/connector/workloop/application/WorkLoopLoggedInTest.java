package com.bifos.assistant.connector.workloop.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.application.port.ServiceConnectResumes;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangePlan;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginCardGate;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** 다른 곳에서 로그인했을 때 함께 닫는 카드에 성공을 적는지 본다(docs/features/browser/login-card-reopen/design.md 의 "카드의 사이트"). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorkLoopLoggedInTest {

    private static final Instant NOW = Instant.parse("2026-12-25T03:00:00Z");
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);

    @Mock
    Subtasks work;
    @Mock
    LoginCardGate gate;
    @Mock
    AppUserRepository users;
    @Mock
    BrowserLogins logins;
    @Mock
    ConnectorHandoffs handoffs;
    @Mock
    ConnectorHandoffRepository handoffRows;
    @Mock
    Clock clock;
    @Mock
    BrowserHumanCharge charge;
    @Mock
    ConnectorActionBodies bodies;
    @Mock
    CardBrowserKeys keys;
    @Mock
    LoginPages pages;
    @Mock
    DelegatedSubtaskRepository subtasks;
    @InjectMocks
    WorkLoopLoginRequests requests;


    @ParameterizedTest
    @CsvSource({"example.org, true, true", "example.org, false, true", "coupang.com, true, false", "coupang.com, false, false"})
    @DisplayName("다른 곳에서 로그인하면 카드의 로그인 탭이 그 사이트로 열려 있어도, 카드의 사이트가 그 사이트일 때만 카드에 성공을 적는다")
    void recordsOnlyCardsOfTheSite(String cardSite, boolean free, boolean recorded) {
        UUID cardId = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.id()).thenReturn(3L);
        when(card.userId()).thenReturn(OWNER.id());
        when(card.publicId()).thenReturn(cardId);
        when(card.loginSite()).thenReturn(cardSite);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", NOW));
        when(clock.instant()).thenReturn(NOW);
        when(gate.enterExpiry(OWNER.id())).thenReturn(free);
        when(charge.read(OWNER.id())).thenReturn(new HumanCharge(false, false, NOW, null, null));
        when(users.findByIdForUpdate(OWNER.id())).thenReturn(Optional.of(mock(AppUser.class)));
        when(work.locked(anyLong(), any())).thenAnswer(call -> call.<Function<Instant, Object>>getArgument(1).apply(NOW));
        when(handoffRows.findOpenHandoffsSince(OWNER.id(), NOW)).thenReturn(List.of(card));
        when(handoffRows.closeLogin(any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(logins.site(any(), eq(cardId))).thenReturn(Optional.of("example.org"));

        requests.loggedIn(OWNER, "example.org");

        verify(handoffs, times(free ? 1 : 0)).finishClosed(card, false, HandoffOutcome.DONE);
        verify(handoffRows, times(free && recorded ? 1 : 0)).confirmClosedLogin(3L, OWNER.id());
        verify(handoffRows, times(!free && recorded ? 1 : 0)).confirmLogin(cardId, OWNER.id());
    }


    @ParameterizedTest
    @CsvSource({"not_login_screen, true", "login_requested, false"})
    @DisplayName("사이트 바꾸기를 고른 뒤 로그인 화면까지 들어가지 못했으면 실패로 끝내, 로그인을 다시 요청하라는 안내가 보이게 한다")
    void resumeFailsWhenLoginScreenNotOpened(String status, boolean fails) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(5L);
        when(origin.userId()).thenReturn(OWNER.id());
        when(origin.treeRootId()).thenReturn(5L);
        when(origin.subtaskId()).thenReturn(null);
        when(charge.read(OWNER.id())).thenReturn(new HumanCharge(false, false, NOW, null, null));
        when(pages.read(any(), eq("TAB1"))).thenReturn(Optional.of(new LoginPage("https://www.example.org/", "www.example.org")));
        BrowserLoginRequests cards = mock(BrowserLoginRequests.class);
        when(cards.requestLoginAt(OWNER, 5L, "TAB1", "example.org", null, false)).thenReturn(LoginCardResult.of(status));
        ObjectProvider<BrowserLoginRequests> provider = mock();
        when(provider.getObject()).thenReturn(cards);
        ReflectionTestUtils.setField(requests, "loginRequests", provider);
        SiteChangePlan plan = new SiteChangePlan("example.org", "TAB1", null, 1L, NOW, List.of(), null, false);

        ThrowingCallable resume = () -> requests.resume(OWNER, origin, plan);

        if (fails) {
            assertThatThrownBy(resume).isInstanceOf(ApiException.class);
        } else {
            assertThatCode(resume).doesNotThrowAnyException();
        }
    }


    @ParameterizedTest
    @CsvSource({"not_login, , true", "saved_login, , true", "saved_login, 9, false", "login_requested, , false", "not_login, 9, false"})
    @DisplayName("사이트 바꾸기를 고른 뒤 로그인 카드 없이 끝나면 대화의 비서가 이어 가고, 카드를 띄웠거나 하위 작업이면 깨우지 않는다")
    void resumeContinuesConversationWithoutCard(String status, Long subtaskId, boolean continues) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(5L);
        when(origin.userId()).thenReturn(OWNER.id());
        when(origin.conversationId()).thenReturn(12L);
        when(origin.treeRootId()).thenReturn(5L);
        when(origin.subtaskId()).thenReturn(subtaskId);
        DelegatedSubtask row = mock(DelegatedSubtask.class);
        when(row.id()).thenReturn(9L);
        when(row.userId()).thenReturn(OWNER.id());
        when(row.status()).thenReturn(SubtaskStatus.RUNNING);
        when(subtasks.findById(9L)).thenReturn(Optional.of(row));
        when(handoffRows.inCurrentAttempt(9L, 5L)).thenReturn(true);
        when(charge.read(OWNER.id())).thenReturn(new HumanCharge(false, false, NOW, null, null));
        when(pages.read(any(), eq("TAB1"))).thenReturn(Optional.of(new LoginPage("https://www.example.org/", "www.example.org")));
        BrowserLoginRequests cards = mock(BrowserLoginRequests.class);
        when(cards.requestLoginAt(OWNER, 5L, "TAB1", "example.org", null, false)).thenReturn(LoginCardResult.of(status));
        ObjectProvider<BrowserLoginRequests> provider = mock();
        when(provider.getObject()).thenReturn(cards);
        ReflectionTestUtils.setField(requests, "loginRequests", provider);
        HandoffLoginContinuation conversation = mock(HandoffLoginContinuation.class);
        ObjectProvider<HandoffLoginContinuation> continuations = mock();
        when(continuations.getObject()).thenReturn(conversation);
        ReflectionTestUtils.setField(requests, "continuation", continuations);

        requests.resume(OWNER, origin, new SiteChangePlan("example.org", "TAB1", null, 1L, NOW, List.of(), null, false));

        verify(conversation, times(continues ? 1 : 0)).continueQuietly(eq(OWNER), eq(12L), eq(5L), contains("example.org"));
    }


    @ParameterizedTest
    @CsvSource({"saved_login, true, browser_secret_fill", "saved_login, false, browser_secret_fill", "not_login_page, true, 맡은 일을 이어 간다", "not_login_page, false, then=false", "login_requested, true, "})
    @DisplayName("서비스를 연결하려고 사이트를 바꾼 뒤 카드 없이 끝나면 비서가 이어 간다. 저장한 로그인이 있으면 그것으로 로그인하게 한다")
    void resumeContinuesConnectWithoutCard(String status, boolean then, String expected) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(5L);
        when(origin.userId()).thenReturn(OWNER.id());
        when(origin.conversationId()).thenReturn(12L);
        when(origin.treeRootId()).thenReturn(5L);
        when(origin.subtaskId()).thenReturn(null);
        when(charge.read(OWNER.id())).thenReturn(new HumanCharge(false, false, NOW, null, null));
        when(pages.read(any(), eq("TAB1"))).thenReturn(Optional.of(new LoginPage("https://www.example.org/", "www.example.org")));
        ServiceConnectArgs connect = new ServiceConnectArgs("example.org", then, null, null);
        ServiceConnectResumes connects = mock(ServiceConnectResumes.class);
        when(connects.resumeConnect(OWNER, origin, "TAB1", connect, null, false)).thenReturn(LoginCardResult.of(status));
        ObjectProvider<ServiceConnectResumes> provider = mock();
        when(provider.getObject()).thenReturn(connects);
        ReflectionTestUtils.setField(requests, "connections", provider);
        HandoffLoginContinuation conversation = mock(HandoffLoginContinuation.class);
        ObjectProvider<HandoffLoginContinuation> continuations = mock();
        when(continuations.getObject()).thenReturn(conversation);
        ReflectionTestUtils.setField(requests, "continuation", continuations);

        requests.resume(OWNER, origin, new SiteChangePlan("example.org", "TAB1", null, 1L, NOW, List.of(), connect, false));

        if (expected == null) {
            verifyNoInteractions(conversation);
        } else {
            verify(conversation).continueQuietly(eq(OWNER), eq(12L), eq(5L), contains(expected));
        }
    }
}
