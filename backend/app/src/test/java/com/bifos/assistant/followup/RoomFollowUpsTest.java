package com.bifos.assistant.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.service.RoomFollowUps;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.application.dto.RoomFollowUp;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 기본 대화가 보일 할 일과 제안의 자리를 본다(docs/features/chat/single-chat-ui/design.md 의 「할 일과 알림의 새 자리(PR1)」).
 */
@BackendIntegrationTest
class RoomFollowUpsTest {

    private static final Instant NOW = Instant.parse("2026-11-30T09:00:00Z");

    @Autowired
    TestClock clock;

    @Autowired
    RoomFollowUps roomFollowUps;

    @Autowired
    FollowUpService followUps;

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
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private Conversation archived;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        owner = member();
        agent = agentOf(owner);
        room = conversations.save(Conversation.startedForRoom(owner.id(), "대화방", agent.id(), NOW));
        archived = conversations.save(Conversation.startedBy(owner.id(), "지난 대화", agent.id(), NOW));
    }


    @AfterEach
    void tearDown() {
        for (Long userId : createdUsers) {
            jdbc.update("DELETE FROM follow_up WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM agent_execution WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM conversation WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM agent WHERE owner_user_id = ?", userId);
        }
        createdUsers.clear();
    }


    @Test
    @DisplayName("기본 대화의 답이 낸 제안에는 그 답의 루트 실행 번호가 붙고, 맡긴 실행이 낸 제안도 루트로 간다. 다른 대화의 제안과 직접 더한 줄은 번호가 없다")
    void attachesAnswerExecution() {
        AgentExecution answer = run(room, null);
        AgentExecution delegated = run(room, answer);
        AgentExecution elsewhere = run(archived, null);
        followUps.propose(owner, room.id(), answer.id(), "우유 사기", null, false, null);
        followUps.propose(owner, room.id(), delegated.id(), "택배 찾기", null, false, null);
        followUps.propose(owner, archived.id(), elsewhere.id(), "세금 내기", null, false, null);
        followUps.create(owner, new NewFollowUp("병원 예약", null, false, null));

        List<RoomFollowUp> rows = roomFollowUps.list(owner, room.publicId());

        assertThat(rows)
            .extracting(row -> row.followUp().title(), RoomFollowUp::answerExecutionId)
            .containsExactly(
                tuple("우유 사기", answer.id()),
                tuple("택배 찾기", answer.id()),
                tuple("세금 내기", null),
                tuple("병원 예약", null));
    }


    @Test
    @DisplayName("기본 대화가 아닌 대화를 물으면 빈 목록이고, 남의 대화를 물으면 없는 대화와 같은 오류다")
    void otherConversations() {
        followUps.create(owner, new NewFollowUp("병원 예약", null, false, null));

        assertThat(roomFollowUps.list(owner, archived.publicId())).isEmpty();

        CurrentUser stranger = member();
        assertThatThrownBy(() -> roomFollowUps.list(stranger, room.publicId()))
            .isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    private AgentExecution run(Conversation conversation, AgentExecution parent) {
        AgentExecution.Builder builder = AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(agent.hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant());
        if (parent != null) {
            builder.parentExecutionId(parent.id())
                .rootExecutionId(parent.treeRootId())
                .delegationKey("task-" + UUID.randomUUID());
        }
        return executions.save(builder.build());
    }


    private CurrentUser member() {
        String email = "room-follow-up-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        createdUsers.add(user.id());
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser user) {
        String code = "room-follow-up-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(
            code,
            "할 일 검사 도우미",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
    }
}
