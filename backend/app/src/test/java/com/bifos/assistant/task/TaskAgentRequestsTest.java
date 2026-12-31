package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskChangeReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskListReply;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolFailure;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolItem;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolResult;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolStatus;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskWriteTarget;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.task.application.TaskAgentRequests;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 에이전트의 예약 작업 도구가 요청자의 작업을 만들고 고치고 멈추고, 지우기는 승인 카드 뒤에서만 하는지 실제 DB 로 본다(스펙
 * service-concepts REQ7-REQ10, REQ17, REQ18). 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR2 예약 작업 도구」 다.
 */
@BackendIntegrationTest
class TaskAgentRequestsTest {

    /** 2026-11-20 서울 9시다. */
    private static final Instant NOW = Instant.parse("2026-11-20T00:00:00Z");

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TestClock clock;

    @Autowired
    TaskAgentRequests requests;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        clean();
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("대화에서 만든 작업은 기본 비서로 돌고 모델 단계가 비며 대화를 적지 않는다. 결과는 기본 대화에 남는다")
    void createsWithConversationDefaults() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        Conversation conversation = conversationOf(owner, agent);
        AgentExecution origin = rootOf(owner, agent, conversation);

        TaskToolResult result = requests.create(owner, origin.id(), input("아침 날씨", "0 7 * * *", null), false);

        assertThat(result).isNotInstanceOf(TaskToolFailure.class);
        assertThat(result.status()).isEqualTo(TaskToolStatus.CREATED);
        TaskToolItem summary = ((TaskChangeReply)result).task();
        Task task = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED).getFirst();
        assertThat(task.agentId()).isEqualTo(agent.id());
        assertThat(task.modelTier()).isNull();
        assertThat(task.conversationMode()).isEqualTo(ConversationMode.NEW_PER_RUN);
        assertThat(task.conversationId()).isNull();
        assertThat(task.notifyPolicy()).isEqualTo(NotifyPolicy.ALWAYS);
        assertThat(summary.link()).isEqualTo("/tasks/" + task.publicId());
        assertThat(summary.nextRun()).isEqualTo("2026-11-21 07:00 (Asia/Seoul)");
    }


    @Test
    @DisplayName("대화에서 부탁한 내일 9시 작업의 발화 시각은 서비스 시간대의 9시다")
    void createsOnceAtNineTomorrowInServiceTime() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));

        TaskToolResult result = requests.create(owner, origin.id(), new TaskToolInput("내일 알려줘", "확인한다", null, "2026-11-21T09:00", null, null), false);

        assertThat(result).isNotInstanceOf(TaskToolFailure.class);
        Task task = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED).getFirst();
        assertThat(task.fireAt()).isEqualTo(Instant.parse("2026-11-21T00:00:00Z"));
    }


    @Test
    @DisplayName("맡긴 실행이 만든 작업은 기본 비서로 돌고 매번 새 대화다")
    void delegatedRunCreatesPerRunTask() {
        CurrentUser owner = member();
        Agent parentAgent = agentOf(owner);
        Agent childAgent = agentOf(owner);
        Conversation conversation = conversationOf(owner, parentAgent);
        AgentExecution root = rootOf(owner, parentAgent, conversation);
        AgentExecution child = executions.save(execution(owner, childAgent, conversation).parentExecutionId(root.id()).build());

        TaskToolResult result = requests.create(owner, child.id(), input("주간 정리", "0 9 * * 1", null), false);

        assertThat(result).isNotInstanceOf(TaskToolFailure.class);
        Task task = only(owner);
        // 작업은 늘 기본 비서로 돈다(스펙 assistant-hub REQ7). 처음 만든 에이전트가 이 사용자의 기본 비서다.
        assertThat(task.agentId()).isEqualTo(parentAgent.id());
        assertThat(task.conversationMode()).isEqualTo(ConversationMode.NEW_PER_RUN);
        assertThat(task.conversationId()).isNull();
    }


    @Test
    @DisplayName("하루 발화 한도를 넘는 주기와 틀린 시각은 만들지 않고 까닭을 돌려준다")
    void refusesTooFrequentAndInvalidSchedules() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));

        TaskToolResult frequent = requests.create(owner, origin.id(), input("촘촘한 감시", "*/15 * * * *", null), false);
        TaskToolResult invalid = requests.create(owner, origin.id(), input("틀린 시각", "*/5 * * * *", null), false);
        TaskToolResult past = requests.create(owner, origin.id(), new TaskToolInput("지난 시각", "확인한다", null, "2026-11-19T07:00", null, null), false);

        assertThat(frequent).isInstanceOf(TaskToolFailure.class);
        assertThat(frequent.status()).isEqualTo(TaskToolStatus.DAILY_LIMIT);
        assertThat(invalid.status()).isEqualTo(TaskToolStatus.INVALID_SCHEDULE);
        assertThat(past.status()).isEqualTo(TaskToolStatus.INVALID_SCHEDULE);
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(owner.id(), TaskKind.TURN, TaskState.ARCHIVED)).isZero();
    }


    @Test
    @DisplayName("고치기는 받은 칸만 바꾸고 모델 단계, 시간대, 대화 방식은 그대로다")
    void updatesOnlyGivenFields() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        requests.create(owner, origin.id(), input("아침 날씨", "0 7 * * *", null), false);
        Task created = only(owner);
        created.chooseModelTier(ModelTier.PRO);
        tasks.save(created);

        TaskToolResult result = requests.update(owner, null, "아침 날씨", new TaskToolInput(null, null, "30 6 * * *", null, "never", null), false, false);

        assertThat(result).isNotInstanceOf(TaskToolFailure.class);
        Task updated = only(owner);
        assertThat(updated.cronExpr()).isEqualTo("30 6 * * *");
        assertThat(updated.notifyPolicy()).isEqualTo(NotifyPolicy.NEVER);
        assertThat(updated.title()).isEqualTo("아침 날씨");
        assertThat(updated.instruction()).isEqualTo("아침 날씨 를 확인해 알린다");
        assertThat(updated.modelTier()).isEqualTo(ModelTier.PRO);
        assertThat(updated.agentId()).isEqualTo(agent.id());
        assertThat(updated.conversationMode()).isEqualTo(ConversationMode.NEW_PER_RUN);
    }


    @Test
    @DisplayName("이름이 같은 작업이 둘이면 후보만 돌려주고 바꾸지 않으며, 번호로 고르면 멈추고 다시 켠다")
    void ambiguousNamesReturnCandidates() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        requests.create(owner, origin.id(), input("뉴스", "0 7 * * *", null), false);
        requests.create(owner, origin.id(), input("뉴스", "0 19 * * *", null), false);

        TaskToolResult ambiguous = requests.setPaused(owner, "뉴스", true, false);

        assertThat(ambiguous).isInstanceOf(TaskToolFailure.class);
        assertThat(ambiguous.status()).isEqualTo(TaskToolStatus.AMBIGUOUS);
        assertThat(((TaskToolFailure)ambiguous).candidates()).hasSize(2);
        assertThat(tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED))
            .allSatisfy(task -> assertThat(task.state()).isEqualTo(TaskState.ACTIVE));

        UUID first = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED)
            .getFirst().publicId();
        assertThat(requests.setPaused(owner, first.toString(), true, false).status()).isEqualTo(TaskToolStatus.PAUSED);
        assertThat(stateOf(owner, first)).isEqualTo(TaskState.PAUSED);
        assertThat(requests.setPaused(owner, first.toString(), false, false).status()).isEqualTo(TaskToolStatus.ACTIVE);
        assertThat(stateOf(owner, first)).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("사람이 없는 실행은 멈춘 작업을 켜지 못하고 사용자에게 알릴 말을 받는다. 켜진 작업에는 그대로 답하고 멈추기는 되며, 사용자의 대화에서는 다시 켠다")
    void unattendedRunCannotResumePausedTask() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        requests.create(owner, origin.id(), input("아침 메일 정리", "0 7 * * *", null), false);
        UUID task = only(owner).publicId();
        Instant next = only(owner).nextFireAt();

        assertThat(requests.setPaused(owner, "아침 메일 정리", false, true).status()).as("이미 켜져 있다").isEqualTo(TaskToolStatus.ACTIVE);
        assertThat(requests.setPaused(owner, "아침 메일 정리", true, true).status()).as("멈추기").isEqualTo(TaskToolStatus.PAUSED);

        clock.set(NOW.plus(Duration.ofDays(2)));
        TaskToolResult refused = requests.setPaused(owner, task.toString(), false, true);

        assertThat(refused).isInstanceOf(TaskToolFailure.class);
        assertThat(refused.status()).isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(((TaskToolFailure)refused).message()).contains("켜지 않았다", "사용자에게", "멈춰 있고", "새 메시지로 켜 달라고");
        assertThat(stateOf(owner, task)).isEqualTo(TaskState.PAUSED);
        assertThat(only(owner).nextFireAt()).as("다음 시각도 그대로다").isEqualTo(next);

        assertThat(requests.setPaused(owner, task.toString(), false, false).status()).isEqualTo(TaskToolStatus.ACTIVE);
        assertThat(stateOf(owner, task)).isEqualTo(TaskState.ACTIVE);
        assertThat(only(owner).nextFireAt()).isAfter(clock.instant());
    }


    @Test
    @DisplayName("다른 사용자의 작업 번호는 없는 작업과 같고, 매일 깨우기는 목록에 없다")
    void othersTasksAndChecksAreInvisible() {
        CurrentUser owner = member();
        CurrentUser other = member();
        Agent agent = agentOf(owner);
        Agent otherAgent = agentOf(other);
        requests.create(other, rootOf(other, otherAgent, conversationOf(other, otherAgent)).id(), input("남의 작업", "0 7 * * *", null), false);
        UUID othersTask = only(other).publicId();
        Task check = Task.check(owner.id(), agent.id(), "매일 깨우기");
        check.reschedule(TriggerType.CRON, "0 8 * * *", null, null);
        check.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(check);

        TaskToolResult paused = requests.setPaused(owner, othersTask.toString(), true, false);
        TaskToolResult listed = requests.list(owner);

        assertThat(paused.status()).isEqualTo(TaskToolStatus.NOT_FOUND);
        assertThat(only(other).state()).isEqualTo(TaskState.ACTIVE);
        assertThat(((TaskListReply)listed).tasks()).isEmpty();
    }


    @Test
    @DisplayName("지우기는 승인 카드 없이 바로 지우고 지운 작업의 요약을 돌려주며, 다시 지우면 없는 작업이다")
    void deletesWithoutApproval() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        Conversation conversation = conversationOf(owner, agent);
        AgentExecution origin = rootOf(owner, agent, conversation);
        requests.create(owner, origin.id(), input("아침 날씨", "0 7 * * *", null), false);

        TaskToolResult deleted = requests.delete(owner, "아침 날씨");

        assertThat(deleted).isNotInstanceOf(TaskToolFailure.class);
        assertThat(deleted.status()).isEqualTo(TaskToolStatus.DELETED);
        assertThat(((TaskChangeReply)deleted).task().title()).contains("아침 날씨");
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(owner.id(), TaskKind.TURN, TaskState.ARCHIVED)).isZero();
        assertThat(actions.findAll()).as("승인 카드를 만들지 않는다").isEmpty();
        assertThat(requests.delete(owner, "아침 날씨").status()).isEqualTo(TaskToolStatus.NOT_FOUND);
    }


    @Test
    @DisplayName("이름이 같은 작업이 여럿이거나 남의 작업이면 지우지 않고 후보나 없음을 알린다")
    void doesNotDeleteAmbiguousOrForeignTask() {
        CurrentUser owner = member();
        CurrentUser other = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        requests.create(owner, origin.id(), input("날씨", "0 7 * * *", null), false);
        requests.create(owner, origin.id(), input("날씨", "0 21 * * *", null), false);

        TaskToolResult ambiguous = requests.delete(owner, "날씨");
        UUID first = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED).getFirst().publicId();
        TaskToolResult foreign = requests.delete(other, first.toString());

        assertThat(ambiguous.status()).isEqualTo(TaskToolStatus.AMBIGUOUS);
        assertThat(foreign.status()).isEqualTo(TaskToolStatus.NOT_FOUND);
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(owner.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(2);
    }


    @Test
    @DisplayName("요일을 고른 주기도 앞으로 7일의 하루마다 발화 수를 세고, 같은 만들기를 다시 부르면 한 번만 생긴다")
    void countsCalendarDaysAndIgnoresRepeatedCreate() {
        // 금요일 밤 23시 50분(서울)이다. 지금부터 24시간만 세면 평일 15분 주기가 빠져나간다
        clock.set(Instant.parse("2026-11-20T14:50:00Z"));
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));

        TaskToolResult weekdays = requests.create(owner, origin.id(), input("평일 감시", "*/15 * * * 1-5", null), false);
        TaskToolResult first = requests.create(owner, origin.id(), input("아침 날씨", "0 7 * * *", null), false);
        TaskToolResult again = requests.create(owner, origin.id(), input(" 아침 날씨 ", "0 7 * * *", null), false);

        assertThat(weekdays.status()).isEqualTo(TaskToolStatus.DAILY_LIMIT);
        assertThat(first.status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(again).isNotInstanceOf(TaskToolFailure.class);
        assertThat(again.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(only(owner).title()).isEqualTo("아침 날씨");
    }


    @Test
    @DisplayName("이름과 시각이 같은 작업이 있으면 준 시작 글을 저장하지 않았다고 알리고, 저장한 글과 같거나 글이 없으면 알리지 않는다")
    void tellsUnsavedStartTextOfExistingTask() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        requests.create(owner, origin.id(), withStartText("처음 글"), false);

        TaskToolResult other = requests.create(owner, origin.id(), withStartText("다른 글"), false);
        TaskToolResult same = requests.create(owner, origin.id(), withStartText("처음 글"), false);
        TaskToolResult none = requests.create(owner, origin.id(), withStartText(null), false);

        assertThat(other).isNotInstanceOf(TaskToolFailure.class);
        assertThat(other.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(((TaskChangeReply)other).message()).asString().contains("start_text 는 저장하지 않았다", "task_update");
        assertThat(same.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(((TaskChangeReply)same).message()).isNull();
        assertThat(none.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(((TaskChangeReply)none).message()).isNull();
        assertThat(only(owner).startText()).isEqualTo("처음 글");
    }


    @Test
    @DisplayName("쓸 곳은 작업에 저장해 돌려주고, 바꾸려면 읽은 지문이 있어야 하며, 주지 않은 고치기는 그대로 둔다. 이미 있는 작업과 지켜보기에는 저장하지 않았다고 알린다")
    void keepsWriteTarget() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));
        TaskWriteTarget first = new TaskWriteTarget("sheet-made-up-1", "기록", "가상 장부");
        TaskWriteTarget second = new TaskWriteTarget("sheet-made-up-2", "기록", "다른 장부");

        TaskToolResult created = requests.create(owner, origin.id(), aimed("장부 적기", "0 7 * * *", null, first), false);
        assertThat(((TaskChangeReply)created).task().writeTarget()).as("이름과 탭은 바깥에서 온 글로 감싸고 번호는 그대로 준다")
            .isEqualTo(new TaskWriteTarget("sheet-made-up-1", ExternalData.wrap("기록"), ExternalData.wrap("가상 장부")));
        TaskToolResult again = requests.create(owner, origin.id(), aimed("장부 적기", "0 7 * * *", null, second), false);
        assertThat(((TaskChangeReply)again).message()).contains("write_target 은 저장하지 않았다");

        String id = only(owner).publicId().toString();
        String hash = only(owner).contentHash();
        assertThat(requests.update(owner, origin.id(), id, aimed(null, null, null, second), false, false)).isInstanceOf(TaskToolFailure.class);
        assertThat(only(owner).writeTarget().id()).isEqualTo("sheet-made-up-1");
        requests.update(owner, origin.id(), id, new TaskToolInput("장부 쓰기", null, null, null, null, null), false, false);
        assertThat(only(owner).writeTarget().id()).isEqualTo("sheet-made-up-1");
        assertThat(requests.update(owner, origin.id(), id, aimed(null, null, hash, second), false, false)).as("이름이 바뀌어 지문이 낡았다")
            .isInstanceOf(TaskToolFailure.class);
        requests.update(owner, origin.id(), id, aimed(null, null, only(owner).contentHash(), second), false, false);
        assertThat(only(owner).writeTarget().id()).isEqualTo("sheet-made-up-2");
        assertThat(only(owner).contentHash()).isNotEqualTo(hash);

        TaskWriteTarget hidden = new TaskWriteTarget("sheet-made-up-3", "기록", "장부\u200B");
        assertThat(requests.update(owner, origin.id(), id, aimed(null, null, only(owner).contentHash(), hidden), false, false))
            .isInstanceOf(TaskToolFailure.class);
        assertThat(only(owner).writeTarget().id()).isEqualTo("sheet-made-up-2");
    }


    @Test
    @DisplayName("기간을 말한 만들기는 종료일을 저장하고, 고칠 때 말하지 않으면 그대로 두고, 새 날이면 바꾸고, 빈 글이면 지운다")
    void keepsChangesAndClearsEndDate() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));

        TaskToolItem created = ((TaskChangeReply)requests.create(owner, origin.id(), until("0 9 * * *", "2027-01-10"), false)).task();
        assertThat(created.endDate()).isEqualTo("2027-01-10");
        assertThat(created.ended()).isNull();

        requests.update(owner, origin.id(), "약 먹기", changes(null, "0 10 * * *", null), false, false);
        assertThat(only(owner).endDate()).as("시각만 바꿨다").hasToString("2027-01-10");
        requests.update(owner, origin.id(), "약 먹기", changes("약 챙기기", null, null), false, false);
        assertThat(only(owner).endDate()).as("이름만 바꿨다").hasToString("2027-01-10");
        requests.update(owner, origin.id(), "약 챙기기", changes(null, null, "2027-01-20"), false, false);
        assertThat(only(owner).endDate()).hasToString("2027-01-20");
        assertThat(only(owner).cronExpr()).isEqualTo("0 10 * * *");
        requests.update(owner, origin.id(), "약 챙기기", changes(null, null, ""), false, false);
        assertThat(only(owner).endDate()).isNull();
    }


    @Test
    @DisplayName("사람이 없는 일에서 나온 실행은 쓸 곳을 만들지도 바꾸지도 못하고, 앞서 정한 번호와 근거가 그대로다")
    void unattendedRunCannotSetWriteTarget() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        Conversation conversation = conversationOf(owner, agent);
        AgentExecution origin = rootOf(owner, agent, conversation);
        AgentExecution unattended = executions.save(execution(owner, agent, conversation).fromUnattendedWork(true).build());
        TaskWriteTarget first = new TaskWriteTarget("sheet-made-up-1", "기록", "가상 장부");
        TaskWriteTarget second = new TaskWriteTarget("sheet-made-up-2", "기록", "가상 장부");

        assertThat(requests.create(owner, unattended.id(), aimed("장부 적기", "0 7 * * *", null, first), false).status()).isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEmpty();

        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "가상 장부에 매일 한 줄 적어 줘", NOW.minusSeconds(30)));
        requests.create(owner, origin.id(), aimed("장부 적기", "0 7 * * *", null, first), false);
        Task before = only(owner);
        assertThat(before.requestMessageIds()).isNotEmpty();

        String id = before.publicId().toString();
        assertThat(requests.update(owner, unattended.id(), id, aimed(null, null, before.contentHash(), second), false, false).status())
            .as("부르는 쪽이 표시를 빠뜨려도 실행 줄로 막는다").isEqualTo(TaskToolStatus.USER_ONLY);
        assertThat(requests.update(owner, origin.id(), id, aimed(null, null, before.contentHash(), second), true, false).status())
            .isEqualTo(TaskToolStatus.USER_ONLY);

        Task after = only(owner);
        assertThat(after.writeTarget()).isEqualTo(before.writeTarget());
        assertThat(after.writeTarget().id()).isEqualTo("sheet-made-up-1");
        assertThat(after.requestMessageIds()).isEqualTo(before.requestMessageIds());
        assertThat(after.contentHash()).isEqualTo(before.contentHash());
    }


    private static TaskToolInput aimed(String title, String cron, String baseHash, TaskWriteTarget target) {
        return new TaskToolInput(title, title == null ? null : "장부에 한 줄 적는다", cron, null, null, null, false, List.of(), List.of(), baseHash, null, target);
    }


    @Test
    @DisplayName("지난 종료일과 없는 날은 만들지 않고 까닭을 주며, 이름과 시각이 같고 종료일만 다른 만들기는 종료일을 바꾸지 않았다고 알린다")
    void explainsRefusedAndUnsavedEndDate() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        AgentExecution origin = rootOf(owner, agent, conversationOf(owner, agent));

        TaskToolResult past = requests.create(owner, origin.id(), until("0 9 * * *", "2026-11-19"), false);
        TaskToolResult impossible = requests.create(owner, origin.id(), until("0 9 * * *", "2027-02-30"), false);
        assertThat(past.status()).isEqualTo(TaskToolStatus.INVALID_SCHEDULE);
        assertThat(((TaskToolFailure)past).message()).contains("이미 지난 날");
        assertThat(impossible.status()).isEqualTo(TaskToolStatus.INVALID_SCHEDULE);

        requests.create(owner, origin.id(), until("0 9 * * *", null), false);
        TaskToolResult other = requests.create(owner, origin.id(), until("0 9 * * *", "2027-01-10"), false);
        TaskToolResult same = requests.create(owner, origin.id(), until("0 9 * * *", null), false);
        assertThat(other.status()).isEqualTo(TaskToolStatus.EXISTS);
        assertThat(((TaskChangeReply)other).message()).contains("종료일", "end_date", "task_update");
        assertThat(((TaskChangeReply)same).message()).isNull();
        assertThat(only(owner).endDate()).isNull();
    }


    @Test
    @DisplayName("평가 실행이 만든 예약 작업과 지켜보기에는 평가 표시가 붙어 하루 한도에 들지 않고, 보통 대화와 옛 실행이 만든 작업에는 붙지 않는다")
    void marksTasksMadeByEvaluation() {
        CurrentUser owner = member();
        Agent agent = agentOf(owner);
        Conversation conversation = conversationOf(owner, agent);
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "값이 내리면 알려 줘", NOW));
        AgentExecution evaluated = executions.save(execution(owner, agent, conversation).quotaScope(QuotaScope.EVALUATION).build());
        AgentExecution shared = executions.save(execution(owner, agent, conversation).quotaScope(QuotaScope.SHARED).build());
        AgentExecution old = rootOf(owner, agent, conversation);

        requests.create(owner, evaluated.id(), input("평가 작업", "0 7 * * *", null), false);
        TaskToolResult watch = requests.create(owner, evaluated.id(), new TaskToolInput("평가 지켜보기", "값을 본다", "0 9 * * *", null, null, null, true,
            List.of("값이 내리면 알려 줘"), List.of(), null, null), false);
        requests.create(owner, shared.id(), input("보통 작업", "0 7 * * *", null), false);
        requests.create(owner, old.id(), input("구분을 적기 전 실행의 작업", "0 7 * * *", null), false);

        assertThat(watch.status()).isEqualTo(TaskToolStatus.CREATED);
        assertThat(tasks.findByOwnerUserIdAndKindInAndStateNotOrderByIdDesc(owner.id(), TaskKind.USER_KINDS, TaskState.ARCHIVED))
            .filteredOn(Task::evaluation)
            .extracting(Task::title)
            .containsExactlyInAnyOrder("평가 작업", "평가 지켜보기");
    }


    private static TaskToolInput until(String cron, String endDate) {
        return new TaskToolInput("약 먹기", "약 먹을 때라고 알린다", cron, null, null, null, false, List.of(), List.of(), null, endDate);
    }


    private static TaskToolInput changes(String title, String cron, String endDate) {
        return new TaskToolInput(title, null, cron, null, null, null, false, List.of(), List.of(), null, endDate);
    }


    private static TaskToolInput withStartText(String startText) {
        return new TaskToolInput("주간 알림", "할 일을 남긴다", "0 9 * * 1", null, null, startText);
    }


    private static TaskToolInput input(String title, String cron, String notify) {
        return new TaskToolInput(title, title + " 를 확인해 알린다", cron, null, notify, null);
    }


    private TaskState stateOf(CurrentUser owner, UUID taskId) {
        return tasks.findByPublicIdAndOwnerUserIdAndKind(taskId, owner.id(), TaskKind.TURN).orElseThrow().state();
    }


    private Task only(CurrentUser owner) {
        List<Task> found = tasks.findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(owner.id(), TaskKind.TURN, TaskState.ARCHIVED);
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private CurrentUser member() {
        String email = "task-agent-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser owner) {
        String code = "ta-" + UUID.randomUUID().toString().substring(0, 8);
        return primaries.ensure(owner, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, owner.id())));
    }


    private Conversation conversationOf(CurrentUser owner, Agent agent) {
        return conversations.save(Conversation.startedBy(owner.id(), "대화", agent.id(), NOW));
    }


    private AgentExecution rootOf(CurrentUser owner, Agent agent, Conversation conversation) {
        return executions.save(execution(owner, agent, conversation).build());
    }


    private static AgentExecution.Builder execution(CurrentUser owner, Agent agent, Conversation conversation) {
        return AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .model("example-model")
            .status(ExecutionStatus.SUCCEEDED)
            .timing(NOW, NOW);
    }


    private void clean() {
        actions.deleteAll();
        runs.deleteAll();
        tasks.deleteAll();
    }
}
