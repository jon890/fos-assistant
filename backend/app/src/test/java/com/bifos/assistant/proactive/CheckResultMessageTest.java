package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResult.Line;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/**
 * 살펴보기가 끝나면 기본 대화에 결과 메시지를 남기는지 본다(check-result-message 스펙 PR1). 대역 Hermes 의 도구 사건은 실제 스트림 사건 모양
 * ({@code tool.started}, {@code tool.completed})으로 흘린다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
class CheckResultMessageTest extends ProactiveTestSupport {

    private static final String READ_URL = "https://news.example.test/kafka";

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConnectorActionRepository actions;

    private CurrentUser user;
    private Agent agent;


    @BeforeEach
    void prepare() {
        when(connector.readCatalog()).thenReturn(List.of(
            manifest("gmail", "Gmail", "gmail", "search"),
            manifest("sample-shopping", "예시 쇼핑", "sample_shopping", "orders")));
        ConnectorCatalogTimes.expire();
        user = newUser();
        agent = primaries.make(user, newAgent(user));
    }


    @Test
    @DisplayName("Gmail 성공과 웹 읽기는 확인 줄, 예시 쇼핑 실패는 연결 화면 링크가 붙은 실패 줄, 플러그인 id 가 없는 출처 실패는 링크 없는 경고 줄이다")
    void sourceFactsBecomeLines() throws InterruptedException {
        streams(
            tool("mcp__gmail__search", false, null),
            tool("web_extract", false, "{\"results\":[{\"url\":\"" + READ_URL + "\",\"content\":\"본문\"}]}"),
            tool("mcp__sample_shopping__orders", true, null));

        startManual(user, agent, findingOutput(READ_URL, "[{\"text\":\"사내 위키가 응답하지 않았다\"}]", ""));

        RoomResult result = onlyResult();
        assertThat(result.lines()).extracting(Line::type, Line::text).containsExactly(
            tuple("CHECKED", "Gmail 을 확인했어요"),
            tuple("CHECKED", "웹을 확인했어요"),
            tuple("FINDING", "카프카 정확히 한 번 처리"),
            tuple("SOURCE_FAILURE", "예시 쇼핑을 확인하지 못했어요"),
            tuple("SOURCE_FAILURE", "사내 위키가 응답하지 않았다"));
        assertThat(result.lines().get(0).source()).isEqualTo(new RoomResult.Source("PLUGIN", "gmail", "Gmail"));
        assertThat(result.lines().get(2).source().kind()).as("그 트리가 읽은 주소의 발견").isEqualTo("WEB");
        assertThat(result.lines().get(2).link().url()).isEqualTo(READ_URL);
        assertThat(result.lines().get(3).source().connectorId()).isEqualTo("sample-shopping");
        assertThat(result.lines().get(3).link().kind()).isEqualTo("CONNECTIONS");
        assertThat(result.lines().get(4).source().kind()).isEqualTo("WARNING");
        assertThat(result.lines().get(4).link()).isNull();
        assertThat(result.agent().code()).isEqualTo(agent.code());
    }


    @Test
    @DisplayName("모델이 성공한 플러그인의 id 를 출처 실패에 적으면 확인 줄 대신 그 플러그인의 실패 줄과 연결 화면 링크가 된다")
    void reportedConnectorIdBecomesPluginFailure() throws InterruptedException {
        streams(tool("mcp__gmail__search", false, null));

        startManual(user, agent, findingOutput(READ_URL, "[{\"connectorId\":\"gmail\",\"text\":\"본문 권한이 없다\"}]", ""));

        RoomResult result = onlyResult();
        assertThat(result.lines()).extracting(Line::type, Line::text)
            .containsExactly(tuple("FINDING", "카프카 정확히 한 번 처리"), tuple("SOURCE_FAILURE", "Gmail 을 확인하지 못했어요"));
        assertThat(result.lines().getLast().source().connectorId()).isEqualTo("gmail");
        assertThat(result.lines().getLast().link().kind()).isEqualTo("CONNECTIONS");
    }


    @Test
    @DisplayName("도구를 부르지 않은 결과에는 확인 줄이 없다")
    void noToolsNoCheckedLine() throws InterruptedException {
        startManual(user, agent, findingOutput("https://docs.example.test/a", "[]", ""));

        assertThat(onlyResult().lines()).extracting(Line::type).doesNotContain("CHECKED", "CHECKED_MORE");
    }


    @Test
    @DisplayName("제안 2건을 낸 결과는 제안 줄과 그 turn 의 루트 실행 번호를 갖는다")
    void suggestionsLineAndRoot() throws InterruptedException {
        startManual(user, agent, findingOutput("https://docs.example.test/a", "[]", suggestions("하나", "둘")));

        RoomResult result = onlyResult();
        assertThat(result.lines()).extracting(Line::type, Line::text).contains(tuple("SUGGESTIONS", "할 일 2건을 제안했어요"));
        assertThat(result.rootExecutionId()).isEqualTo(latestCheck().rootExecutionId());
    }


    @Test
    @DisplayName("무소식이어도 제안을 1건 냈으면 제안 줄만 든 결과 메시지가 남고, 사람의 turn 과 엇갈린 그 줄은 끼어든 줄로 다시 생성과 질문 묶음에서 빠진다")
    void suggestionOnlyNothingNewLeavesResult() throws InterruptedException {
        startManual(user, agent, block("{\"version\":3,\"outcome\":\"NOTHING_NEW\"," + suggestions("하나") + "\"findings\":[]}"));

        ChatMessage line = onlyResultLine();
        assertThat(RoomResults.read(line.content()).orElseThrow().lines()).extracting(Line::type, Line::text)
            .containsExactly(tuple("SUGGESTIONS", "할 일 1건을 제안했어요"));
        assertThat(RoomLines.interjected(line)).isTrue();
    }


    @Test
    @DisplayName("모델이 새로 알릴 것을 고르지 않은 단추 살펴보기는 기본 대화에 새 줄을 남기지 않고 살펴보기 줄의 끝난 시각은 갱신된다")
    void nothingChosenLeavesNothing() throws InterruptedException {
        startManual(user, agent, findingOutput("https://docs.example.test/a", "[]", ""));
        assertThat(roomLines()).hasSize(1);
        clock.set(clock.instant().plus(Duration.ofHours(1)));

        startManual(user, agent, block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}"));

        assertThat(roomLines()).as("두 번째 살펴보기는 남기지 않는다").hasSize(1);
        assertThat(latestCheck().finishedAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("모델이 전에 알린 발견을 다시 고르면 서버가 거르지 않고 기본 대화에 결과 메시지로 보인다")
    void chosenAgainIsShown() throws InterruptedException {
        startManual(user, agent, findingOutput("https://docs.example.test/a", "[]", ""));
        clock.set(clock.instant().plus(Duration.ofHours(1)));

        startManual(user, agent, findingOutput("https://docs.example.test/a", "[]", ""));

        assertThat(roomLines()).hasSize(2);
        assertThat(RoomResults.read(roomLines().getLast().content()).orElseThrow().lines())
            .extracting(Line::type, Line::text)
            .contains(tuple("FINDING", "카프카 정확히 한 번 처리"));
    }


    @Test
    @DisplayName("쓰기를 허용한 살펴보기가 승인 카드 1장을 만들면 승인 줄이 그 점검 자리로 가는 링크를 단다")
    void approvalLine() throws InterruptedException {
        String output = block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}");
        stub().willAnswer(command -> {
            AgentExecution root = executions.findByUserIdAndRootExecutionIdIsNullOrderByIdDesc(user.id(), PageRequest.of(0, 1))
                .getFirst();
            ConnectorAction action = ConnectorAction.decided(user.id(), "gmail", agent.id(), root, "mcp__gmail__send", "send",
                new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.REQUIRED), false,
                "approval-" + UUID.randomUUID(), "0".repeat(64), clock.instant());
            action.markCheckTree();
            action.awaitApproval(clock.instant().plus(Duration.ofDays(1)));
            actions.save(action);
            return answer(output);
        });

        checkService.start(user, agent.code(), CheckTrigger.MANUAL);
        awaitIdle();

        RoomResult result = onlyResult();
        assertThat(result.lines()).extracting(Line::type, Line::text).containsExactly(tuple("APPROVALS", "승인을 기다리는 일 1건"));
        String spot = conversations.findById(latestCheck().conversationId()).orElseThrow().publicId().toString();
        assertThat(result.lines().getFirst().link()).isEqualTo(new RoomResult.Link("APPROVAL", null, spot));
    }


    private ChatMessage onlyResultLine() {
        List<ChatMessage> lines = roomLines();
        assertThat(lines).as("기본 대화의 결과 메시지").hasSize(1);
        return lines.getFirst();
    }


    private RoomResult onlyResult() {
        return RoomResults.read(onlyResultLine().content()).orElseThrow();
    }


    private List<ChatMessage> roomLines() {
        return rooms.find(user.id())
            .map(room -> messages.findByConversationIdOrderByIdAsc(room.id()).stream().filter(RoomLines::isResult).toList())
            .orElse(List.of());
    }


    private ProactiveCheck latestCheck() {
        return checks.findAll().stream()
            .filter(check -> check.userId().equals(user.id()))
            .max(Comparator.comparing(ProactiveCheck::id))
            .orElseThrow();
    }


    /** 새 발견 하나와 확인하지 못한 출처 글, 제안을 담은 버전 3 결과 블록이다. */
    private String findingOutput(String sourceUrl, String sourceFailures, String suggestions) {
        String now = clock.instant().toString();
        return block("{\"version\":3,\"outcome\":\"FINDINGS\",\"findings\":[{"
            + "\"area\":\"study\",\"topicKey\":\"study:kafka\",\"title\":\"카프카 정확히 한 번 처리\","
            + "\"sourceUrl\":\"" + sourceUrl + "\",\"checkedAt\":\"" + now + "\","
            + "\"whyItMatters\":\"합성 근거\",\"facts\":[\"합성 사실\"],"
            + "\"next\":{\"type\":\"QUESTION\",\"text\":\"살펴볼까요\"}}],"
            + "\"sourceFailures\":" + sourceFailures + "," + suggestions
            + "\"report\":{\"changed\":[\"합성 변화\"],\"done\":[\"합성 확인\"],\"next\":[\"합성 다음\"]}}");
    }


    private static String suggestions(String... titles) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < titles.length; i++) {
            items.add("{\"id\":\"s" + i + "\",\"title\":\"" + titles[i]
                + "\",\"reason\":\"까닭\",\"source\":\"Gmail\",\"offer\":\"다시 알려 드려요\",\"startText\":\"다시 알려 줘\"}");
        }
        return "\"suggestions\":[" + String.join(",", items) + "],";
    }


    /** 도구 하나의 시작과 끝 사건이다. */
    private static List<HermesRunEvent> tool(String name, boolean failed, String detail) {
        return List.of(
            new HermesRunEvent("tool.started", null, name, null, null, null),
            new HermesRunEvent("tool.completed", null, name, detail, 50L, failed));
    }


    @SafeVarargs
    private void streams(List<HermesRunEvent>... tools) {
        List<HermesRunEvent> events = Arrays.stream(tools).flatMap(List::stream).toList();
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            events.forEach(onEvent);
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    private static ConnectorManifest manifest(String id, String title, String server, String tool) {
        return new ConnectorManifest(id, title, "", List.of(), tool, server, 2,
            List.of(new ConnectorTool(tool, "READ", "none", null, null)));
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
