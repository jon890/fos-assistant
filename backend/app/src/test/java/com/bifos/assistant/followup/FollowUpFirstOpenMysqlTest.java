package com.bifos.assistant.followup;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 할 일이 하나도 없는 두 사용자가 동시에 첫 할 일을 만들어도 서로 막지 않는지 본다. 빈 자리 잠금은 MySQL 에만 있어 H2 에서는 드러나지 않는다.
 *
 * <p>두 요청이 잠금과 저장 사이에서 만나는 때를 고정하지 못하므로 매번 새 사용자 둘로 되풀이한다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class FollowUpFirstOpenMysqlTest {

    private static final int ROUNDS = 40;
    private static final long WAIT_SECONDS = 20;
    private static final String TITLE = "첫 할 일 4182";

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
    FollowUpService followUps;

    @Autowired
    FollowUpAgentRequests requests;

    private FinishedWorkFixture fixture;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id IN (SELECT user_id FROM follow_up WHERE title = ?)", TITLE);
        fixture.cleanup();
    }


    @Test
    @DisplayName("두 사용자의 비서가 동시에 첫 할 일을 만들어도 둘 다 한 번에 만든다")
    void opensFirstFollowUpsOfTwoUsers() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Callable<FollowUpProposalOutcome> first = opening(fixture.user());
            Callable<FollowUpProposalOutcome> second = opening(fixture.user());

            assertThat(together(first, second)).as("%d 번째", round).containsOnly(FollowUpProposalOutcome.OPENED);
        }
    }


    @Test
    @DisplayName("두 사용자가 화면에서 동시에 첫 할 일을 더해도 둘 다 한 번에 만든다")
    void createsFirstFollowUpsOfTwoUsers() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            CurrentUser first = fixture.user();
            CurrentUser second = fixture.user();

            assertThat(together(() -> create(first), () -> create(second))).as("%d 번째", round).doesNotHaveDuplicates().hasSize(2);
        }
    }


    @Test
    @DisplayName("같은 사용자가 같은 첫 할 일을 동시에 더해도 줄은 하나이고 둘 다 그 줄을 받는다")
    void createsSameFirstFollowUpOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            CurrentUser user = fixture.user();

            assertThat(together(() -> create(user), () -> create(user)).stream().distinct()).as("%d 번째", round).hasSize(1);
            assertThat(followUps.list(user)).hasSize(1);
        }
    }


    private Object create(CurrentUser user) {
        return followUps.create(user, new NewFollowUp(TITLE, null, false, null)).publicId();
    }


    private Callable<FollowUpProposalOutcome> opening(CurrentUser user) {
        Agent agent = fixture.agent(user, "비서");
        Conversation room = fixture.room(user, agent, Instant.now());
        AgentExecution run = fixture.root(user, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        return () -> requests.openNow(user, room.id(), run.id(), TITLE, null, false);
    }


    private static <T> List<T> together(Callable<T> first, Callable<T> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<T> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<T>> running = new ArrayList<>();
            for (Callable<T> call : List.of(first, second)) {
                running.add(pool.submit(() -> {
                    start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            for (Future<T> one : running) {
                answers.add(one.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
        return answers;
    }
}
