package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.config.WorkLoopSettings;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 비서 turn 의 로그인 카드를 두고 사람이 대화로 넘어간 뒤의 흐름을 실제 DB 와 브라우저 차례 줄로 본다(docs/features/agent/multi-task-card/design.md 의
 * 「대화가 넘어간 로그인 카드」).
 *
 * <p>앞 turn 의 로그인 카드가 열린 채 남아 브라우저 차례를 쥐는 결함과, 탭이 닫힌 그 카드의 「다 했어요」 가 실패로 남는 결함을 재현한다. 운영에서는
 * 「다 했어요」 가 사람의 다음 메시지보다 먼저 와 대화가 넘어간 갈래를 타지 않았다. 이 검사는 메시지가 먼저인 순서만 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3"})
class MovedOnLoginFlowTest extends SubtaskTestSupport {

    @Autowired
    LiveProperties<WorkLoopSettings> settings;

    @Autowired
    EarlierLoginCards earlierLogins;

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


    @Test
    @DisplayName("같은 사이트를 써도 로그인 카드를 유지하고 새 전이를 끈 뒤에만 카드를 닫아 하위 작업에 차례를 넘긴다")
    void laterTurnOnSameSiteClosesEarlierLoginCard() {
        runningBrowser();
        AgentExecution earlier = originTurn();
        String earlierKey = BrowserTurnKeys.of(earlier);
        assertThat(requests.refusal(earlier)).as("앞 turn 이 차례를 쥐고 로그인 화면을 만났다").isEmpty();
        UUID card = insertLogin(earlier, "naver.com");
        turns.refresh(dad.id());
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).as("끝난 turn 이 사람 차지를 만드는 로그인 카드로 맡아 둔 자리를 지킨다").isEqualTo(HolderState.HANDED);
        assertThat(turns.ahead(dad.id(), earlierKey)).contains(0);

        AgentExecution later = originTurn();
        assertThat(later.conversationId()).isEqualTo(earlier.conversationId());
        String mark = held("뒤에맡긴일");
        Long workId = create(later, step(mark));
        DelegatedSubtask subtask = running(workId);

        earlierLogins.siteUsed(earlier, "https://www.naver.com/");
        assertThat(outcomeOf(card)).as("카드를 낸 turn 자신은 닫지 않는다").isNull();
        earlierLogins.siteUsed(later, "https://www.example.com/");
        assertThat(outcomeOf(card)).as("다른 사이트는 닫지 않는다").isNull();

        earlierLogins.siteUsed(later, "https://www.naver.com/");

        assertThat(outcomeOf(card)).as("사이트 사용만으로 로그인 대기를 끝내지 않는다").isNull();
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);

        OverridableLiveProperties.during(settings, new WorkLoopSettings(false));
        earlierLogins.siteUsed(later, "https://www.naver.com/");

        assertThat(outcomeOf(card)).as("같은 사이트 키(등록 도메인)면 이어 가지 않는 닫힘으로 닫는다").isEqualTo("MOVED_ON");
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.GONE);
        assertThat(requests.refusal(execution(subtask))).as("맡긴 하위 작업이 5분을 기다리지 않고 바로 차례를 받는다").isEmpty();
        release(mark);
    }


    @Test
    @DisplayName("로그인 탭을 읽어도 카드와 차례를 유지하고 새 전이를 끈 뒤에만 카드를 닫아 차례를 놓는다")
    void readToolOnLeftTabClosesEarlierCard() {
        runningBrowser();
        AgentExecution earlier = originTurn();
        String earlierKey = BrowserTurnKeys.of(earlier);
        assertThat(requests.refusal(earlier)).isEmpty();
        UUID card = insertLogin(earlier, "naver.com", "LOGIN-TAB", Instant.now());
        turns.refresh(dad.id());
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);
        AgentExecution later = originTurn();
        McpCaller caller = new McpCaller(dad, later, new McpCallContext("root-" + later.id(), "session-" + later.id(), "call_1"));

        tabTools.read(caller, "OTHER-TAB");
        assertThat(outcomeOf(card)).as("다른 탭은 사이트를 모르므로 닫지 않는다").isNull();

        tabTools.read(caller, "LOGIN-TAB");

        assertThat(outcomeOf(card)).as("탭 읽기만으로 로그인 대기를 끝내지 않는다").isNull();
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.HANDED);

        OverridableLiveProperties.during(settings, new WorkLoopSettings(false));
        tabTools.read(caller, "LOGIN-TAB");

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(holders.state(dad.id(), earlierKey, charge.read(dad.id()))).isEqualTo(HolderState.GONE);
        assertThat(turns.ahead(dad.id(), earlierKey)).as("앞 turn 열쇠가 차례를 놓았다").isEmpty();
    }


    @Test
    @DisplayName("하위 작업이 띄운 로그인 카드는 뒤 turn 이 같은 사이트를 써도 닫지 않는다")
    void subtaskLoginCardStays() {
        AgentExecution origin = originTurn();
        String mark = held("로그인기다림");
        Long workId = create(origin, step(mark));
        DelegatedSubtask subtask = running(workId);
        UUID card = insertLogin(execution(subtask), "naver.com");
        AgentExecution later = originTurn();

        earlierLogins.siteUsed(later, "https://www.naver.com/");

        assertThat(outcomeOf(card)).as("하위 작업은 같은 줄 안에서 로그인을 기다린다").isNull();
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인 카드를 연 하위 작업이 멈춘다");
        scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, subtask.id());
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


    private UUID insertLogin(AgentExecution origin, String site) {
        return insertLogin(origin, site, null, Instant.now());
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


    /** 그 일의 첫 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask running(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, 0);
    }


    private AgentExecution execution(DelegatedSubtask subtask) {
        return executions.findById(subtask.currentExecutionId()).orElseThrow();
    }
}
