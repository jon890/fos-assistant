package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.orchestration.application.AgentDelegationService;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.orchestration.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.List;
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

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    DelegatedAsks asks;

    @Autowired
    SubtaskTexts texts;

    @Autowired
    MemoryService memoryService;

    @Autowired
    AgentMemoryCollectionRepository grants;

    private final CountDownLatch finish = new CountDownLatch(1);


    @BeforeEach
    void rememberAllergy() {
        grants.save(AgentMemoryCollection.of(worker.id(), "health"));
        memoryService.create(dad, MemoryScope.USER, "둘째 알레르기", ALLERGY, "health", MemoryRetrieval.SEARCH);
    }


    @AfterEach
    void finishRuns() {
        finish.countDown();
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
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
        assertThat(asks.ask(dad.id(), asking.id(), question())).isEqualTo(AskOutcome.OPENED);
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


    private static void assertRelatedBeforeTask(String input) {
        assertThat(input).startsWith(RELATED).containsSubsequence(ALLERGY, TASK);
    }


    private List<HermesRunCommand> sentTask() {
        return stub().received().stream()
            .filter(command -> command.input().contains(TASK) && !command.input().contains(RESULT_ANSWER)).toList();
    }


    private AgentExecution delegate(AgentExecution origin) {
        DelegationKey key = DelegationKey.of(origin.profileName(), origin.hermesSessionId(), origin.hermesSessionId(), UUID.randomUUID().toString());
        var delegated = delegations.delegate(dad, origin, key, worker.code(), TASK);
        assertThat(delegated.accepted()).as("위임 결과: %s", delegated).isTrue();
        return executions.findById(delegated.executionId()).orElseThrow();
    }


    private static AskContent question() {
        return AskContent.of(List.of(new AskContent.Question("날짜", "토요일과 일요일 중 언제인가요?", "날짜를 정해야 자리를 볼 수 있어요", false, List.of(), null)));
    }
}
