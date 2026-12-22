package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화에서 답하지 않은 선택 카드가 든 답을 저장된 메시지로 고른다(resume-yesterday 스펙 REQ2). 판정 규칙 자체는 {@code AnswerBlocksTest}
 * 의 사례 표가 보고, 여기서는 메시지를 읽고 버전과 말풍선을 맞추는 것을 본다.
 */
@BackendIntegrationTest
class OpenAsksTest {
    private static final Instant AT = Instant.parse("2026-12-04T03:00:00Z");
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";
    private static final String NO_HEADER = "<ask>\n<question>이번 주말 여행은 어디로 가고 싶으세요? 바다나 산이요</question>\n"
        + "<option>바다</option>\n<option>산</option>\n</ask>";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    OpenAsks openAsks;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private long second;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, AT.minusSeconds(3600));
        second = 0;
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    @Test
    @DisplayName("답하지 않은 카드가 든 답은 첫 질문 이름표와 바로 다음 내 글 번호와 함께 나온다")
    void listsUnansweredCards() {
        AgentExecution run = run();
        ChatMessage answer = assistant(run, STORE);
        ChatMessage next = user("잠깐, 다른 거 먼저");
        AgentExecution header = run();
        ChatMessage noHeader = assistant(header, NO_HEADER);

        List<OpenAsk> open = openAsks.of(room.id(), List.of(run.id(), header.id()));

        assertThat(open).extracting(OpenAsk::messageId).containsExactly(answer.id(), noHeader.id());
        assertThat(open.getFirst().place()).isEqualTo("가게");
        assertThat(open.getFirst().nextQuestionId()).isEqualTo(next.id());
        assertThat(open.getFirst().executionId()).isEqualTo(run.id());
        assertThat(open.get(1).place()).as("이름표가 없으면 묻는 문장 앞 20자").isEqualTo("이번 주말 여행은 어디로 가고 싶으세");
        assertThat(open.get(1).nextQuestionId()).isNull();
    }


    @Test
    @DisplayName("카드 둘 가운데 첫 카드만 답한 답은 답하지 않은 둘째 카드의 순번을 준다")
    void pointsFirstUnansweredCard() {
        AgentExecution run = run();
        String twoCards = STORE + "\n<ask>\n<question header=\"날짜\">언제 갈까요?</question>\n"
            + "<option>오늘</option>\n<option>내일</option>\n</ask>";
        assistant(run, twoCards);
        user("가게: 시장");

        List<OpenAsk> open = openAsks.of(room.id(), List.of(run.id()));

        assertThat(open).singleElement().satisfies(ask -> {
            assertThat(ask.askIndex()).isEqualTo(1);
            assertThat(ask.place()).isEqualTo("날짜");
        });
    }


    @Test
    @DisplayName("바로 다음 내 글이나 합친 행의 가리킨 말풍선으로 답한 카드는 나오지 않는다")
    void skipsAnsweredCards() {
        AgentExecution direct = run();
        assistant(direct, STORE);
        user("가게: 시장");
        AgentExecution pointed = run();
        ChatMessage answer = assistant(pointed, STORE);
        user("딴 얘기");
        String content = "가게: 마트\n\n우유도";
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), content, at())
            .withSentParts(new SentParts(List.of(new SentParts.Part(1L, "가게: 마트".length(), AT, answer.id()), new SentParts.Part(2L, "우유도".length(), AT)))));

        assertThat(openAsks.of(room.id(), List.of(direct.id(), pointed.id()))).isEmpty();
    }


    @Test
    @DisplayName("행 전체로 가리킨 답은 답한 것이고 다른 실행의 답은 보지 않는다")
    void readsRowRepliesAndOwnExecutionsOnly() {
        AgentExecution run = run();
        ChatMessage answer = assistant(run, STORE);
        user("딴 얘기");
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "가게: 마트", at()).replyTo(new ReplyRef(answer.id(), null, null)));
        AgentExecution other = run();
        assistant(other, STORE);

        assertThat(openAsks.of(room.id(), List.of(run.id()))).isEmpty();
    }


    @Test
    @DisplayName("다시 만든 답의 옛 버전에만 카드가 있으면 나오지 않는다")
    void ignoresReplacedVersions() {
        AgentExecution first = run();
        ChatMessage old = assistant(first, STORE);
        AgentExecution again = run();
        messages.save(HistoricalChatMessages.regeneratedAnswer(room.id(), "다시 생각해 보니 시장이 좋아요.", again.id(), old.id(), at()));

        assertThat(openAsks.of(room.id(), List.of(first.id(), again.id()))).isEmpty();
    }


    @Test
    @DisplayName("시각 이후의 답만 고르는 읽기는 그 앞 답을 빼고, 번호는 뒤인데 시각이 조금 앞선 줄이 있어도 시각 이후의 답을 놓치지 않는다")
    void sinceUsesMessageFloorWithMargin() {
        AgentExecution old = run();
        assistant(old, STORE);
        Instant since = AT.plusSeconds(3600);
        AgentExecution recent = fixture.root(owner, agent, room, since.plusSeconds(1), since.plusSeconds(2), ExecutionStatus.SUCCEEDED);
        ChatMessage fresh = messages.save(ChatMessage.fromAssistant(room.id(), STORE, recent.id(), since.plusSeconds(1)));
        // 같은 때 저장된 다른 답이 번호는 뒤인데 시각은 2분 앞이다. 하한을 그 시각 그대로 잡으면 앞 번호의 답이 빠진다
        AgentExecution other = fixture.root(owner, agent, room, since.minusSeconds(130), since.minusSeconds(120), ExecutionStatus.SUCCEEDED);
        messages.save(ChatMessage.fromAssistant(room.id(), "다른 답", other.id(), since.minusSeconds(120)));

        List<OpenAsk> open = openAsks.since(room.id(), since);

        assertThat(open).extracting(OpenAsk::messageId).containsExactly(fresh.id());
    }


    private AgentExecution run() {
        Instant at = at();
        return fixture.root(owner, agent, room, at, at.plusSeconds(1), ExecutionStatus.SUCCEEDED);
    }


    private ChatMessage assistant(AgentExecution execution, String content) {
        return messages.save(ChatMessage.fromAssistant(room.id(), content, execution.id(), at()));
    }


    private ChatMessage user(String content) {
        return messages.save(ChatMessage.fromUser(room.id(), owner.id(), content, at()));
    }


    private Instant at() {
        second += 10;
        return AT.plusSeconds(second);
    }
}
