package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.SkillCommandCatalog;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.ConnectorScheduledTasks;
import com.bifos.assistant.task.application.ProactiveScheduleService;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TogetherCalls;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 작업이 하나도 없는 두 사용자가 동시에 첫 작업 줄을 만들어도 서로 막지 않는지 본다. 빈 자리 잠금은 MySQL 에만 있어 H2 에서는 드러나지 않는다.
 *
 * <p>두 요청이 잠금과 저장 사이에서 만나는 때를 고정하지 못하므로 매번 새 사용자로 되풀이한다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class FirstTaskRowMysqlTest {

    private static final int ROUNDS = 40;
    private static final String BOOK = "first-row-book";

    @Autowired
    ConnectorScheduledTasks connectorTasks;

    @Autowired
    ProactiveScheduleService checks;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    SkillCommandCatalog skills;

    @Autowired
    DeployIntake intake;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private final List<Member> created = new ArrayList<>();


    @BeforeEach
    void setUp() {
        ConnectorScheduledTask review = new ConnectorScheduledTask("month-end-review", "말일 지출 리뷰", "지출을 리뷰한다", "0 20 L * *", "book");
        ConnectorManifest manifest = new ConnectorManifest(BOOK, "검사용 가계부", "",
            List.of(new ConnectorField("token", "BOOK_TOKEN", "토큰", "", true, true, null, null)), "check", "book", 2,
            List.of(new ConnectorTool("check", "READ", "none", null, null)), List.of("book"), null, false, false, null,
            null, null, null, null, null, null, null, List.of(), List.of(review));
        when(connector.readCatalog()).thenReturn(List.of(manifest));
        doReturn(Set.of("proactive-check")).when(skills).enabledNames(any(Agent.class));
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
    }


    @AfterEach
    void tearDown() {
        for (Member member : created) {
            Long id = member.user().id();
            jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", id);
            jdbc.update("DELETE FROM task WHERE owner_user_id = ?", id);
            jdbc.update("DELETE FROM connector_connection WHERE user_id = ?", id);
            agents.deleteById(member.agent().id());
            users.deleteById(id);
        }
    }


    @Test
    @DisplayName("두 사용자의 연결이 동시에 준비돼도 둘 다 첫 정기 작업이 생긴다")
    void createsFirstConnectorTasksOfTwoUsers() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Member first = connected();
            Member second = connected();

            TogetherCalls.outcomes(() -> connectorTasks.ready(first.user(), BOOK), () -> connectorTasks.ready(second.user(), BOOK));

            assertThat(List.of(taskCount(first), taskCount(second))).as("%d 번째", round).containsOnly(1);
        }
    }


    @Test
    @DisplayName("두 사용자가 동시에 첫 매일 살펴보기를 켜도 둘 다 한 번에 켜진다")
    void enablesFirstChecksOfTwoUsers() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Member first = member();
            Member second = member();

            assertThat(TogetherCalls.outcomes(() -> enableCheck(first), () -> enableCheck(second))).as("%d 번째", round)
                .containsOnly(TogetherCalls.DONE);
        }
    }


    @Test
    @DisplayName("같은 사용자가 첫 매일 살펴보기를 동시에 두 번 켜면 줄은 하나이고, 진 쪽은 서버 오류가 아니라 AGENT_BUSY 를 받는다")
    void keepsOneCheckForSameUser() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Member member = member();

            assertThat(TogetherCalls.outcomes(() -> enableCheck(member), () -> enableCheck(member))).as("%d 번째", round)
                .contains(TogetherCalls.DONE)
                .isSubsetOf(TogetherCalls.DONE, ErrorCode.AGENT_BUSY.name());
            assertThat(taskCount(member)).isEqualTo(1);
        }
    }


    @Test
    @DisplayName("평가 사용자의 첫 브리핑 발화와 다른 사용자의 첫 매일 살펴보기 켜기가 겹쳐도 둘 다 된다")
    void firesFirstEvaluationBriefingBesideFirstCheck() throws Exception {
        // 발화 줄은 기다림으로 남겨 모델 실행까지 가지 않게 한다. 보는 것은 작업 줄 만들기다
        intake.pause(true);
        for (int round = 0; round < ROUNDS; round++) {
            Member evaluation = evaluation();
            Member other = member();

            assertThat(TogetherCalls.outcomes(() -> briefings.fireEvaluationNow(evaluation.user().id()), () -> enableCheck(other)))
                .as("%d 번째", round).containsOnly(TogetherCalls.DONE);
        }
    }


    @Test
    @DisplayName("두 평가 사용자의 첫 브리핑 발화가 겹쳐도 둘 다 된다")
    void firesFirstBriefingsOfTwoEvaluationUsers() throws Exception {
        intake.pause(true);
        for (int round = 0; round < ROUNDS; round++) {
            Member first = evaluation();
            Member second = evaluation();

            assertThat(TogetherCalls.outcomes(() -> briefings.fireEvaluationNow(first.user().id()), () -> briefings.fireEvaluationNow(second.user().id())))
                .as("%d 번째", round).containsOnly(TogetherCalls.DONE);
        }
    }


    private void enableCheck(Member member) {
        checks.update(member.user(), member.agent().code(), true, "09:00", "Asia/Seoul");
    }


    private int taskCount(Member member) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE owner_user_id = ?", Integer.class, member.user().id());
    }


    private Member connected() {
        Member member = member();
        ConnectorConnection connection = ConnectorConnection.pending(member.user().id(), BOOK, Instant.now());
        connection.connected(new ConnectionFields(Map.of("family", "a"), Map.of()), Instant.now());
        connections.save(connection);
        return member;
    }


    private Member evaluation() {
        Member member = member();
        transactions.executeWithoutResult(status -> users.markEvaluation(member.user().id(), Instant.now()));
        return member;
    }


    private Member member() {
        String code = "first-" + UUID.randomUUID().toString().substring(0, 12);
        String email = code + "@example.com";
        AppUser saved = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        CurrentUser user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        Agent agent = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, saved.id()));
        primaries.make(user, agent);
        Member member = new Member(user, agent);
        created.add(member);
        return member;
    }


    private record Member(CurrentUser user, Agent agent) {
    }
}
