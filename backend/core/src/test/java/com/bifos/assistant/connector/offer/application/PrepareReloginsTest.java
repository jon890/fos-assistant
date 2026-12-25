package com.bifos.assistant.connector.offer.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.testsupport.TestExecutions;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 승인 전 주문서 준비가 로그인 화면에서 멈췄을 때 저장한 로그인을 먼저 해 보는 길이다(in-chat-login 설계 「로그인이 필요할 때의 순서」). */
class PrepareReloginsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserRelogin relogin = mock(BrowserRelogin.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final SavedLoginAlerts alerts = mock(SavedLoginAlerts.class);
    private final PrepareRelogins relogins = new PrepareRelogins(relogin, logins, alerts);
    private final AgentExecution caller = TestExecutions.execution();


    PrepareReloginsTest() {
        when(caller.id()).thenReturn(11L);
        when(caller.userId()).thenReturn(7L);
        when(caller.treeRootId()).thenReturn(1L);
        when(caller.subtaskId()).thenReturn(null);
        when(caller.conversationId()).thenReturn(40L);
    }


    private static JsonNode loginStop() {
        return JSON.readTree("{\"status\":\"HANDOFF\",\"tab\":\"TAB1\",\"need\":\"login\"}");
    }


    @Test
    @DisplayName("시작 단계가 로그인 화면에서 멈추면 사용자에게 묻기 전에 그 탭으로 저장한 로그인을 해 보고 결과를 돌려준다")
    void triesSavedLoginFirst() {
        Relogin done = new Relogin(ReloginOutcome.DONE, null, false, "naver.com", LoginStep.DONE, null, null);
        when(relogin.attempt(browser(7L), "TAB1", 11L)).thenReturn(done);

        assertThat(relogins.attempt(OWNER, caller, true, loginStop()).done()).isTrue();

    }


    @Test
    @DisplayName("로그인 화면이 아닌 멈춤이나 상품 탭을 읽는 단계의 멈춤이면 저장한 로그인을 해 보지 않는다")
    void skipsOtherStops() {
        JsonNode unexpected = JSON.readTree("{\"status\":\"HANDOFF\",\"tab\":\"TAB1\",\"need\":\"unexpected_page\"}");

        assertThat(relogins.attempt(OWNER, caller, true, unexpected).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(relogins.attempt(OWNER, caller, false, loginStop()).outcome()).isEqualTo(ReloginOutcome.SKIPPED);
        assertThat(relogins.attempt(OWNER, caller, true, null).outcome()).isEqualTo(ReloginOutcome.SKIPPED);

        verify(relogin, never()).attempt(any(), anyString(), any());
    }


    @Test
    @DisplayName("저장한 로그인이 2차 인증 단계에서 멈추면 그 로그인 탭을 사용자 로그인 카드가 이어받는다")
    void handsSecondFactorTabToCard() {
        Relogin needsCode = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN, null,
            new LoginTab("LOGIN", "nid.naver.com", () -> {
            }));
        ConnectorAction card = mock(ConnectorAction.class);
        UUID cardId = UUID.randomUUID();
        when(card.publicId()).thenReturn(cardId);

        relogins.handOver(browser(7L), () -> Optional.of(card), needsCode);

        verify(logins).adopt(cardId, browser(7L), needsCode);
        verify(relogin, never()).discard(any(), any());
    }


    @Test
    @DisplayName("저장한 로그인이 없거나 시도가 실패해 이어받을 카드가 없으면 남은 로그인 탭을 닫고 사용자에게 로그인을 넘기는 지금 길을 둔다")
    void discardsWhenNoCard() {
        Relogin needsCode = new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, "naver.com", LoginStep.HUMAN, null,
            new LoginTab("LOGIN", "nid.naver.com", () -> {
            }));
        when(relogin.attempt(browser(7L), "TAB1", 11L)).thenReturn(Relogin.skipped("naver.com"));

        assertThat(relogins.attempt(OWNER, caller, true, loginStop()).done()).isFalse();
        relogins.handOver(browser(7L), Optional::empty, needsCode);

        verify(relogin).discard(browser(7L), needsCode);
        verify(logins, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("저장한 로그인을 경계 검사가 막아 남은 탭이 없어도 주인에게 막은 꺼내기를 알린다")
    void alertsBlockedWithoutTab() {
        Relogin blocked = Relogin.blocked("naver.com", SavedLoginReason.NOT_LOGIN_PAGE, true);

        relogins.handOver(browser(7L), Optional::empty, blocked);

        verify(alerts).blocked(7L, blocked);
        verify(logins, never()).adopt(any(), any(), any());
        verify(relogin, never()).discard(any(), any());
    }


    @Test
    @DisplayName("저장한 로그인이 남긴 탭이 없어도 구매 준비의 로그인 카드가 앞서 받은 저장 답을 이어받는다")
    void handsAnswersWithoutTab() {
        LoginValueAnswers answers = new LoginValueAnswers();
        answers.never("naver.com");
        Relogin withheld = Relogin.skipped("naver.com").withSaving(answers);
        ConnectorAction card = mock(ConnectorAction.class);
        UUID cardId = UUID.randomUUID();
        when(card.publicId()).thenReturn(cardId);

        relogins.handOver(browser(7L), () -> Optional.of(card), withheld);

        verify(logins).adopt(cardId, browser(7L), withheld);
        verify(relogin, never()).discard(any(), any());
    }


    @Test
    @DisplayName("저장한 로그인을 해 보다 사이트가 막았으면 넘길 탭이 없어도 로그인 카드에 막힘을 남긴다")
    void marksCardWhenSiteBlockedWithoutTab() {
        Relogin blocked = Relogin.skipped("naver.com").withSiteBlocked();
        ConnectorAction card = mock(ConnectorAction.class);
        UUID cardId = UUID.randomUUID();
        when(card.publicId()).thenReturn(cardId);

        relogins.handOver(browser(7L), () -> Optional.of(card), blocked);

        verify(logins).adopt(cardId, browser(7L), blocked);
        verify(relogin, never()).discard(any(), any());
    }
}
