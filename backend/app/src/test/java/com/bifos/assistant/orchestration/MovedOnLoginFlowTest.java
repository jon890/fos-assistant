package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import com.bifos.assistant.mcp.browser.application.support.LoginTrail;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 비서 turn 의 로그인 카드를 두고 사람이 대화로 넘어간 뒤의 흐름을 실제 DB 와 브라우저 차례 줄로 본다(docs/features/agent/multi-task-card/design.md 의
 * 「대화가 넘어간 로그인 카드」).
 *
 * <p>탭이 닫힌 그 카드의 「다 했어요」 가 실패로 남는 결함을 재현한다. 운영에서는 「다 했어요」 가 사람의 다음 메시지보다 먼저 와 대화가 넘어간 갈래를 타지
 * 않았다. 이 검사는 메시지가 먼저인 순서만 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3"})
class MovedOnLoginFlowTest extends SubtaskTestSupport {

    @Autowired
    EarlierLoginCards earlierCards;

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnHolders holders;

    @Autowired
    BrowserHumanCharge charge;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    McpBrowserTabTools tabTools;

    @Autowired
    SavedValueFills fills;

    @Autowired
    SavedLogins saved;

    @Autowired
    LoginProgress progress;

    @Autowired
    BriefingBrowserScope scope;


    @Test
    @DisplayName("뒤 turn 이 앞 turn 의 로그인 탭을 읽어도 로그인 카드와 그 카드가 쥔 브라우저 차례를 그대로 둔다")
    void readToolOnLeftTabKeepsEarlierCard() {
        runningBrowser();
        AgentExecution earlier = originTurn();
        String earlierKey = BrowserTurnKeys.of(earlier);
        assertThat(requests.refusal(earlier)).isEmpty();
        UUID card = insertLogin(earlier, "naver.com", "LOGIN-TAB", Instant.now());
        turns.refresh(dad.id());
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);
        AgentExecution later = originTurn();
        McpCaller caller = new McpCaller(dad, later, new McpCallContext("root-" + later.id(), "session-" + later.id(), "call_1"));

        tabTools.read(caller, "LOGIN-TAB");

        assertThat(outcomeOf(card)).as("탭 읽기만으로 로그인 대기를 끝내지 않는다").isNull();
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);
        assertThat(turns.ahead(dad.id(), earlierKey)).as("앞 turn 열쇠가 차례를 계속 쥔다").contains(0);
    }


    @Test
    @DisplayName("탭이 닫힌 로그인 카드의 「다 했어요」 는 사람이 이미 다음 메시지를 보냈으면 실패 알림 없이 닫히고, 보내지 않았으면 지금처럼 이어 갈 수 없다고 알린다")
    void doneOnGoneLoginTabAfterMovingOn() {
        AgentExecution first = originTurn();
        UUID movedOn = insertLogin(first, "naver.com", "TAB-GONE", Instant.now().minusSeconds(120));
        UUID waiting = insertLogin(first, "example.com", "TAB-GONE-2", Instant.now().plusSeconds(60));
        // 카드를 띄운 뒤 사람이 대화에 다음 메시지를 보냈다
        messages.save(ChatMessage.fromUser(first.conversationId(), dad.id(), "로그인은 이미 했어요", Instant.now()));
        long notices = notices(first.conversationId());

        HandoffCloseResult closed = buttons.close(dad, first.conversationId(), movedOn, HandoffCloseOutcome.DONE);

        assertThat(closed).as("이어 가지 않고 닫혔다고만 답한다").isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        assertThat(outcomeOf(movedOn)).as("실패(UNAVAILABLE)가 아니다").isEqualTo("MOVED_ON");
        assertThat(notices(first.conversationId())).as("화면이 닫혔다는 알림 줄을 남기지 않는다").isEqualTo(notices);

        HandoffCloseResult unavailable = buttons.close(dad, first.conversationId(), waiting, HandoffCloseOutcome.DONE);

        assertThat(unavailable).as("카드 뒤로 메시지가 없으면 지금처럼 이어 갈 수 없다").isEqualTo(HandoffCloseResult.UNAVAILABLE);
        assertThat(outcomeOf(waiting)).isEqualTo("UNAVAILABLE");
    }


    @Test
    @DisplayName("다른 일이 제공자 창에 저장한 값을 넣고 원래 사이트 주소를 다시 열어 로그인을 확인하면, 그 사이트의 로그인을 기다리던 카드가 닫힌다")
    void providerLoginClosesWaitingCard() {
        runningBrowser();
        UUID waiting = insertLogin(originTurn(), "example.com", "LOGIN-TAB", Instant.now());
        UUID otherSite = insertLogin(originTurn(), "example.net", "OTHER-TAB", Instant.now());
        AgentExecution other = originTurn();
        McpCaller caller = new McpCaller(dad, other, new McpCallContext("root-" + other.id(), "session-" + other.id(), "call_1"));
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget("WORK-TAB", "", "https://www.example.com/my")));
        McpLoginResults results = new McpLoginResults(fills, saved, progress, tabs, scope, new LoginTrail(), earlierCards);

        results.opened(caller, "https://www.example.com/");
        results.filled(caller, "https://accounts.example.org/login");
        results.opened(caller, "https://www.example.com/my");
        results.report(caller, "signed_in");

        assertThat(outcomeOf(waiting)).isEqualTo("DONE");
        assertThat(outcomeOf(otherSite)).as("다른 사이트를 기다리는 카드는 그대로다").isNull();
    }


    @Test
    @DisplayName("제공자 화면에서 로그인됐다고 먼저 알린 뒤 원래 사이트에서 또 알려도 원래 사이트의 카드가 닫히고, 값을 넣기 전에 보지 않은 사이트의 카드는 그대로다")
    void providerThenSiteClosesWaitingCard() {
        runningBrowser();
        UUID waiting = insertLogin(originTurn(), "example.com", "LOGIN-TAB", Instant.now());
        UUID unseen = insertLogin(originTurn(), "example.net", "OTHER-TAB", Instant.now());
        AgentExecution other = originTurn();
        McpCaller caller = new McpCaller(dad, other, new McpCallContext("root-" + other.id(), "session-" + other.id(), "call_1"));
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        McpLoginResults results = new McpLoginResults(fills, saved, progress, tabs, scope, new LoginTrail(), earlierCards);

        results.opened(caller, "https://www.example.com/");
        results.filled(caller, "https://accounts.example.org/login");
        when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget("WORK-TAB", "", "https://accounts.example.org/done")));
        results.report(caller, "signed_in");
        assertThat(outcomeOf(waiting)).as("제공자 화면만으로는 원래 사이트의 카드를 닫지 않는다").isNull();

        when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget("WORK-TAB", "", "https://www.example.net/my")));
        results.report(caller, "signed_in");
        assertThat(outcomeOf(unseen)).isNull();

        when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget("WORK-TAB", "", "https://www.example.com/my")));
        results.report(caller, "signed_in");
        assertThat(outcomeOf(waiting)).isEqualTo("DONE");
    }


    /** 사이트 연결 도구가 남기는 모양의 열린 로그인 카드를 넣는다. 공개 번호를 돌려준다. */
    private UUID insertLogin(AgentExecution origin, String site, String tab, Instant at) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, args_json, created_at, expires_at,"
                + " handoff_need, handoff_tab, handoff_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, 'LOGIN', ?, ?)",
            bytes(publicId), dad.id(), origin.agentId(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), origin.id(), origin.conversationId(),
            UUID.randomUUID().toString(), "0".repeat(64), new ServiceConnectArgs(site, true).json(), Timestamp.from(at),
            Timestamp.from(at.plusSeconds(600)), tab, Timestamp.from(at));
        return publicId;
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private long notices(Long conversationId) {
        return messages.findAll().stream()
            .filter(message -> conversationId.equals(message.conversationId()) && message.role() == MessageRole.SYSTEM)
            .count();
    }
}
