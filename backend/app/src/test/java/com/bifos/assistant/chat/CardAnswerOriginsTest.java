package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.reply.application.CardAnswerOrigins;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 카드 답이라는 표시가 붙은 글을 서버가 확인해, 열린 카드의 답일 때만 그 카드의 실행을 잇는 글로 보는지 본다(공용 사용량 하루 한도 REQ6). */
@BackendIntegrationTest
class CardAnswerOriginsTest {
    private static final Instant AT = Instant.parse("2026-12-04T03:00:00Z");
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";
    private static final String ANSWER = "가게: 시장";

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
    PendingMessageStore pendingMessages;

    @Autowired
    OpenAsks openAsks;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private AgentExecution run;
    private ChatMessage card;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, AT.minusSeconds(3600));
        run = fixture.root(owner, agent, room, AT, AT.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        card = messages.save(ChatMessage.fromAssistant(room.id(), STORE, run.id(), AT));
    }


    @AfterEach
    void tearDown() {
        pendingMessages.change(room.id(), queue -> queue.without(queue.ids()));
        fixture.cleanup();
    }


    @Test
    @DisplayName("열린 카드의 답 꼴이 맞는 글은 그 카드가 든 답의 실행을 잇는다")
    void followsExecutionOfOpenCard() {
        assertThat(after(Duration.ofHours(23)).executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).contains(run.id());
    }


    @Test
    @DisplayName("표시가 없거나, 답 꼴이 아니거나, 24시간이 지났으면 새 요청으로 본다")
    void treatsUnmarkedMismatchedOrExpiredAsNewRequest() {
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), null, null, ANSWER, queue(), null)).isEmpty();
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), null, "다른 일을 새로 해 줘", queue(), null)).isEmpty();
        assertThat(after(Duration.ofHours(24)).executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("이미 답한 카드의 답을 다시 보내면 새 요청으로 본다")
    void treatsAnsweredCardAsNewRequest() {
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "가게: 마트", AT.plusSeconds(10)));

        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("같은 카드의 답이 대기 줄에서 기다리고 있으면 두 번째 답은 새 요청으로 본다")
    void treatsQueuedAnswerAsAnswered() {
        pendingMessages.change(room.id(), queue -> queue.append("가게: 마트", AT, null, null, PlanEdit.NONE, TextSource.PERSON, null, false,
            Followed.of(run.id())));

        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("다른 대화의 카드나 내 글을 가리키면 새 요청으로 본다")
    void treatsForeignOrOwnMessageAsNewRequest() {
        Conversation other = fixture.room(owner, agent, AT);
        ChatMessage mine = messages.save(ChatMessage.fromUser(room.id(), owner.id(), STORE, AT.plusSeconds(10)));

        assertThat(after(Duration.ofHours(1)).executionOf(other.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), mine.id(), null, ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("카드 뒤에 다른 글을 보냈으면 답장 없이 표시만 붙인 답은 몇 번을 보내도 새 요청이고, 카드를 가리킨 답장만 한 번 이어 하기다")
    void rejectsRepeatedUnpointedAnswersAfterAnotherText() {
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "딴 얘기", AT.plusSeconds(10)));
        CardAnswerOrigins origins = after(Duration.ofHours(1));

        for (int second = 20; second <= 30; second += 10) {
            assertThat(origins.executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
            messages.save(ChatMessage.fromUser(room.id(), owner.id(), ANSWER, AT.plusSeconds(second)));
        }

        assertThat(origins.executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).contains(run.id());
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), ANSWER, AT.plusSeconds(40)).replyTo(new ReplyRef(card.id(), null, null)));
        assertThat(origins.executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("답장이 다른 메시지를 가리키거나, 답장 없는 답 앞에 기다리는 글이 있으면 새 요청으로 본다")
    void rejectsReplyToAnotherMessageAndTextBehindQueue() {
        ChatMessage other = messages.save(ChatMessage.fromAssistant(room.id(), "다른 답", run.id(), AT.minusSeconds(10)));
        CardAnswerOrigins origins = after(Duration.ofHours(1));
        assertThat(origins.executionOf(room.id(), card.id(), other.id(), ANSWER, queue(), null)).isEmpty();

        pendingMessages.change(room.id(), queue -> queue.append("기다리는 글", AT));

        assertThat(origins.executionOf(room.id(), card.id(), null, ANSWER, queue(), null)).isEmpty();
        assertThat(origins.executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).contains(run.id());
    }


    private PendingMessages queue() {
        return pendingMessages.read(room.id());
    }


    private CardAnswerOrigins after(Duration age) {
        return new CardAnswerOrigins(openAsks, Clock.fixed(AT.plus(age), ZoneOffset.UTC));
    }
}
