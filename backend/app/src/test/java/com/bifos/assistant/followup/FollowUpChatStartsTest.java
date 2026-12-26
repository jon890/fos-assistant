package com.bifos.assistant.followup;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.service.FollowUpChatStarts;
import com.bifos.assistant.followup.application.service.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.service.FollowUpStarts;
import com.bifos.assistant.followup.application.service.RoomFollowUps;
import com.bifos.assistant.followup.application.dto.ChatStart;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.followup.presentation.ConversationFollowUpController;
import com.bifos.assistant.followup.presentation.FollowUpController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 대화에서 시작한 제안의 내림, 목록, 되돌리기를 본다(docs/features/proactive/attention/flow.md 의 「대화에서 시작한 제안」). */
@BackendIntegrationTest
class FollowUpChatStartsTest {

    private static final Instant NOW = Instant.parse("2026-12-26T09:00:00Z");
    private static final String LIST = "/api/v1/chat/conversations/{conversationId}/follow-up-chat-starts";
    private static final String UNDO = "/api/v1/follow-ups/{id}/chat-starts/{answerExecutionId}/undo";

    @Autowired
    TestClock clock;

    @Autowired
    FollowUpChatStarts chatStarts;

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpRepository rows;

    @Autowired
    RoomFollowUps roomFollowUps;

    @Autowired
    ReactionLedger ledger;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private final List<Long> createdUsers = new ArrayList<>();
    private final AtomicReference<CurrentUser> requester = new AtomicReference<>();
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        owner = member();
        requester.set(owner);
        agent = agentOf(owner);
        room = conversations.save(Conversation.startedForRoom(owner.id(), "대화방", agent.id(), NOW));
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenAnswer(invocation -> requester.get());
        FollowUpConfirmCards cards = mock(FollowUpConfirmCards.class);
        mvc = MockMvcBuilders.standaloneSetup(
            new ConversationFollowUpController(roomFollowUps, cards, chatStarts, currentUser),
            new FollowUpController(followUps, cards, mock(FollowUpStarts.class), chatStarts, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @AfterEach
    void tearDown() {
        for (Long userId : createdUsers) {
            jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM follow_up WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM conversation WHERE user_id = ?", userId);
            // 에이전트를 만들면 기억 묶음 연결 줄이 함께 생긴다. MySQL 은 외래 키로 그 줄이 남은 에이전트를 지우지 못한다.
            jdbc.update("DELETE FROM agent_memory_collection WHERE agent_id IN (SELECT id FROM agent WHERE owner_user_id = ?)", userId);
            jdbc.update("DELETE FROM agent WHERE owner_user_id = ?", userId);
        }
        createdUsers.clear();
    }


    @Test
    @DisplayName("내린 제안은 받아들인 할 일이 되고 그 답의 줄로 보이며, 되돌리면 줄이 없어지고 제안이 다시 뜬다. 거절로는 적지 않는다")
    void startsAndUndoes() throws Exception {
        AgentExecution answer = root();
        UUID id = suggestion("책 반납을 알려 드릴까요?", null);
        UUID left = suggestion("공과금을 볼까요?", null);

        assertThat(chatStarts.start(owner, room.id(), answer.id(), id)).isPresent();
        assertThat(chatStarts.start(owner, room.id(), answer.id(), id)).as("같은 답이 다시 불러도 같은 결과다").isPresent();

        assertThat(statusOf(id)).isEqualTo(FollowUpStatus.OPEN);
        assertThat(statusOf(left)).isEqualTo(FollowUpStatus.PROPOSED);
        mvc.perform(get(LIST, room.publicId())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        assertThat(chatStarts.list(owner, room.publicId()))
            .extracting(ChatStart::followUpId, ChatStart::answerExecutionId, ChatStart::title)
            .containsExactly(tuple(id, answer.id(), "책 반납을 알려 드릴까요?"));
        assertThat(chatStarts.startedBy(owner.id(), room.id(), Set.of(answer.id()))).containsExactly(id.toString());
        assertThat(lastReaction(id)).isEqualTo(FeedbackEventType.ACCEPTED);

        clock.set(NOW.plusSeconds(60));
        mvc.perform(post(UNDO, id, answer.id()))
            .andExpect(matchesContract("proactive"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PROPOSED"));

        assertThat(chatStarts.list(owner, room.publicId())).isEmpty();
        assertThat(chatStarts.startedBy(owner.id(), room.id(), Set.of(answer.id()))).isEmpty();
        assertThat(lastReaction(id)).isEqualTo(FeedbackEventType.RESTORED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND event_type = 'REJECTED'",
            Integer.class, owner.id())).isZero();
        mvc.perform(post(UNDO, id, answer.id())).andExpect(status().isConflict());
        assertThat(chatStarts.start(owner, room.id(), answer.id(), id)).as("사용자가 되돌린 것을 같은 답이 다시 내리지 않는다").isEmpty();
        assertThat(chatStarts.start(owner, room.id(), root().id(), id)).as("뒤의 답은 다시 내릴 수 있다").isPresent();
    }


    @Test
    @DisplayName("비서가 같은 답에서 일을 마쳐 끝낸 할 일도 되돌리고, 살펴보기 제안의 만료는 되돌린 때부터 7일이다")
    void undoesFinishedSuggestion() {
        AgentExecution answer = root();
        UUID id = suggestion("공과금을 볼까요?", NOW.plus(Duration.ofDays(1)));
        chatStarts.start(owner, room.id(), answer.id(), id);
        followUps.done(owner, id);
        assertThat(chatStarts.list(owner, room.publicId())).hasSize(1);
        Instant later = NOW.plus(Duration.ofDays(2));
        clock.set(later);

        chatStarts.undo(owner, id, answer.id());

        FollowUp row = rows.findByPublicIdAndUserId(id, owner.id()).orElseThrow();
        assertThat(row.status()).isEqualTo(FollowUpStatus.PROPOSED);
        assertThat(row.expiresAt()).isEqualTo(later.plus(Duration.ofDays(7)));
        assertThat(row.acceptedAt()).isNull();
        assertThat(row.closedAt()).isNull();
        assertThat(row.openMarker()).isEqualTo(FollowUp.OPEN_MARKER);
        assertThat(followUps.list(owner)).extracting(each -> each.publicId()).containsExactly(id);
    }


    @Test
    @DisplayName("만료된 제안과 거절한 제안, 단추로 받아들인 할 일은 내리지 않고 줄도 남기지 않는다")
    void startsOnlyOpenSuggestion() {
        AgentExecution answer = root();
        UUID expired = suggestion("만료된 제안", NOW);
        UUID rejected = suggestion("거절한 제안", null);
        followUps.reject(owner, rejected);
        UUID accepted = suggestion("받아들인 제안", null);
        followUps.accept(owner, accepted);

        for (UUID id : List.of(expired, rejected, accepted, UUID.randomUUID())) {
            assertThat(chatStarts.start(owner, room.id(), answer.id(), id)).isEmpty();
        }

        assertThat(chatStarts.list(owner, room.publicId())).isEmpty();
        assertThat(statusOf(rejected)).isEqualTo(FollowUpStatus.REJECTED);
    }


    @Test
    @DisplayName("사용자가 그만둔 할 일은 줄이 없어지고 되돌리면 409, 같은 제목의 다른 할 일이 열려 있어도 409, 남의 것은 404 다")
    void rejectsImpossibleUndo() throws Exception {
        AgentExecution answer = root();
        UUID dropped = suggestion("그만둔 일", null);
        UUID finished = suggestion("끝낸 일", null);
        chatStarts.start(owner, room.id(), answer.id(), dropped);
        chatStarts.start(owner, room.id(), answer.id(), finished);
        followUps.drop(owner, dropped);
        followUps.done(owner, finished);
        followUps.create(owner, new NewFollowUp("끝낸 일", null, false, null));

        assertThat(chatStarts.list(owner, room.publicId())).extracting(ChatStart::followUpId).containsExactly(finished);
        for (UUID id : List.of(dropped, finished)) {
            mvc.perform(post(UNDO, id, answer.id()))
                .andExpect(matchesContract("proactive"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOLLOW_UP_STATE_CONFLICT"));
        }
        mvc.perform(post(UNDO, finished, answer.id() + 1)).andExpect(status().isNotFound());
        assertThat(statusOf(finished)).isEqualTo(FollowUpStatus.DONE);

        requester.set(member());
        mvc.perform(post(UNDO, finished, answer.id())).andExpect(status().isNotFound());
        mvc.perform(get(LIST, room.publicId())).andExpect(status().isNotFound());
        assertThat(chatStarts.start(requester.get(), room.id(), answer.id(), finished)).isEmpty();
    }


    /** 만료 시각이 있으면 살펴보기 제안이다. */
    private UUID suggestion(String title, Instant expiresAt) {
        String key = FollowUpService.titleKey(title);
        Long execution = root().id();
        return rows.save(expiresAt == null
            ? FollowUp.proposed(owner.id(), room.id(), execution, title, key, null, false, NOW)
            : FollowUp.suggested(owner.id(), room.id(), execution, title, key, key, expiresAt, NOW)).publicId();
    }


    private FollowUpStatus statusOf(UUID id) {
        return rows.findByPublicIdAndUserId(id, owner.id()).orElseThrow().status();
    }


    private FeedbackEventType lastReaction(UUID id) {
        String key = FeedbackSubjectType.FOLLOW_UP.key(id);
        return ledger.lastUserReactions(owner.id(), List.of(key), List.of(FeedbackEventType.values())).get(key);
    }


    private AgentExecution root() {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(room.id())
            .profileName(agent.hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant())
            .build());
    }


    private CurrentUser member() {
        String email = "chat-start-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        createdUsers.add(user.id());
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser user) {
        String code = "chat-start-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(
            code,
            "대화 시작 검사 도우미",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
    }
}
