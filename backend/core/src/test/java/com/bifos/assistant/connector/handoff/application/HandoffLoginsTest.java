package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginCardFollow;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.mcp.tool.login.application.dto.LoginMethodResult;
import com.bifos.assistant.mcp.tool.login.application.port.LoginMethodRequests;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.user.infra.AppUserRepository;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.browser.login.application.LoginApprovals;
import com.bifos.assistant.browser.login.application.ProviderLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.mockito.ArgumentCaptor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 카드의 칸 API 가 주인의 대화에 있는 열린 로그인 넘기기에만 닿는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). */
@DisplayName("로그인 카드의 칸 API 주인 확인")
class HandoffLoginsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(8L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);
    private static final Long CONVERSATION = 30L;
    private static final UUID HANDOFF = UUID.randomUUID();

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ReloginGate gate = mock(ReloginGate.class);
    private final HandoffRelogins relogins = mock(HandoffRelogins.class);
    private final LoginApprovals approvals = mock(LoginApprovals.class);
    private final SimpleAuths simpleAuths = mock(SimpleAuths.class);
    private final HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final ProviderLogins providers = mock(ProviderLogins.class);
    private final BackgroundTasks tasks = mock(BackgroundTasks.class);
    private final HandoffLogins api = new HandoffLogins(actions, logins, gate, relogins, approvals, providers,
        turns, simpleAuths, mock(LoginCardFollow.class), mock(HandoffButtons.class), mock(HandoffOpenings.class),
        notices, mock(AppUserRepository.class), mock(TransactionTemplate.class), tasks,
        cardKeys(), mock(HandoffLoginDisplays.class));


    @BeforeEach
    void setUp() {
        when(gate.enterCard(anyLong())).thenReturn(true);
        when(turns.touched(any())).thenReturn(true);
    }


    /** 그 로그인 넘기기를 낸 실행이다. 판단이 이 실행의 에이전트 profile 로 돈다. */
    private static final Long ORIGIN = 41L;


    private static ConnectorAction action(Long userId, Long conversationId, ActionHandoff handoff) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(userId);
        when(action.conversationId()).thenReturn(conversationId);
        when(action.handoff()).thenReturn(handoff);
        when(action.originExecutionId()).thenReturn(ORIGIN);
        return action;
    }


    private static LoginValues values() {
        return new LoginValues(Map.of("password", "fos-test-secret-Hn4".getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("주인의 열린 로그인 넘기기면 그 넘기기의 탭과 넘기기를 낸 실행으로 진행 기록을 부른다")
    void reachesOwnOpenLogin() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState state = new LoginCardState("naver.com", "네이버", LoginStep.CREDENTIALS, List.of("username", "password"), null, "TAB1");
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(state);

        assertThat(api.view(OWNER, CONVERSATION, HANDOFF)).isEqualTo(state);
    }


    @Test
    @DisplayName("그 넘기기의 다시 로그인이 도는 동안 카드는 칸 없이 relogging 이고, 그 브라우저의 다시 로그인 중 카드 제출과 원격 화면은 BROWSER_LOGIN_BUSY 다")
    void reloggingAndBusy() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        when(relogins.running(HANDOFF)).thenReturn(true);

        LoginCardState state = api.view(OWNER, CONVERSATION, HANDOFF);
        assertThat(state.notice()).isEqualTo("relogging");
        assertThat(state.fields()).isEmpty();
        verify(logins, never()).view(any(), any(), anyString(), any());

        when(gate.enterCard(OWNER.id())).thenReturn(false);
        LoginValues values = values();
        assertThatThrownBy(() -> api.submit(OWNER, CONVERSATION, HANDOFF, values))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThat(values.get("password").orElseThrow()).containsOnly((byte)0);
        assertThatThrownBy(() -> api.screen(OWNER, CONVERSATION, HANDOFF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        verify(logins, never()).submit(any(), any(), anyString(), any());
        assertThat(api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef").notice()).isEqualTo("relogging");

        when(relogins.running(HANDOFF)).thenReturn(false);
        assertThatThrownBy(() -> api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThatThrownBy(() -> api.retry(OWNER, CONVERSATION, HANDOFF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        verifyNoInteractions(approvals);
    }


    @Test
    @DisplayName("주인의 열린 로그인 넘기기면 승인 카드의 단추와 다시 요청이 그 넘기기의 탭으로 진행 기록을 부른다")
    void reachesApprovals() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState state = new LoginCardState("naver.com", "네이버", LoginStep.HUMAN, List.of(), null, "TAB1");
        when(approvals.action(browser(OWNER.id()), HANDOFF, "TAB1", "0123456789abcdef")).thenReturn(state);
        when(approvals.retry(browser(OWNER.id()), HANDOFF, "TAB1")).thenReturn(state);

        assertThat(api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef")).isEqualTo(state);
        assertThat(api.retry(OWNER, CONVERSATION, HANDOFF)).isEqualTo(state);
        verify(gate, times(2)).leaveCard(OWNER.id());
    }


    @Test
    @DisplayName("값을 다시 받는 카드를 돌려줄 때는 로그인이 끝난 넘기기로 적지 않아 서버가 카드를 먼저 닫지 않고, 정말 끝난 카드를 돌려줄 때만 적는다")
    void reenterCardIsNotConfirmed() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(action.publicId()).thenReturn(HANDOFF);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState reenter = new LoginCardState("naver.com", "네이버", LoginStep.DONE, List.of("username", "password"), "reenter", null);
        when(approvals.retry(browser(OWNER.id()), HANDOFF, "TAB1")).thenReturn(reenter);
        when(approvals.action(browser(OWNER.id()), HANDOFF, "TAB1", "0123456789abcdef"))
            .thenReturn(new LoginCardState("naver.com", "네이버", LoginStep.DONE, List.of(), null, null));

        assertThat(api.retry(OWNER, CONVERSATION, HANDOFF)).isEqualTo(reenter);
        verify(turns, never()).confirmed(any());

        api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef");
        verify(turns).confirmed(actions.findByPublicId(HANDOFF).orElseThrow());
    }


    @Test
    @DisplayName("남의 넘기기, 다른 대화, 로그인이 아닌 넘기기, 탭 없는 넘기기는 관리자라도 없는 대화와 같고 받은 값을 지우며 원격 화면 열기와 마치기도 같다")
    void hidesOtherHandoffs() {
        List<ConnectorAction> others = List.of(
            action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now())),
            action(OWNER.id(), 31L, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now())),
            action(ADMIN.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.CAPTCHA, "TAB1", Instant.now())),
            action(ADMIN.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, null, Instant.now())));

        for (ConnectorAction other : others) {
            when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(other));
            LoginValues values = values();

            assertThatThrownBy(() -> api.submit(ADMIN, CONVERSATION, HANDOFF, values))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThat(values.get("password").orElseThrow()).containsOnly((byte)0);
            assertThatThrownBy(() -> api.screen(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.done(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.action(ADMIN, CONVERSATION, HANDOFF, "0123456789abcdef"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.retry(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        }
        verifyNoInteractions(approvals);
        verify(logins, never()).submit(any(), any(), anyString(), any());
        verify(logins, never()).screen(any(), any(), anyString());
        verify(logins, never()).done(any(), any());
    }


    private static final SimpleAuthPlan PLAN = new SimpleAuthPlan("auth.example.com", List.of(new SimpleAuthPlan.Target("button|앱", "앱")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("input|이름", "이름"), List.of())),
        new SimpleAuthPlan.Target("button|인증 요청", "인증 요청"), null);


    private ConnectorAction simpleAuthAction(Long userId, HandoffNeed need) {
        ConnectorAction action = action(userId, CONVERSATION, ActionHandoff.open(need, "TAB1", Instant.now()));
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_SIMPLE_AUTH);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_SIMPLE_AUTH));
        when(action.executableArgs()).thenReturn(Optional.of(PLAN.json()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        return action;
    }


    @Test
    @DisplayName("주인의 열린 간편인증 넘기기면 줄의 인자에서 읽은 화면 요소와 넘기기의 탭으로 요청하고, 사람이 한 요청이라 실행 번호는 없다")
    void reachesOwnOpenSimpleAuth() {
        simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);
        SimpleAuthValues values = new SimpleAuthValues(Map.of("name", "홍길동".getBytes(StandardCharsets.UTF_8)));

        api.simpleAuthSubmit(OWNER, CONVERSATION, HANDOFF, values);

        verify(simpleAuths).submit(browser(OWNER.id()), HANDOFF, "example.com", PLAN, "TAB1", values, null);
        verify(gate).leaveCard(OWNER.id());
    }


    @Test
    @DisplayName("간편인증 요청이 갔는지 끝까지 모르면 그 대화에 휴대폰을 확인하라고 알린다")
    void tellsToCheckPhoneWhenUnconfirmed() {
        simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);

        api.onSimpleAuthUnconfirmed(new SimpleAuthUnconfirmed(HANDOFF));

        verify(notices).post(CONVERSATION, HandoffLogins.SIMPLE_AUTH_UNCONFIRMED);
    }


    @Test
    @DisplayName("남의 넘기기, 로그인 넘기기, 인자가 풀리지 않거나 해시가 다른 줄이면 간편인증 카드는 없는 대화와 같은 응답이고 받은 값을 지운다")
    void simpleAuthRefusesOthers() {
        simpleAuthAction(ADMIN.id(), HandoffNeed.SIMPLE_AUTH);
        assertThatThrownBy(() -> api.simpleAuthView(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);

        simpleAuthAction(OWNER.id(), HandoffNeed.LOGIN);
        assertThatThrownBy(() -> api.simpleAuthView(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(ApiException.class);

        ConnectorAction unreadable = simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);
        when(unreadable.executableArgs()).thenReturn(Optional.empty());
        byte[] name = "홍길동".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> api.simpleAuthSubmit(OWNER, CONVERSATION, HANDOFF, new SimpleAuthValues(Map.of("name", name))))
            .isInstanceOf(ApiException.class);
        assertThat(name).containsOnly((byte)0);
        verify(simpleAuths, never()).submit(any(), any(), anyString(), any(), anyString(), any(), any());
    }


    private LoginCardState wayCard(LoginStep step, LoginWays ways) {
        return new LoginCardState("naver.com", "네이버", step, List.of(), null, "TAB1").withWays(ways);
    }


    private void openLoginCard() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(action.publicId()).thenReturn(HANDOFF);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
    }


    @Test
    @DisplayName("대화에서 코드로 하겠다고 하면 그 대화의 열린 카드에서 코드를 고르고, 화면을 읽는 동안 기다렸다가 앱에 넣을 코드를 돌려준다")
    void choosesCodeFromChat() {
        openLoginCard();
        LoginWays list = new LoginWays(List.of(new LoginWays.Option(LoginWays.choiceId(WayKind.ID), WayKind.ID, null, null),
            new LoginWays.Option(LoginWays.choiceId(WayKind.CODE), WayKind.CODE, "일회용 번호", null)), null, null);
        LoginCardState coded = new LoginCardState("naver.com", "네이버", LoginStep.HUMAN, List.of(), null, "TAB1",
            new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678"));
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.METHOD, list), coded);
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", LoginWays.choiceId(WayKind.CODE))).thenReturn(wayCard(LoginStep.JUDGING, null));

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).isEqualTo(LoginMethodRequests.CHANGED);
        assertThat(result.code()).isEqualTo("1234 5678");
        assertThat(result.toString()).as("로그에 코드가 남지 않는다").doesNotContain("1234");
    }


    @Test
    @DisplayName("다른 대화의 카드거나 그 화면에 없는 방법이면 아무것도 누르지 않는다")
    void doesNotPressWithoutTheMethod() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.METHOD,
            new LoginWays(List.of(new LoginWays.Option(LoginWays.choiceId(WayKind.ID), WayKind.ID, null, null)), null, null)));

        assertThatThrownBy(() -> api.choose(OWNER, 99L, HANDOFF, WayKind.ID)).isInstanceOf(ApiException.class);
        LoginMethodResult missing = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.QR);
        assertThat(missing.status()).isEqualTo(LoginMethodRequests.NOT_OFFERED);
        assertThat(missing.offered()).containsExactly(WayKind.ID);
        verifyNoInteractions(providers);
    }


    @Test
    @DisplayName("아이디로 시작한 카드에서 코드로 바꿔 달라고 했는데 화면에 코드가 나오지 않으면 바꿨다고 하지 않는다")
    void tellsWhenMethodDidNotShow() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.CREDENTIALS, new LoginWays(List.of(), null, "back")));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", LoginWays.choiceId(WayKind.CODE)))
            .thenReturn(wayCard(LoginStep.METHOD, null).withUnpressed("일회용 번호"));

        assertThat(api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE).status()).isEqualTo(LoginMethodRequests.NOT_SHOWN);
    }


    private static LoginCardState phoneCard(LoginApproval approval) {
        return new LoginCardState("naver.com", "네이버", LoginStep.HUMAN, List.of(), null, "TAB1", approval);
    }


    @Test
    @DisplayName("방법이 코드 하나뿐인 카드에서 코드를 보내 달라고 하면, 방법 목록이 없어도 누르지 않고 지금 코드를 주고 카드를 다룬 때를 남긴다. 화면에 없는 QR 은 없다고 한다")
    void givesCodeOfSingleWayCard() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN))
            .thenReturn(phoneCard(new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678")));

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).isEqualTo(LoginMethodRequests.CHANGED);
        assertThat(result.code()).isEqualTo("1234 5678");
        verify(turns).touched(any());
        assertThat(api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.QR).status()).isEqualTo(LoginMethodRequests.NOT_OFFERED);
        verifyNoInteractions(providers);
    }


    @Test
    @DisplayName("시간이 지난 코드 카드에서 코드를 다시 달라고 하면 새 코드를 받아 준다")
    void refreshesExpiredCodeFromChat() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN))
            .thenReturn(phoneCard(new LoginApproval(List.of(), null, true, List.of(), null, null, "refresh", null)));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", "refresh"))
            .thenReturn(phoneCard(new LoginApproval(List.of(), 180, false, List.of()).withCode("350 118")));

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).isEqualTo(LoginMethodRequests.CHANGED);
        assertThat(result.code()).isEqualTo("350 118");
    }


    /** 화면을 읽는 중인 카드에서 코드로 하겠다고 말하고, 읽기가 끝나면 고르려고 뒤에서 기다리는 일을 돌려준다. */
    private Runnable wishCodeWhileReading(LoginCardState read) {
        openLoginCard();
        api.methodWait = Duration.ZERO;
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.JUDGING, null), read);

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).as("없는 방법이라고 하지 않는다").isEqualTo(LoginMethodRequests.READING);
        verifyNoInteractions(providers);
        ArgumentCaptor<Runnable> later = ArgumentCaptor.forClass(Runnable.class);
        verify(tasks).start(anyString(), later.capture());
        return later.getValue();
    }


    private static LoginWays codeAndId() {
        return new LoginWays(List.of(new LoginWays.Option(LoginWays.choiceId(WayKind.CODE), WayKind.CODE, null, null),
            new LoginWays.Option(LoginWays.choiceId(WayKind.ID), WayKind.ID, null, null)), null, null);
    }


    @Test
    @DisplayName("화면 읽기가 기다리는 시간을 넘기면 아직 읽는 중이라고 답하고, 말한 방법은 읽기가 끝난 뒤 카드에서 고른다")
    void appliesWishAfterReading() {
        Runnable later = wishCodeWhileReading(wayCard(LoginStep.METHOD, codeAndId()));
        when(providers.method(any(), any(), anyString(), anyString()))
            .thenReturn(phoneCard(new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678")));

        later.run();

        verify(providers).method(browser(OWNER.id()), HANDOFF, "TAB1", LoginWays.choiceId(WayKind.CODE));
    }


    @Test
    @DisplayName("읽는 동안 코드를 말했어도 그사이 사람이 카드에서 다른 방법을 골랐으면 뒤에서 바꾸지 않는다")
    void personOverridesWish() {
        Runnable later = wishCodeWhileReading(wayCard(LoginStep.METHOD, codeAndId()));
        when(providers.method(any(), any(), anyString(), anyString())).thenReturn(wayCard(LoginStep.CREDENTIALS, null));
        api.method(OWNER, CONVERSATION, HANDOFF, LoginWays.choiceId(WayKind.ID));

        later.run();

        verify(providers, never()).method(any(), any(), anyString(), eq(LoginWays.choiceId(WayKind.CODE)));
    }


    @Test
    @DisplayName("코드를 보내 달라고 했을 때 웹의 읽기와 겹쳐 카드를 읽지 못해도, 오류로 끝내지 않고 다시 읽어 코드를 준다")
    void readsAgainWhenCardIsBusy() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenThrow(BrowserLogins.busy())
            .thenReturn(phoneCard(new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678")));

        assertThat(api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE).code()).isEqualTo("1234 5678");
    }


    @Test
    @DisplayName("읽기가 끝나 말한 방법을 고를 때 읽기나 누르기가 다른 요청과 겹쳐도, 말한 방법을 버리지 않고 다시 고른다")
    void keepsWishWhenCardIsBusy() {
        Runnable later = wishCodeWhileReading(wayCard(LoginStep.METHOD, codeAndId()));
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenThrow(BrowserLogins.busy()).thenReturn(wayCard(LoginStep.METHOD, codeAndId()));
        when(providers.method(any(), any(), anyString(), anyString())).thenThrow(BrowserLogins.busy())
            .thenReturn(phoneCard(new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678")));

        later.run();

        verify(providers, times(2)).method(browser(OWNER.id()), HANDOFF, "TAB1", LoginWays.choiceId(WayKind.CODE));
    }


    @Test
    @DisplayName("말한 방법을 기다리는 사이 카드가 닫혔으면 더 읽지 않고 끝낸다")
    void closedCardEndsWish() {
        Runnable later = wishCodeWhileReading(wayCard(LoginStep.METHOD, codeAndId()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.empty());

        later.run();

        verifyNoInteractions(providers);
        assertThatThrownBy(() -> api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("누르기가 다른 요청과 겹쳐 거절되면 고른 것으로 치지 않고, 기다리는 시간 안에 다시 눌러 코드를 준다")
    void pressesAgainWhenPressIsBusy() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.METHOD, codeAndId()));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", LoginWays.choiceId(WayKind.CODE))).thenThrow(BrowserLogins.busy())
            .thenReturn(phoneCard(new LoginApproval(List.of(), 100, false, List.of()).withCode("1234 5678")));

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).isEqualTo(LoginMethodRequests.CHANGED);
        assertThat(result.code()).isEqualTo("1234 5678");
        verify(tasks, never()).start(anyString(), any());
    }


    @Test
    @DisplayName("새 코드 받기가 다른 요청과 겹쳐 거절돼도 다시 눌러 새 코드를 준다")
    void refreshesAgainWhenPressIsBusy() {
        openLoginCard();
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN))
            .thenReturn(phoneCard(new LoginApproval(List.of(), null, true, List.of(), null, null, "refresh", null)));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", "refresh")).thenThrow(BrowserLogins.busy())
            .thenReturn(phoneCard(new LoginApproval(List.of(), 180, false, List.of()).withCode("350 118")));

        assertThat(api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE).code()).isEqualTo("350 118");
    }


    @Test
    @DisplayName("비서가 고르려고 기다리는 사이 사람이 카드에서 다른 방법을 고르면, 비서의 말이 먼저였어도 서버가 덮어 누르지 않는다")
    void personOverridesWhileChoosing() {
        openLoginCard();
        String id = LoginWays.choiceId(WayKind.ID);
        String code = LoginWays.choiceId(WayKind.CODE);
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(wayCard(LoginStep.METHOD, codeAndId()));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", id)).thenReturn(wayCard(LoginStep.CREDENTIALS, null));
        when(providers.method(browser(OWNER.id()), HANDOFF, "TAB1", code)).thenAnswer(call -> {
            api.method(OWNER, CONVERSATION, HANDOFF, id);
            throw BrowserLogins.busy();
        });

        LoginMethodResult result = api.choose(OWNER, CONVERSATION, HANDOFF, WayKind.CODE);

        assertThat(result.status()).as("나오지 않았다고 하지 않는다").isEqualTo(LoginMethodRequests.PERSON_CHOSE);
        verify(providers, times(1)).method(browser(OWNER.id()), HANDOFF, "TAB1", code);
        verify(tasks, never()).start(anyString(), any());
    }


    @Test
    @DisplayName("읽는 동안 코드를 말한 뒤 마음을 바꿔 값을 내거나 승인 단추를 누르거나 다시 요청하면, 서버가 뒤에서 코드로 바꾸지 않는다")
    void submitOverridesWish() {
        List<Runnable> person = List.of(() -> api.submit(OWNER, CONVERSATION, HANDOFF, values()),
            () -> api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef"), () -> api.retry(OWNER, CONVERSATION, HANDOFF));
        LoginCardState next = wayCard(LoginStep.CREDENTIALS, null);
        when(logins.submit(any(), any(), anyString(), any(), any())).thenReturn(next);
        when(approvals.action(any(), any(), anyString(), anyString())).thenReturn(next);
        when(approvals.retry(any(), any(), anyString())).thenReturn(next);
        for (Runnable act : person) {
            clearInvocations(tasks);
            Runnable later = wishCodeWhileReading(wayCard(LoginStep.METHOD, codeAndId()));
            act.run();
            later.run();
        }

        verifyNoInteractions(providers);
    }
}
