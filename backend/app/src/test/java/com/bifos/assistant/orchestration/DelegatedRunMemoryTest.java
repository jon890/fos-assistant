package com.bifos.assistant.orchestration;

import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegationBrief;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyBoolean;

import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 맡긴 글에 서버가 붙인 안내가 관련 기억을 고르는 질문과 저장하는 지시에 섞이지 않는지 본다(docs/features/agent/multi-task-card/design.md 의 「필요 없는 연결 카드」). */
@BackendIntegrationTest
class DelegatedRunMemoryTest extends SubtaskTestSupport {

    private static final String TASK = "이번 주말 가족 저녁 식당을 골라 줘";
    private static final String ALLERGY = "가족 저녁 식당을 고를 때 둘째의 땅콩 알레르기를 확인한다";
    private static final String RELATED = "[질문과 관련된 기억]";
    private static final String CONNECTION_NOTE = "부르지 않으면 사용자가 연결할 때까지 일이 멈춘다";
    private static final String REPORT_NOTE = "일을 시작하기 전에 내 스킬 목록에서";
    private static final String HANDOVER = SentTextHandover.ofFile("/workspace/attachments/보낸 글.txt").prefix();
    private static final String SKILL_INPUT = new SkillCommand("pick-place", TASK).hermesInput();

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    WorkDelegations works;

    @Autowired
    SkillDelegations skills;

    @Autowired
    WorkViews views;

    @Autowired
    SkillService skillService;

    @Autowired
    SubtaskTexts texts;

    @Autowired
    MemoryService memoryService;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    TextCipher cipher;

    private static final String GUIDE = "합성 브리프 안내";

    private final CountDownLatch finish = new CountDownLatch(1);


    @BeforeEach
    void rememberAllergy() {
        memoryService.create(dad, MemoryScope.USER, "둘째 알레르기", ALLERGY, "health", MemoryRetrieval.SEARCH);
    }


    @AfterEach
    void finishRuns() {
        finish.countDown();
    }


    @Test
    @DisplayName("맡긴 실행과 다시 맡긴 실행은 연결 안내가 붙어도 짧은 일과 관련된 기억을 받는다")
    void delegatedRunsKeepRelatedMemory() {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finish));
        AgentExecution child = delegate(origin);
        delegate(child);

        List<HermesRunCommand> sent = sentTask();
        assertThat(sent).hasSize(2).allSatisfy(command -> {
            assertRelatedBeforeTask(command.input());
            assertThat(command.input()).containsOnlyOnce(CONNECTION_NOTE);
        });
    }


    @Test
    @DisplayName("대화에서 만든 하위 작업은 보고 안내가 붙어도 짧은 일과 관련된 기억을 받는다")
    void subtaskKeepsRelatedMemory() {
        create(originTurn(), new NewSubtask("식당 고르기", worker.id(), TASK, List.of(), List.of()));

        eventually(() -> !sentTask().isEmpty(), "하위 작업이 제출된다");
        assertRelatedBeforeTask(sentTask().getFirst().input());
        assertThat(sentTask().getFirst().input()).containsOnlyOnce(REPORT_NOTE);
    }


    @Test
    @DisplayName("질문을 올려 일이 된 실행이 실패해 다시 하면 원래 맡긴 글만 지시로 쓰고 연결 안내를 겹쳐 붙이지 않는다")
    void promotedWorkRetriesWithOriginalTask() {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finish));
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains(CONNECTION_NOTE) ? "failed" : "completed", "고른 식당"));
        AgentExecution asking = delegate(origin);
        assertThat(askOpening.ask(dad.id(), asking.id(), question())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(texts.task(work)).isEqualTo(TASK);

        finish.countDown();

        eventually(() -> sentTask().size() == 2, "실패한 일을 한 번 더 한다");
        String retried = sentTask().getLast().input();
        assertRelatedBeforeTask(retried);
        assertThat(retried).containsOnlyOnce(REPORT_NOTE).doesNotContain(CONNECTION_NOTE);
        eventually(() -> executions.findAll().stream().noneMatch(row -> row.status().name().equals("RUNNING")), "다시 한 실행이 끝난다");
        scheduler.stopSubtask(dad.id(), work.conversationId(), work.workId(), work.id());
    }


    @Test
    @DisplayName("원문 파일을 붙여 바로 맡긴 실행은 관련 기억을 받고, 일이 되어 다시 해도 원문 안내를 받으며 일 이름에는 안내가 없다")
    void directHandoverKeepsRelatedMemoryAndNotice() {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finish));
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains(CONNECTION_NOTE) ? "failed" : "completed", "고른 식당"));
        AgentExecution asking = delegate(origin, HANDOVER + TASK);
        assertThat(askOpening.ask(dad.id(), asking.id(), question())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(texts.name(work)).endsWith(TASK).doesNotContain("원문 파일");

        finish.countDown();

        eventually(() -> sentTask().size() == 2, "실패한 일을 한 번 더 한다");
        assertThat(sentTask()).allSatisfy(command -> assertNoticeOutsideMemoryQuestion(command.input()));
        eventually(() -> executions.findAll().stream().noneMatch(row -> row.status().name().equals("RUNNING")), "다시 한 실행이 끝난다");
        scheduler.stopSubtask(dad.id(), work.conversationId(), work.workId(), work.id());
    }


    @Test
    @DisplayName("원문 파일을 붙여 여러 단계로 맡기면 단계마다, 실패해 다시 할 때도 관련 기억과 원문 안내를 함께 받는다")
    void stepsHandoverKeepsRelatedMemoryAndNotice() {
        AgentExecution origin = originTurn();
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains(TASK) && sentTask().size() == 1 ? "failed" : "completed", "고른 곳"));
        var created = works.create(dad, origin, "steps-" + UUID.randomUUID(), List.of(
            new WorkStep("1", "첫 단계", worker.code(), TASK, List.of(), List.of(), null),
            new WorkStep("2", "둘째 단계", worker.code(), TASK, List.of("1"), List.of(), null)), null, null, Map.of(worker.code(), HANDOVER));
        assertThat(created.accepted()).as("맡기기 결과: %s", created).isTrue();

        eventually(() -> sentTask().size() == 3, "첫 단계를 다시 하고 둘째 단계를 한다");
        assertThat(sentTask()).allSatisfy(command -> assertNoticeOutsideMemoryQuestion(command.input()));
    }


    @Test
    @DisplayName("예약 작업이 스킬로 맡긴 실행은 필요 없는 연결 카드를 닫으라는 안내를 받고, 스킬을 부르는 머리 글이 붙어도 관련 기억을 받는다")
    void scheduledSkillGetsConnectionNoteOutsideMemoryQuestion() {
        doReturn(new SkillList(List.of(new SkillListItem("pick-place", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && WORKER.equals(agent.code())));
        Long conversationId = originTurn().conversationId();

        Long scheduled = skills.runScheduledOn(dad, conversationId, "예약 작업을 시작했어요", worker, "pick-place", TASK, SKILL_INPUT, null, false).executionId();

        assertThat(sentTask()).singleElement().satisfies(command -> {
            assertRelatedBeforeTask(command.input());
            assertThat(command.input()).containsOnlyOnce(SKILL_INPUT).containsOnlyOnce(CONNECTION_NOTE);
        });
        // 안내대로 보고하면 부모 없는 예약 실행도 자기가 띄운 연결 카드를 닫는다
        insertAction(scheduled, conversationId, null, "CONNECTION", null, null);
        SubtaskReport report = new SubtaskReport(null, null, "연결 없이 골랐어요", List.of(), null, null, null, null);
        assertThat(views.recordReport(dad.id(), scheduled, report, true).kind()).isEqualTo(ReportOutcome.Kind.CONNECTION_CLOSED);
    }


    @Test
    @DisplayName("에이전트 이름과 스킬로 적은 예약 지시도 사용자의 지시만으로 관련 기억을 고른다")
    void scheduledSkillCommandKeepsRelatedMemory() {
        doReturn(new SkillList(List.of(new SkillListItem("pick-place", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && WORKER.equals(agent.code())));

        skills.runScheduled(dad, originTurn().conversationId(), "예약 작업을 시작했어요", "/" + worker.name() + " · pick-place " + TASK, null, false);

        assertThat(sentTask()).singleElement().satisfies(command -> {
            assertRelatedBeforeTask(command.input());
            assertThat(command.input()).containsOnlyOnce(SKILL_INPUT);
        });
    }


    @Test
    @DisplayName("선택 안내가 질문으로 일이 될 때 따로 암호화되고 실패한 일을 다시 해도 원래 검색 질문과 안내가 그대로다")
    void promotedBriefPersistsAndRetriesWithCanonicalQuery() {
        AgentExecution origin = originTurn();
        stub().beforeAwait(() -> await(finish));
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains(CONNECTION_NOTE) ? "failed" : "completed", "합성 결과"));
        DelegationGuidance guidance = new DelegationBrief(GUIDE, "외부 변경 금지", "확인 후 알림", "요약").guidance();
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, worker.code(), HANDOVER + TASK, null, TASK, guidance);
        assertThat(delegated.accepted()).isTrue();
        assertThat(askOpening.ask(dad.id(), delegated.executionId(), question())).isEqualTo(AskOutcome.OPENED);
        DelegatedSubtask work = subtasks.findAll().getFirst();
        assertThat(texts.task(work)).isEqualTo(HANDOVER + TASK);
        assertThat(texts.name(work)).endsWith(TASK).doesNotContain(GUIDE);
        assertEncryptedGuidance(work, guidance);
        finish.countDown();
        eventually(() -> sentTask().size() == 2, "실패한 일을 한 번 더 한다");
        assertThat(sentTask()).allSatisfy(command -> {
            assertNoticeOutsideMemoryQuestion(command.input());
            assertThat(command.input()).containsOnlyOnce(GUIDE);
        });
        verify(assembler, times(2)).assemble(eq(dad), eq(worker.id()), eq(TASK), anyBoolean());
        eventually(() -> executions.findAll().stream().noneMatch(row -> row.status().name().equals("RUNNING")), "다시 한 실행이 끝난다");
        scheduler.stopSubtask(dad.id(), work.conversationId(), work.workId(), work.id());
    }


    @Test
    @DisplayName("서버 기동 때 훑는 대기 줄의 암호화 안내를 다시 읽어 시작하고 실패한 뒤에도 원래 검색 질문만 쓴다")
    void savedBriefSurvivesStartupSweepAndRetry() {
        AgentExecution origin = originTurn();
        DelegationGuidance guidance = new DelegationBrief(GUIDE, "외부 변경 금지", "확인 후 알림", "요약").guidance();
        var id = creation.save(dad.id(), origin.conversationId(), origin.id(), null, "brief-saved-" + UUID.randomUUID(),
            List.of(new NewSubtask("합성 작업", worker.id(), HANDOVER + TASK, List.of(), List.of(), null, null, guidance)), null, null);
        DelegatedSubtask saved = subtasks.findByWorkIdOrderBySeqAsc(id).getFirst();
        assertThat(saved.status().name()).isEqualTo("WAITING");
        assertThat(texts.task(saved)).isEqualTo(HANDOVER + TASK);
        assertEncryptedGuidance(saved, guidance);
        stub().willAnswer(command -> result(command.sessionId(),
            command.input().contains(TASK) && sentTask().size() == 1 ? "failed" : "completed", "합성 결과"));
        scheduler.sweepOnce();
        eventually(() -> sentTask().size() == 2, "저장한 일을 시작하고 한 번 더 한다");
        assertThat(sentTask()).allSatisfy(command -> {
            assertNoticeOutsideMemoryQuestion(command.input());
            assertThat(command.input()).containsOnlyOnce(GUIDE);
        });
        verify(assembler, times(2)).assemble(eq(dad), eq(worker.id()), eq(TASK), anyBoolean());
    }


    private void assertEncryptedGuidance(DelegatedSubtask row, DelegationGuidance guidance) {
        assertThat(row.userId()).isEqualTo(dad.id());
        assertThat(row.textKeyId()).isNotNull();
        assertThat(row.delegationGuidanceText()).doesNotContain(GUIDE);
        assertThat(row.taskText()).doesNotContain(TASK, GUIDE);
        assertThat(texts.guidance(row)).isEqualTo(guidance);
        String aad = "delegated_subtask:" + row.id() + ":delegation_guidance_text:user:" + row.userId();
        assertThat(cipher.open(row.textKeyId(), -1L, aad, row.delegationGuidanceText())).isEmpty();
        assertThat(cipher.open(row.textKeyId(), row.userId(), aad + "-other", row.delegationGuidanceText())).isEmpty();
    }


    private static void assertNoticeOutsideMemoryQuestion(String input) {
        assertRelatedBeforeTask(input);
        assertThat(input).containsOnlyOnce(HANDOVER + TASK);
    }


    private static void assertRelatedBeforeTask(String input) {
        assertThat(input).startsWith(RELATED).containsSubsequence(ALLERGY, TASK);
    }


    private List<HermesRunCommand> sentTask() {
        return stub().received().stream()
            .filter(command -> command.input().contains(TASK) && !command.input().contains(RESULT_ANSWER)).toList();
    }


    private AgentExecution delegate(AgentExecution origin) {
        return delegate(origin, TASK);
    }


    private AgentExecution delegate(AgentExecution origin, String task) {
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, worker.code(), task, null);
        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        return executions.findById(delegated.executionId()).orElseThrow();
    }


    private static AskContent question() {
        return AskContent.of(List.of(new AskContent.Question("날짜", "토요일과 일요일 중 언제인가요?", "날짜를 정해야 자리를 볼 수 있어요", false, List.of(), null)));
    }
}
