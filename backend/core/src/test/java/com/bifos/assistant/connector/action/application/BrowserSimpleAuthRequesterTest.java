package com.bifos.assistant.connector.action.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.mcp.application.dto.SimpleAuthResult;
import com.bifos.assistant.connector.action.domain.HandoffGuides;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.calls;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 간편인증 카드 요청이 판정에 따라 줄을 적거나 원격 화면으로 넘기는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」,
 * 「PR8 본인 정보 저장」). 줄 적기는 대역이다.
 */
@DisplayName("간편인증 카드 요청")
class BrowserSimpleAuthRequesterTest {

    private static final CurrentUser USER = new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER);
    private static final String TAB = "STUCK1";
    private static final SimpleAuthRequest REQUEST = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e2", "name")), "e3", null);
    private static final SimpleAuthPlan PLAN = new SimpleAuthPlan("auth.example.com", List.of(new SimpleAuthPlan.Target("sig-app", "가짜톡")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("sig-name", "이름"), List.of())), new SimpleAuthPlan.Target("sig-submit", "인증 요청"),
        null);

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SimpleAuths auths = mock(SimpleAuths.class);
    private final BrowserLoginRequests logins = mock(BrowserLoginRequests.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final SessionOwnerResolver owners = mock(SessionOwnerResolver.class);
    private final UUID handoff = UUID.randomUUID();
    private final BrowserSimpleAuthRequester requester = new BrowserSimpleAuthRequester(actions, executions, conversations,
        Clock.systemUTC(), transactions, mock(ConnectorActionBodies.class), screens, auths, logins, owners,
        new HandoffOpenings(actions, mock(ConnectorActionSignals.class), mock(NotificationService.class), conversations));


    @BeforeEach
    void setUp() {
        when(executions.findById(99L)).thenReturn(Optional.of(origin));
        when(origin.userId()).thenReturn(7L);
        when(origin.treeRootId()).thenReturn(1L);
        when(origin.subtaskId()).thenReturn(null);
        when(origin.conversationId()).thenReturn(10L);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.empty());
        ConnectorAction written = mock(ConnectorAction.class);
        when(written.publicId()).thenReturn(handoff);
        when(transactions.execute(any())).thenReturn(written);
        when(auths.auto(any(), any(), any(), any(), any(), any())).thenReturn(SimpleAuthAuto.NOT_SENT);
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, PLAN, "example.com", null));
    }


    @Test
    @DisplayName("사람이 연 대화에서 저장한 본인 정보로 요청했으면 알림 줄을 남기고 승인 기다림을 알린다")
    void requestsWithSavedIdentityInAttendedRun() {
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.REQUESTED);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.APPROVAL);

        verify(conversations).post(eq(10L), contains("간편인증을 요청했어요"));
    }


    @Test
    @DisplayName("저장한 본인 정보로 요청하다 응답을 잃었으면 비서에게 요청했다고 하지 않고 휴대폰을 확인하라는 알림 줄을 남긴다")
    void asksToCheckPhoneWhenUnsure() {
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.UNSURE);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo("approval_unconfirmed");

        verify(conversations).post(eq(10L), contains("휴대폰에 인증 요청이 왔는지 확인해 주세요"));
        verify(conversations, never()).post(any(), contains("요청했어요"));
    }


    @Test
    @DisplayName("저장한 본인 정보가 없으면 카드만 띄우고 알림 줄을 남기지 않는다")
    void showsCardWithoutSavedIdentity() {
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(conversations, never()).post(any(), anyString());
    }


    @Test
    @DisplayName("루트가 사람이 없는 실행이면 자기 줄에 표시가 없는 자식 실행이 불러도 저장한 본인 정보를 꺼내지 않고 카드만 남긴다")
    void doesNotOpenSavedIdentityInUnattendedTree() {
        when(origin.unattended()).thenReturn(false);
        when(owners.unattendedTree(origin)).thenReturn(true);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인 방식 고르기 화면에서 서버가 여는 항목을 대신 눌러 열지 못했으면 원격 화면의 로그인 카드로 넘겨 사람이 간편인증을 고르게 한다")
    void handsEntryOverToRemoteScreen() {
        when(logins.requestLogin(USER, 99L, TAB, "안내")).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(requester.openEntry(USER, 99L, TAB, "example.com", "안내", false).status()).isEqualTo(SimpleAuthRequests.REMOTE);

        verify(screens, never()).judge(any(), any(), any());
        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("같은 실행과 탭의 간편인증 카드가 이미 열려 있으면 여는 항목 요청에도 원격 화면을 띄우지 않고 그 카드를 가리킨다")
    void entryPointsToOpenCard() {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(mock(ActionHandoff.class));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(action));

        assertThat(requester.openEntry(USER, 99L, TAB, "example.com", null, false).status()).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(logins, never()).requestLogin(any(), any(), any(), any());
    }


    @Test
    @DisplayName("서버가 여는 항목을 누르기 전에 묻는 같은 실행과 탭의 카드는, 열려 있으면 띄운 상태이고 닫혔으면 닫힌 상태이며 없으면 빈 값이다")
    void entryCardTellsExistingCard() {
        assertThat(requester.entryCard(USER, 99L, TAB)).isEmpty();

        ConnectorAction action = mock(ConnectorAction.class);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(action));
        assertThat(requester.entryCard(USER, 99L, TAB)).contains(SimpleAuthRequests.CLOSED);

        when(action.handoff()).thenReturn(mock(ActionHandoff.class));
        assertThat(requester.entryCard(USER, 99L, TAB)).contains(SimpleAuthRequests.REQUESTED);
    }


    @Test
    @DisplayName("화면에 카드가 받지 못하는 칸이 있으면 줄을 적지 않고 원격 화면의 로그인 카드로 넘긴다")
    void handsOverToRemoteScreen() {
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, "example.com", "unexpected_password"));
        when(logins.requestLogin(USER, 99L, TAB, "안내")).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        var result = requester.request(USER, 99L, TAB, REQUEST, "안내", false);
        assertThat(result.status()).isEqualTo(SimpleAuthRequests.REMOTE);
        assertThat(result.reason()).isEqualTo("unexpected_password");

        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("앞 요청이 갔는지 모르는 사이트를 원격 화면으로 넘기면 카드에 휴대폰을 먼저 확인하라고 보이고 보낸 때를 알리며, 정리됐다고 했으면 비서의 글을 그대로 보인다")
    void asksToCheckPhoneOnRemoteScreen() {
        Instant sentAt = Instant.parse("2026-12-25T01:00:00Z");
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(sentAt));
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, "example.com", "split_frames"));
        String checkPhone = "휴대폰에 온 인증 요청이 없는지 먼저 확인하고 새로 요청해 주세요";
        when(logins.requestLogin(USER, 99L, TAB, checkPhone)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));
        when(logins.requestLogin(USER, 99L, TAB, "안내")).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(requester.request(USER, 99L, TAB, REQUEST, "안내", false)).isEqualTo(new SimpleAuthResult(SimpleAuthRequests.REMOTE, "split_frames", sentAt));
        assertThat(requester.openEntry(USER, 99L, TAB, "example.com", "안내", false).previousAt()).as("여는 항목을 누르지 못함").isEqualTo(sentAt);
        verify(logins, never()).requestLogin(USER, 99L, TAB, "안내");
        assertThat(HandoffGuides.clean(checkPhone)).as("카드에서 잘리지 않는다").contains(checkPhone);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, "안내", true).previousAt()).as("정리됐다고 함").isNull();
        verify(logins).requestLogin(USER, 99L, TAB, "안내");
    }


    @Test
    @DisplayName("비서가 고를 칸을 빠뜨렸으면 카드를 띄우지 않고 그 칸의 이름표를 돌려준다")
    void writesNothingForMissingSelect() {
        when(screens.judge(browser(7L), TAB, REQUEST))
            .thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.MISSING_SELECT, null, "example.com", "휴대폰번호 앞자리 선택"));

        var result = requester.request(USER, 99L, TAB, REQUEST, null, false);

        assertThat(result.status()).isEqualTo(SimpleAuthRequests.MISSING_SELECT);
        assertThat(result.reason()).isEqualTo("휴대폰번호 앞자리 선택");
        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("요소가 맞지 않거나 공개 https 화면이 아니면 줄을 적지 않는다")
    void writesNothingForInvalidOrBlocked() {
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, "example.com"));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.INVALID);
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.BLOCKED, ""));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.BLOCKED);

        verify(transactions, never()).execute(any());
        verify(logins, never()).requestLogin(any(), any(), any(), any());
    }


    @Test
    @DisplayName("같은 실행과 탭으로 이미 띄운 카드가 열려 있으면 화면을 다시 판정하지 않고 그 카드를 가리킨다")
    void pointsToOpenCard() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(existing.handoff()).thenReturn(mock(ActionHandoff.class));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(screens, never()).judge(any(), any(), any());
    }


    @Test
    @DisplayName("결제에 넣을 정보를 받는 카드는 화면을 읽지 않고 띄우며, 같은 실행에서 이미 닫힌 카드는 다시 띄우지 않는다")
    void showsPaymentIdentityCardOnce() {
        assertThat(requester.saveForPayment(USER, 99L, TAB, "www.example.com")).isEqualTo(SimpleAuthRequests.REQUESTED);
        verify(screens, never()).judge(any(), any(), any());
        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());

        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(mock(ConnectorAction.class)));
        assertThat(requester.saveForPayment(USER, 99L, TAB, "www.example.com")).isEqualTo(SimpleAuthRequests.CLOSED);
    }


    @Test
    @DisplayName("열린 카드로 도구를 다시 부르면 카드의 지금 단계로 답해, 이미 요청한 카드에 본인 정보를 넣어 달라고 하지 않는다")
    void answersWithCurrentCardStep() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(existing.handoff()).thenReturn(mock(ActionHandoff.class));
        when(existing.userId()).thenReturn(7L);
        when(existing.publicId()).thenReturn(handoff);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(statusAt(Step.FORM, null)).isEqualTo("simple_auth_requested");
        assertThat(statusAt(Step.APPROVAL, null)).isEqualTo("approval_requested");
        assertThat(statusAt(Step.APPROVAL, "unsure")).isEqualTo("approval_unconfirmed");
        assertThat(statusAt(Step.EXPIRED, "unsure")).isEqualTo("approval_unconfirmed_ended");
        assertThat(statusAt(Step.EXPIRED, "expired")).isEqualTo("approval_expired");
        assertThat(statusAt(Step.DONE, "saved")).isEqualTo("simple_auth_ended");
        assertThat(statusAt(Step.SCREEN, null)).isEqualTo("remote_screen");

        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("앞 요청이 갔는지 모른 채 다시 부탁받으면 카드를 띄우거나 보내지 않고, 앞 요청을 보낸 때와 함께 휴대폰을 먼저 물으라고 답한다")
    void asksBeforeSendingAgain() {
        Instant sentAt = Instant.parse("2026-12-25T01:00:00Z");
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(sentAt));

        var result = requester.request(USER, 99L, TAB, REQUEST, null, false);

        assertThat(result.status()).isEqualTo("previous_unconfirmed");
        assertThat(result.previousAt()).isEqualTo(sentAt);
        verify(transactions, never()).execute(any());
        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
        verify(conversations, never()).post(any(), anyString());
    }


    @Test
    @DisplayName("앞 요청이 정리됐다고(온 것이 없음, 앞 인증이 끝남) 비서가 알리면 갔는지 몰라도 묻지 않고 새로 보낸다")
    void sendsAgainAfterPreviousSettled() {
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(Instant.parse("2026-12-25T01:00:00Z")));
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.REQUESTED);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, true).status()).isEqualTo(SimpleAuthRequests.APPROVAL);
    }


    @Test
    @DisplayName("사람이 없는 실행은 보내지 않으므로 앞 요청이 갔는지 몰라도 묻지 않고 카드만 남긴다")
    void unattendedRunLeavesCardWithoutAsking() {
        when(owners.unattendedTree(origin)).thenReturn(true);
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(Instant.parse("2026-12-25T01:00:00Z")));

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(transactions).execute(any());
        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("다시 보내기 직전에 앞 요청이 간 것으로 확인됐으면 휴대폰을 묻거나 새로 보내지 않고, 지금 카드의 승인 기다림을 알린다")
    void continuesWithCardConfirmedMeanwhile() {
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(Instant.parse("2026-12-25T01:00:00Z")));
        when(auths.awaiting(7L, "example.com")).thenReturn(Optional.of(waiting(null)));

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).isEqualTo(SimpleAuthRequests.APPROVAL);
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, true).status()).as("정리됐다고 해도 기다리는 요청이 있다").isEqualTo(SimpleAuthRequests.APPROVAL);

        when(auths.awaiting(7L, "example.com")).thenReturn(Optional.of(waiting("unsure")));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).as("아직 모르는 카드").isEqualTo("approval_unconfirmed");

        InOrder order = inOrder(auths);
        order.verify(auths, calls(1)).unconfirmedAt(7L, "example.com");
        order.verify(auths, calls(1)).awaiting(7L, "example.com");
        verify(transactions, never()).execute(any());
        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
    }


    private static SimpleAuthCardState waiting(String notice) {
        return new SimpleAuthCardState("example.com", "예시", Step.APPROVAL, List.of(), List.of(), "가짜톡", true, false, notice, null, null);
    }


    private String statusAt(Step step, String notice) {
        when(auths.known(7L, handoff)).thenReturn(Optional.of(
            new SimpleAuthCardState("example.com", "예시", step, List.of(), List.of(), null, false, false, notice, null, null)));
        return requester.request(USER, 99L, TAB, REQUEST, null, false).status();
    }


    @Test
    @DisplayName("비서가 필수 동의를 고르지 않았으면 카드를 띄우지 않고 화면의 동의 칸을 돌려준다")
    void returnsTogglesBeforeCard() {
        List<SimpleAuthToggle> toggles = List.of(new SimpleAuthToggle("c0123456789ab", "[필수] 개인정보 수집"));
        when(screens.judge(browser(7L), TAB, REQUEST)).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.MISSING_AGREE, null, "example.com", null, toggles));

        SimpleAuthResult result = requester.request(USER, 99L, TAB, REQUEST, null, false);

        assertThat(result.status()).isEqualTo(SimpleAuthRequests.MISSING_AGREE);
        assertThat(result.toggles()).isEqualTo(toggles);
        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("고르지 않은 동의가 켜져 멈춘 카드는 사이트가 받지 않은 세 번에 넣지 않고, 그것만 세 번 되풀이하면 더 받지 않는다")
    void countsChangedAgreeApart() {
        UUID changed = UUID.randomUUID();
        UUID refused = UUID.randomUUID();
        ConnectorAction changedCard = mock(ConnectorAction.class);
        ConnectorAction refusedCard = mock(ConnectorAction.class);
        when(changedCard.publicId()).thenReturn(changed);
        when(refusedCard.publicId()).thenReturn(refused);
        when(auths.refusal(changed)).thenReturn(Optional.of("전체 동의"));
        when(auths.agreeChanged(changed)).thenReturn(true);
        when(auths.refusal(refused)).thenReturn(Optional.of("필수항목 동의 하여야 합니다"));
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.REQUESTED);

        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(changedCard), Optional.of(refusedCard), Optional.of(refusedCard), Optional.empty());
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).as("멈춤 한 번과 거절 두 번 뒤").isEqualTo(SimpleAuthRequests.APPROVAL);

        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(changedCard));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).as("같은 멈춤 세 번").isEqualTo(SimpleAuthRequests.CLOSED);
    }


    @Test
    @DisplayName("고르지 않은 동의가 켜져 멈췄으면 그 칸의 이름을 돌려주고, 대화에 요청했다고 적지 않는다")
    void tellsChangedAgree() {
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.AGREE_CHANGED);
        when(auths.refusal(handoff)).thenReturn(Optional.of("[선택] 소식 받기"));
        List<SimpleAuthToggle> radios = List.of(new SimpleAuthToggle("r0123456789ab", "성별 남 여 → 여"));
        when(auths.changedRadios(handoff)).thenReturn(radios);

        SimpleAuthResult changed = requester.request(USER, 99L, TAB, REQUEST, null, false);

        assertThat(changed.status()).isEqualTo(SimpleAuthRequests.AGREE_CHANGED);
        assertThat(changed.reason()).isEqualTo("[선택] 소식 받기");
        assertThat(changed.toggles()).isEqualTo(radios);

        SimpleAuthPlan.Radio gender = new SimpleAuthPlan.Radio("r0123456789ab", "성별 남 여 → 여");
        when(auths.offered(7L, "example.com", List.of("r0123456789ab"))).thenReturn(List.of(gender));
        SimpleAuthRequest accepted = new SimpleAuthRequest(REQUEST.apps(), REQUEST.fields(), REQUEST.submit(), REQUEST.entry(), List.of(), List.of("r0123456789ab"));
        when(screens.judge(any(), eq(TAB), eq(accepted))).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, PLAN, "example.com", null));
        requester.request(USER, 99L, TAB, accepted, null, false);
        verify(auths).auto(browser(7L), handoff, "example.com", PLAN.withRadios(List.of(gender)), TAB, 99L);
        verify(conversations, never()).post(any(), contains("요청했어요"));
    }


    @Test
    @DisplayName("사이트가 받지 않은 요청은 까닭을 돌려주고 같은 실행에서 고쳐 다시 청할 수 있으며, 세 번 받지 않았으면 더 요청하지 않는다")
    void allowsRetryAfterRefusalUpToLimit() {
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.REFUSED);
        when(auths.refusal(handoff)).thenReturn(Optional.of("필수항목 동의 하여야 합니다"));

        SimpleAuthResult refused = requester.request(USER, 99L, TAB, REQUEST, null, false);
        assertThat(refused.status()).isEqualTo(SimpleAuthRequests.REFUSED);
        assertThat(refused.reason()).isEqualTo("필수항목 동의 하여야 합니다");
        verify(conversations, never()).post(any(), contains("요청했어요"));

        ConnectorAction closed = mock(ConnectorAction.class);
        when(closed.publicId()).thenReturn(handoff);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(closed), Optional.empty());
        when(auths.auto(browser(7L), handoff, "example.com", PLAN, TAB, 99L)).thenReturn(SimpleAuthAuto.REQUESTED);
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).as("고쳐 다시 청함").isEqualTo(SimpleAuthRequests.APPROVAL);

        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(closed));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null, false).status()).as("세 번 받지 않음").isEqualTo(SimpleAuthRequests.CLOSED);
    }
}
