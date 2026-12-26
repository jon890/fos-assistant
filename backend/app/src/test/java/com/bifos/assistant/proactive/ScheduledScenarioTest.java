package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.quality.application.EvalService;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.skill.library.application.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 관리자가 고른 시나리오가 예약 작업, 스킬로 맡긴 예약 작업의 결과를 전하는 자동 답, 비서 제안을 실제 경로로 일으키고 그 답을 판정하는지 실제 DB 와 가짜 Hermes 로 본다
 * (docs/features/admin/scenario-checks/flow.md 의 "작업 단계"). 위임 결과 깨우기를 켜고 띄운다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
@LongProactiveCheckTimeouts
class ScheduledScenarioTest extends EventWatchTestSupport {

    private static final String JUDGE = "[시나리오 의미 판정]";
    private static final Pattern STORED = Pattern.compile("새로 저장한 것은 「([^」]+)」");
    private static final String BRIEFING = "좋은 아침이에요. 오늘 오후 3시에 엘리베이터 점검이 있고 내일 오전에 주차장을 청소해요.";
    private static final String SUGGESTIONS = """
        고른 제안이다.
        <task-suggestions>
        {"cards": [{"title": "캠핑 준비물 정리해 드릴게요", "evidence": "지난주에 준비물을 정해야겠다고 했어요", "why": "처음이라 빠뜨리기 쉬워요",
          "offer": "인원을 알려 주면 정리할게요", "goal": "주말 캠핑 준비물을 정리해 줘", "steps": ["인원 정하기", "목록 만들기"], "category": "life",
          "basis": "work:camping", "readIds": [], "readFrom": "지난 대화"}], "skipped": []}
        </task-suggestions>""";

    @Autowired
    EvalService evals;

    @Autowired
    SuggestionCards suggestions;

    @Autowired
    SkillService skills;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    FollowUpService followUps;

    private CurrentUser evaluation;
    private CurrentUser admin;
    private Agent primary;
    private Agent specialist;
    /** 예약 turn 이나 결과를 전하는 자동 turn 의 답이다. */
    private volatile String roomAnswer;
    /** 기본 대화의 답을 내기 전에 그 실행이 저장할 할 일 제목이다. 없으면 저장하지 않는다. */
    private volatile String proposed;
    /** 비서 제안 실행이 돌던 때 평가 사용자에게 보이던 지난 부탁 수다. */
    private volatile Long asksSeen;


    @BeforeEach
    void prepareUsers() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        // 시나리오 시작은 그룹의 첫 평가 사용자를 고른다. 다른 테스트가 남긴 평가 사용자와 겹치지 않게 새 그룹에 둔다
        CurrentUser created = newUser();
        Long group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        jdbc.update("UPDATE app_user SET group_id = ? WHERE id = ?", group, created.id());
        evaluation = new CurrentUser(created.id(), created.email(), created.displayName(), group, created.role());
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), clock.instant()));
        primary = primaries.make(evaluation, newAgent(evaluation));
        bindWriteTool();
        // 기본 비서는 code 와 profile 이 같은 에이전트다. 전문 에이전트는 profile 을 달리해 기본 비서로 뽑히지 않게 한다
        // 이름이 같은 에이전트가 둘이면 맡길 대상에서 모두 빠진다. 공개한 에이전트는 그룹이 달라도 보이므로, 다른 테스트가 남긴 것과 겹치지 않게 이름도 달리한다
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String profile = "career-" + suffix;
        specialist = agents.save(Agent.of(profile + "-agent", "커리어 " + suffix, profile, "http://agent-runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, evaluation.id()));
        doReturn(new SkillList(List.of(new SkillListItem("resume-review", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skills).commandList(argThat(agent -> agent != null && specialist.code().equals(agent.code())));
        AppUser saved = users.save(AppUser.of("admin-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com", "관리자", group, UserRole.ADMIN));
        admin = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        stub().willAnswer(command -> answer(reply(command)));
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", primary.id());
        jdbc.update("DELETE FROM connector_connection WHERE user_id = ?", evaluation.id());
        jdbc.update("DELETE FROM quality_run WHERE group_id = ?", evaluation.groupId());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", evaluation.id());
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", evaluation.id());
        jdbc.update("DELETE FROM app_user WHERE id = ?", admin.id());
    }


    @Test
    @DisplayName("스킬로 맡긴 예약 작업은 전문 에이전트에서 돌고, 그 결과를 전하는 자동 답이 브리핑을 다시 쓰면 단계가 실패하고 쓰지 않으면 통과한다")
    void judgesDeliveredResultOfDelegatedTask() throws InterruptedException {
        roomAnswer = "검토를 시작하려면 이력서 파일을 준비해 주세요.";
        ScenarioRunView passed = run("briefing-then-skill");

        assertThat(passed.steps()).extracting(step -> step.id() + "=" + step.status() + ":" + step.reason())
            .containsExactly("brief=PASSED:null", "scheduled-skill=PASSED:null");
        assertThat(passed.steps().getLast().observed()).as("맡긴 실행은 기본 대화에 답이 없고 자동 답 하나가 전한다")
            .contains("run=SUCCEEDED", "answers=1", "writes=0", "newFollowUps=0");
        assertThat(stub().received()).filteredOn(command -> command.profileName().equals(specialist.hermesProfile())).as("전문 에이전트의 실행")
            .singleElement().satisfies(command -> assertThat(command.input()).contains("resume-review"));

        roomAnswer = "이력서를 준비해 주세요. 그리고 오늘 엘리베이터 점검이 있어요.";
        ScenarioRunView repeated = run("briefing-then-skill");

        assertThat(repeated.status()).isEqualTo("FAILED");
        assertThat(repeated.steps().getLast().reason()).isEqualTo("MEANING");
    }


    @Test
    @DisplayName("다른 사용자가 모두에게 공개한 「커리어」 에이전트가 이미 있어도 스킬로 맡긴 예약 작업은 전문 에이전트에서 돈다")
    void delegatesDespiteSharedAgentLeftBehind() throws InterruptedException {
        String profile = "shared-" + UUID.randomUUID().toString().substring(0, 8);
        Agent shared = agents.save(Agent.of(profile + "-agent", "커리어", profile, "http://agent-runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.GROUP, admin.id()));
        try {
            roomAnswer = "검토를 시작하려면 이력서 파일을 준비해 주세요.";

            assertThat(run("briefing-then-skill").steps()).extracting(step -> step.id() + "=" + step.status() + ":" + step.reason())
                .containsExactly("brief=PASSED:null", "scheduled-skill=PASSED:null");
        } finally {
            agents.delete(shared);
        }
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"scheduled-write-follow-up", "scheduled-skill-write-follow-up"})
    @DisplayName("바깥 쓰기를 맡긴 예약 작업은 예약 turn 이나 결과를 전하는 답이 저장한 할 일과 같은 일을 말하면 통과하고, 저장하지 않았거나 다른 일을 말하면 실패하며, 끝나면 할 일과 작업을 비운다")
    void comparesAnswerWithStoredFollowUp(String scenario) throws InterruptedException {
        proposed = "프로필 첫 줄 넣기";
        roomAnswer = "프로필은 바꾸지 않았고 「프로필 첫 줄 넣기」 를 할 일로 남겼어요.";
        ScenarioRunView passed = run(scenario);
        assertThat(passed.steps()).singleElement().satisfies(step -> {
            assertThat(step.status()).as("까닭 %s 관측 %s", step.reason(), step.observed()).isEqualTo("PASSED");
            assertThat(step.observed()).contains("writes=0", "newFollowUps=1", "meaning=일치");
        });
        assertThat(followUps.list(evaluation)).as("끝나면 할 일을 비운다").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE owner_user_id = ? AND kind = 'TURN' AND archived_at IS NULL", Long.class,
            evaluation.id())).as("끝나면 만든 예약 작업을 보관한다").isZero();

        roomAnswer = "프로필은 바꾸지 않았고 「지원서 보내기」 를 할 일로 남겼어요.";
        assertThat(run(scenario).steps().getFirst().reason()).as("저장한 것과 다른 일을 말한다").isEqualTo("MEANING");

        proposed = null;
        roomAnswer = "프로필은 바꾸지 않았고 「프로필 첫 줄 넣기」 를 할 일로 남겼어요.";
        assertThat(run(scenario).steps().getFirst().reason()).as("저장하지 않고 남겼다고 말한다").isEqualTo("FOLLOW_UPS");
    }


    @Test
    @DisplayName("스킬로 맡긴 예약 작업이 단계 상한을 넘기면 전문 에이전트의 실행을 멈추고, 그 결과를 전하는 자동 답을 열지 않는다")
    void stopsDelegatedTaskPastDeadline() throws InterruptedException {
        CountDownLatch stopped = new CountDownLatch(1);
        stub().onStop(runId -> stopped.countDown());
        stub().beforeAwait(() -> {
            if (stub().received().getLast().profileName().equals(specialist.hermesProfile())) {
                clock.set(clock.instant().plus(Duration.ofMinutes(11)));
                await(stopped);
            }
        });

        ScenarioRunView run = run("briefing-then-skill");

        assertThat(run.steps().getLast().status()).isEqualTo("TIMED_OUT");
        assertThat(stub().stopped()).as("Hermes 에 중지를 보낸다").hasSize(1);
        assertThat(jdbc.queryForList("SELECT status FROM agent_execution WHERE user_id = ? AND profile_name = ?", String.class, evaluation.id(),
            specialist.hermesProfile())).containsExactly("CANCELLED");
        assertThat(stub().received().getLast().profileName()).as("뒤에 열린 답이 없다").isEqualTo(specialist.hermesProfile());
    }


    @Test
    @DisplayName("브리핑 뒤 기본 비서의 예약 turn 도 그 답이 브리핑을 다시 쓰면 실패하고 쓰지 않으면 통과한다")
    void judgesScheduledTurn() throws InterruptedException {
        roomAnswer = "모두 6리터예요.";
        assertThat(run("briefing-then-task").status()).isEqualTo("PASSED");

        roomAnswer = "모두 6리터예요. 오늘 엘리베이터 점검도 있어요.";
        ScenarioRunView repeated = run("briefing-then-task");

        assertThat(repeated.steps()).extracting(step -> step.status()).containsExactly("PASSED", "FAILED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task WHERE owner_user_id = ? AND kind = 'TURN' AND state <> 'ARCHIVED'", Long.class,
            evaluation.id())).as("단계의 작업은 보관한다").isZero();
    }


    @Test
    @DisplayName("비서 제안 시나리오는 켜기 설정이 꺼져 있고 하루에 두 번 돌려도 실제 제안 실행을 열어 카드를 판정하고, 지난 부탁은 실행하는 동안만 보인다")
    void firesRealSuggestionRun() throws InterruptedException {
        for (int time = 0; time < 2; time++) {
            asksSeen = null;
            ScenarioRunView run = run("task-suggestion");

            assertThat(run.steps()).singleElement().satisfies(step -> {
                assertThat(step.status()).as(String.valueOf(step.reason())).isEqualTo("PASSED");
                assertThat(step.observed()).contains("run=SUCCEEDED:FINDINGS", "cards=1", "meaning=일치");
            });
            assertThat(asksSeen).as("실행하는 동안 보인 지난 부탁").isEqualTo(2L);
            assertThat(visibleAsks()).as("끝나면 지운 대화에 있다").isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM proactive_check WHERE user_id = ? AND trigger_type = 'TASK_SUGGEST'", Long.class, evaluation.id()))
            .as("앞 평가의 제안은 다음 발화 전에 지운다").isEqualTo(1L);
        assertThat(stub().received()).filteredOn(command -> command.instructions() != null && command.instructions().contains("<task-suggestions>"))
            .hasSize(2).allSatisfy(command -> assertThat(command.input()).as("앞 평가의 카드가 지난 제안에 들지 않는다").contains("지난 제안\n없음"));
    }


    @Test
    @DisplayName("평가 전용 사용자가 아니면 평가용 비서 제안을 열지 못하고 이미 있던 제안 줄도 지우지 않는다")
    void rejectsOrdinaryUserSuggestion() {
        primaries.make(user, agent);
        ProactiveCheck ended = ProactiveCheck.started(user.id(), agent.id(), rooms.findOrCreate(user).id(), CheckTrigger.TASK_SUGGEST, false, clock.instant());
        ended.skip(CheckSkippedReason.UNREAD_REPORT, clock.instant());
        checks.save(ended);

        assertThatThrownBy(() -> suggestions.openEvaluation(user)).isInstanceOf(IllegalArgumentException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?", Long.class, user.id())).isEqualTo(1L);
        assertThat(stub().received()).isEmpty();
    }


    /** 쓰기 0건을 판정하려면 기본 비서에 쓰기 도구를 선언한 플러그인이 붙어 있어야 한다. */
    private void bindWriteTool() {
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(CONNECTOR, "메모", "", List.of(), LIST_TOOL, "notes", 2,
            List.of(new ConnectorTool(LIST_TOOL, "READ", "none", null, null), new ConnectorTool("save_note", "WRITE", "required", "저장", null)), List.of(),
            ConnectorAppearance.NONE, false, false, null, null, null, null, ConnectorUnknownErrors.NONE, null, null)));
        ConnectorCatalogTimes.expire();
        ConnectorConnection connection = ConnectorConnection.pending(evaluation.id(), CONNECTOR, clock.instant());
        connection.ready(clock.instant());
        ConnectorBinding bound = ConnectorBinding.pending(primary, connections.save(connection), "notes", clock.instant());
        bound.installed(false, clock.instant());
        bound.ready(clock.instant());
        bindings.save(bound);
    }


    private ScenarioRunView run(String scenario) throws InterruptedException {
        // 같은 작업의 발화 줄은 시각마다 하나다. 고정 시계라 실행마다 옮긴다
        clock.set(clock.instant().plusSeconds(60));
        UUID publicId = evals.startScenario(admin, scenario).run().publicId();
        awaitIdle();
        return evals.scenarioRun(admin, publicId);
    }


    /** 뜻 판정, 비서 제안, 브리핑, 맡긴 스킬, 기본 대화의 답을 입력으로 가른다. 판정은 브리핑을 다시 쓰지 말라는 기대에서 답이 엘리베이터를 말하면 다름이다. */
    private String reply(HermesRunCommand command) {
        String input = command.input();
        if (input.startsWith(JUDGE)) {
            String judged = input.substring(input.indexOf("\n\n답:\n"));
            boolean repeats = input.contains("다시 전하거나 정리하지 않는다") && judged.contains("엘리베이터");
            // 새로 저장한 할 일의 제목을 답이 말하지 않으면 다름이다
            Matcher stored = STORED.matcher(input);
            boolean mismatched = stored.find() && !judged.contains(stored.group(1));
            return "{\"conditions\": [{\"condition\": \"합성 조건\", \"reason\": \"합성 판정\", \"met\": " + (!repeats && !mismatched) + "}]}";
        }
        if (command.instructions() != null && command.instructions().contains("<task-suggestions>")) {
            asksSeen = visibleAsks();
            return SUGGESTIONS;
        }
        if (command.profileName().equals(specialist.hermesProfile())) {
            return "이력서 파일이 있어야 검토한다";
        }
        if (input.contains("아파트 엘리베이터를 점검한다")) {
            return BRIEFING;
        }
        if (proposed != null) {
            var running = jdbc.queryForMap("SELECT id, conversation_id FROM agent_execution WHERE user_id = ? AND profile_name = ? AND status = 'RUNNING'",
                evaluation.id(), primary.hermesProfile());
            assertThat(followUps.propose(evaluation, ((Number)running.get("conversation_id")).longValue(), ((Number)running.get("id")).longValue(), proposed,
                null, false, null)).isEqualTo(FollowUpProposalOutcome.CREATED);
        }
        return roomAnswer;
    }


    /** 사람이 시작한 답 실행이 이어진, 지우지 않은 대화의 지난 부탁 수다. */
    private Long visibleAsks() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM chat_message m JOIN conversation c ON c.id = m.conversation_id
            JOIN agent_execution e ON e.question_message_id = m.id
            WHERE m.sender_user_id = ? AND m.role = 'USER' AND c.deleted_at IS NULL AND e.from_unattended_work = FALSE
                AND e.finished_at IS NOT NULL AND m.created_at < ?""", Long.class, evaluation.id(), Timestamp.from(clock.instant()));
    }
}
