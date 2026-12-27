package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.reply.application.CardAnswerOrigins;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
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
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 이어 하기로 확인한 카드의 답을 저장하면 그 카드가 답한 것이 되는지 본다. */
@BackendIntegrationTest
class CardAnswerSaveTest {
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

    @Autowired
    ChatTurnRouting routing;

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
    @DisplayName("바로 보낸 카드의 답 앞에 다른 글이 먼저 저장됐으면 카드를 가리킨 글로 남겨 같은 카드의 두 번째 답이 이어 하기로 지나지 않는다")
    void marksAnswerWhenAnotherTextWasSavedFirst() {
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "딴 얘기", AT.plusSeconds(5)));

        ChatMessage saved = saveAnswer();

        assertThat(saved.sentParts().parts()).singleElement().satisfies(part -> {
            assertThat(part.replyMessageId()).isEqualTo(card.id());
            assertThat(part.askMessageId()).isEqualTo(card.id());
        });
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("카드 바로 다음에 놓이는 답은 답장으로 보이지 않게 가리킨 번호 없이 어느 카드의 답인지만 남기고 카드는 닫힌다")
    void marksAdjacentAnswerWithoutPointing() {
        assertThat(saveAnswer().sentParts().parts()).singleElement().satisfies(part -> {
            assertThat(part.replyMessageId()).isNull();
            assertThat(part.askMessageId()).isEqualTo(card.id());
        });
        assertThat(after(Duration.ofHours(1)).executionOf(room.id(), card.id(), card.id(), ANSWER, queue(), null)).isEmpty();
    }


    @Test
    @DisplayName("지난 카드에 답장으로 한 답은 답장과 함께 어느 카드의 답인지도 남긴다")
    void marksRepliedAnswer() {
        ChatMessage saved = save(new ReplyRef(card.id(), null, null), answering());

        assertThat(saved.reply().messageId()).isEqualTo(card.id());
        assertThat(saved.sentParts().parts()).singleElement().satisfies(part -> {
            assertThat(part.replyMessageId()).isNull();
            assertThat(part.askMessageId()).isEqualTo(card.id());
        });
    }


    @Test
    @DisplayName("입력창에 쓴 글은 카드의 답 꼴이어도 카드의 답으로 남기지 않는다")
    void leavesTypedTextUnmarked() {
        assertThat(save(null, new TurnIntent.Fresh()).sentParts()).isNull();
    }


    private ChatMessage saveAnswer() {
        return save(null, answering());
    }


    private TurnIntent.Fresh answering() {
        return new TurnIntent.Fresh().withFollowed(List.of(run.id())).withAnsweredCard(card.id());
    }


    private ChatMessage save(ReplyRef reply, TurnIntent.Fresh intent) {
        Long id = routing.saveQuestion(owner, room, ANSWER, List.of(), reply, intent, event -> {
        });
        return messages.findById(id).orElseThrow();
    }


    private PendingMessages queue() {
        return pendingMessages.read(room.id());
    }


    private CardAnswerOrigins after(Duration age) {
        return new CardAnswerOrigins(openAsks, Clock.fixed(AT.plus(age), ZoneOffset.UTC));
    }
}
