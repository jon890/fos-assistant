package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.BrowserTurns;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
 * <p>운영에서 네이버 쇼핑 주문을 맡겼을 때, 첫 turn 의 로그인 카드가 열린 채 남아 브라우저 차례를 쥐었고, 나중에 그 카드의 「다 했어요」 는 탭이 닫혀 실패로
 * 남았다. 이 검사는 그 두 결함을 재현한다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3"})
class MovedOnLoginFlowTest extends SubtaskTestSupport {

    @Autowired
    EarlierLoginCards earlierLogins;

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnHolders holders;


    @Test
    @DisplayName("앞 turn 의 열린 로그인 카드가 브라우저 차례를 쥔 채 뒤 turn 이 같은 사이트를 쓰면 그 카드를 이어 가지 않고 닫아, 뒤 turn 이 맡긴 하위 작업이 바로 차례를 받는다")
    void laterTurnOnSameSiteClosesEarlierLoginCard() {
        AgentExecution earlier = originTurn();
        UUID card = insertLogin(earlier, "naver.com");
        String earlierKey = BrowserTurnKeys.of(earlier);
        assertThat(requests.refusal(earlier)).as("앞 turn 이 로그인 화면을 만나며 차례를 쥐었다").isEmpty();
        turns.refresh(dad.id());
        assertThat(holders.state(dad.id(), earlierKey)).as("끝난 turn 이 열린 로그인 카드로 차례를 쥔다").isEqualTo(HolderState.LOGIN);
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

        assertThat(outcomeOf(card)).as("같은 사이트 키(등록 도메인)면 이어 가지 않는 닫힘으로 닫는다").isEqualTo("MOVED_ON");
        assertThat(holders.state(dad.id(), earlierKey)).isEqualTo(HolderState.GONE);
        assertThat(requests.refusal(execution(subtask))).as("맡긴 하위 작업이 5분을 기다리지 않고 바로 차례를 받는다").isEmpty();
        release(mark);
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


    /** 그 일의 첫 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask running(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, 0);
    }


    private AgentExecution execution(DelegatedSubtask subtask) {
        return executions.findById(subtask.currentExecutionId()).orElseThrow();
    }
}
