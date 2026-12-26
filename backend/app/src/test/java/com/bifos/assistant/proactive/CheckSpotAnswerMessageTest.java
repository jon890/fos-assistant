package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResult.Line;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;

/**
 * 승인 뒤 점검 자리에서 이어진 살펴보기의 답이 기본 대화에 결과 메시지로 남는지 본다(check-result-message 스펙 REQ12).
 *
 * <p>쓰기를 허용한 단추 살펴보기가 첫 turn 에서 승인 줄 하나를 남기고, 그 승인이 성공으로 끝나면 점검 자리의 자동 turn 이 열린다. 대역
 * Hermes 의 그 turn 답을 사례마다 바꾼다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class CheckSpotAnswerMessageTest extends ProactiveTestSupport {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ApplicationEventPublisher publisher;

    private CurrentUser user;
    private Agent agent;


    @BeforeEach
    void prepare() {
        user = newUser();
        agent = primaries.make(user, newAgent(user));
    }


    @AfterEach
    void removeRows() {
        jdbc.update("DELETE FROM connector_action WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", user.id());
    }


    @Test
    @DisplayName("이어진 답에 결과 블록이 있으면 살펴본 에이전트 이름표의 결과 메시지로 발견 줄과 제안 줄이 남고, 옮긴 줄은 없으며 제안은 저장된다")
    void blockAnswerBecomesCheckResult() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        Long autoRoot = approveAndContinue(action, findingOutput(suggestions("하나", "둘")));

        RoomResult result = continuedResult();
        assertThat(result.kind()).isEqualTo(RoomResult.CHECK);
        assertThat(result.agent().code()).isEqualTo(agent.code());
        assertThat(result.rootExecutionId()).as("이어진 turn 의 루트").isEqualTo(autoRoot);
        assertThat(result.lines()).extracting(Line::type, Line::text).contains(
            tuple("FINDING", "카프카 정확히 한 번 처리"),
            tuple("SUGGESTIONS", "할 일 2건을 제안했어요"));
        assertThat(transferLines()).as("옮긴 줄이 없다").isEmpty();
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM follow_up WHERE user_id = ? AND status = 'PROPOSED' AND proposed_by_execution_id = ?", Long.class, user.id(),
            autoRoot)).as("이어진 turn 으로 저장한 제안").isEqualTo(2L);
        Long room = rooms.find(user.id()).orElseThrow().id();
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM follow_up WHERE proposed_by_execution_id = ? AND conversation_id = ?", Long.class, autoRoot, room))
                .as("제안은 기본 대화의 제안이라 결과 메시지 아래 카드로 붙는다").isEqualTo(2L);
    }


    @Test
    @DisplayName("이어진 답의 블록에 새 발견 없이 제안만 있어도 제안 줄과 요약에 적은 결과가 남고 제안 카드로 저장된다")
    void suggestionOnlyBlockIsSaved() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        Long autoRoot = approveAndContinue(action,
            block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"summary\":\"메일을 보냈어요\"," + suggestions("하나") + "\"findings\":[]}"));

        assertThat(continuedResult().lines()).extracting(Line::type, Line::text).containsExactly(tuple("SUGGESTIONS", "할 일 1건을 제안했어요"));
        assertThat(continuedResult().detail()).startsWith("메일을 보냈어요");
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM follow_up WHERE status = 'PROPOSED' AND proposed_by_execution_id = ?", Long.class, autoRoot)).isEqualTo(1L);
    }


    @Test
    @DisplayName("이어진 답의 블록에 새 발견 없이 질문만 있어도 요약에 적은 결과가 자세히 보기에 남는다")
    void questionOnlyBlockKeepsSummary() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        approveAndContinue(action,
            block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"summary\":\"메일을 보냈어요\",\"findings\":[],\"questions\":[\"더 보낼까요\"]}"));

        assertThat(continuedResult().lines()).extracting(Line::type, Line::text).containsExactly(tuple("QUESTION", "더 보낼까요"));
        assertThat(continuedResult().detail()).startsWith("메일을 보냈어요");
    }


    @Test
    @DisplayName("이어진 답의 블록에 요약만 있으면 그 글을 이스케이프해 CHECK_ANSWER 로 남긴다")
    void summaryOnlyBlockBecomesCheckAnswer() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        approveAndContinue(action,
            block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"summary\":\"메일을 [보냈어요](x)\",\"findings\":[]}"));

        assertThat(continuedResult().kind()).isEqualTo(RoomResult.CHECK_ANSWER);
        assertThat(continuedResult().detail()).isEqualTo("메일을 \\[보냈어요\\]\\(x\\)");
    }


    @Test
    @DisplayName("이어진 답에 결과 블록이 없으면 줄이 빈 CHECK_ANSWER 결과 메시지이고 자세히 보기가 답 글이며, 옮긴 줄은 없다")
    void plainAnswerBecomesCheckAnswer() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        approveAndContinue(action, "메일을 보냈어요.\n\n받는 사람이 확인하면 알려 드릴게요.");

        RoomResult result = continuedResult();
        assertThat(result.kind()).isEqualTo(RoomResult.CHECK_ANSWER);
        assertThat(result.agent().code()).isEqualTo(agent.code());
        assertThat(result.lines()).isEmpty();
        assertThat(result.detail()).isEqualTo("메일을 보냈어요.\n\n받는 사람이 확인하면 알려 드릴게요.");
        assertThat(transferLines()).isEmpty();
    }


    @Test
    @DisplayName("이어진 답의 결과 블록이 무소식이고 요약과 제안도 없으면 기본 대화에 새 결과 메시지를 남기지 않는다")
    void emptyBlockLeavesNothing() throws InterruptedException {
        UUID action = checkWithPendingApproval();

        approveAndContinue(action, block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}"));

        assertThat(resultLines()).as("첫 살펴보기의 승인 줄 결과만 있다").hasSize(1);
        assertThat(transferLines()).isEmpty();
    }


    @Test
    @DisplayName("이어진 turn 은 앞 답을 다시 쓰지 말고 새로 나온 것만 블록에 적으라는 지시를 받고, 고르지 않으면 새 결과 메시지를 남기지 않는다")
    void continuedTurnIsToldNotToRepeat() throws InterruptedException {
        UUID action = checkWithPendingApproval(findingOutput(""));

        approveAndContinue(action, block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}"));

        assertThat(stub().received().getLast().instructions())
            .contains(TurnIntent.CHECK_SPOT_RULE)
            .doesNotContain(TurnIntent.FULL_ANSWER_RULE)
            .doesNotContain(TurnIntent.OWN_RESULT_RULE);
        assertThat(resultLines()).as("첫 살펴보기의 결과만 있다").hasSize(1);
        assertThat(transferLines()).isEmpty();
    }


    /** 쓰기를 허용한 단추 살펴보기가 첫 turn 에서 살펴보기 트리의 승인 줄 하나를 남긴다. 그 승인의 공개 번호다. */
    private UUID checkWithPendingApproval() throws InterruptedException {
        return checkWithPendingApproval(block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}"));
    }


    /** 그 결과 블록으로 답하는 첫 turn 이 승인 줄 하나를 남긴다. */
    private UUID checkWithPendingApproval(String output) throws InterruptedException {
        UUID[] created = new UUID[1];
        stub().willAnswer(command -> {
            AgentExecution root = executions.findByUserIdAndRootExecutionIdIsNullOrderByIdDesc(user.id(), PageRequest.of(0, 1))
                .getFirst();
            ConnectorAction action = ConnectorAction.decided(user.id(), "gmail", agent.id(), root, "mcp__gmail__send", "send",
                new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.REQUIRED), false,
                "approval-" + UUID.randomUUID(), "0".repeat(64), clock.instant());
            action.markCheckTree();
            action.awaitApproval(clock.instant().plus(Duration.ofDays(1)));
            created[0] = actions.save(action).publicId();
            return answer(output);
        });
        checkService.start(user, agent.code(), CheckTrigger.MANUAL);
        awaitIdle();
        assertThat(resultLines()).as("첫 살펴보기는 승인 줄 결과를 남긴다").hasSize(1);
        return created[0];
    }


    /** 승인 줄을 성공으로 끝내고 점검 자리의 자동 turn 을 연다. 그 turn 의 루트 실행 번호다. */
    private Long approveAndContinue(UUID action, String continued) throws InterruptedException {
        Long spot = latestCheck().conversationId();
        stub().willAnswer(command -> answer(continued));
        jdbc.update(
            "UPDATE connector_action SET status = 'SUCCEEDED', result_text = ?, executed_at = ? WHERE user_id = ?",
            "{\"sent\":true}", Timestamp.from(clock.instant()), user.id());
        publisher.publishEvent(new ConnectorActionChanged(spot, action));
        awaitIdle();
        return executions.findByUserIdAndRootExecutionIdIsNullOrderByIdDesc(user.id(), PageRequest.of(0, 1)).getFirst().id();
    }


    /** 첫 살펴보기 뒤에 이어진 답이 남긴 결과 메시지 하나다. */
    private RoomResult continuedResult() {
        List<ChatMessage> lines = resultLines();
        assertThat(lines).as("첫 살펴보기의 결과와 이어진 답의 결과").hasSize(2);
        return RoomResults.read(lines.getLast().content()).orElseThrow();
    }


    private List<ChatMessage> resultLines() {
        return roomMessages().stream().filter(RoomLines::isResult).toList();
    }


    private List<ChatMessage> transferLines() {
        return roomMessages().stream()
            .filter(message -> message.content() != null && message.content().startsWith(RoomLines.TRANSFER_HEAD))
            .toList();
    }


    private List<ChatMessage> roomMessages() {
        return rooms.find(user.id()).map(room -> messages.findByConversationIdOrderByIdAsc(room.id())).orElse(List.of());
    }


    private ProactiveCheck latestCheck() {
        return checks.findAll().stream()
            .filter(check -> check.userId().equals(user.id()))
            .max(Comparator.comparing(ProactiveCheck::id))
            .orElseThrow();
    }


    /** 새 발견 하나와 제안을 담은 버전 3 결과 블록이다. */
    private String findingOutput(String suggestions) {
        String now = clock.instant().toString();
        return block("{\"version\":3,\"outcome\":\"FINDINGS\",\"findings\":[{"
            + "\"area\":\"study\",\"topicKey\":\"study:kafka\",\"title\":\"카프카 정확히 한 번 처리\","
            + "\"sourceUrl\":\"https://docs.example.test/kafka\",\"checkedAt\":\"" + now + "\","
            + "\"whyItMatters\":\"합성 근거\",\"facts\":[\"합성 사실\"],"
            + "\"next\":{\"type\":\"QUESTION\",\"text\":\"살펴볼까요\"}}],"
            + "\"sourceFailures\":[]," + suggestions
            + "\"report\":{\"changed\":[\"합성 변화\"],\"done\":[\"합성 확인\"],\"next\":[\"합성 다음\"]}}");
    }


    private static String suggestions(String... titles) {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < titles.length; i++) {
            items.append(i == 0 ? "" : ",").append("{\"id\":\"s").append(i).append("\",\"title\":\"").append(titles[i])
                .append("\",\"reason\":\"까닭\",\"source\":\"Gmail\",\"offer\":\"다시 알려 드려요\",\"startText\":\"다시 알려 줘\"}");
        }
        return "\"suggestions\":[" + items + "],";
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
