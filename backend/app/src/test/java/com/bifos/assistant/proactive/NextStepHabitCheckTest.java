package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.organize.application.MemoryOrganizeRunner;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 하루 정리와 먼저 살펴보기가 이어서 할 일 습관 문서를 보지 않고, 그 문서의 변경을 새 일로 여기지 않는지 본다(docs/features/proactive/next-step-habit/design.md 의
 * 「사람이 없는 실행에서 습관 문서 빼기」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class NextStepHabitCheckTest extends ProactiveTestSupport {

    private static final String HABIT = "이어서 할 일: 장부 적기";
    private static final String OTHER = "장부를 두는 곳";

    @Autowired
    MemoryOrganizeRunner runner;

    @Autowired
    LiveProperties<MemoryOrganizeProperties> properties;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    MemoryRepository memories;

    private CurrentUser user;
    private Agent agent;


    @BeforeEach
    void prepare() {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(true));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        agent = primaries.make(user, newAgent(user));
        clean();
    }


    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("하루 정리의 지시문에는 습관 문서가 없고 다른 문서는 있다")
    void organizeDoesNotSeeHabit() throws Exception {
        habit();
        other();

        organize();

        assertThat(organizeChecks()).hasSize(1);
        assertThat(received()).isNotEmpty().allSatisfy(command -> assertThat(command.instructions() + command.input()).doesNotContain(HABIT));
        assertThat(received()).anySatisfy(command -> assertThat(command.instructions() + command.input()).contains(OTHER));
    }


    @Test
    @DisplayName("다른 문서를 모두 보관한 뒤 습관 문서만 바뀐 날에는 하루 정리를 열지 않는다")
    void habitChangeAloneDoesNotOpenOrganize() throws Exception {
        Memory habit = habit();
        Memory other = other();
        organize();
        assertThat(organizeChecks()).hasSize(1);
        archiving.archive(user, other.id());
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        organize();
        int before = organizeChecks().size();

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        memoryService.reviseDocument(user, habit.id(), "구매가 끝나면 장부에 적는다", habit.revision());
        jdbc.update("UPDATE memory SET updated_at = ? WHERE id = ?", Timestamp.from(clock.instant()), habit.id());
        organize();

        assertThat(organizeChecks()).as("습관 문서만 바뀐 날").hasSize(before);
    }


    @Test
    @DisplayName("살펴보기는 습관 문서를 보지 않고, 그 문서만 바뀌었으면 기억이 지난번과 같다고 알린다")
    void checkIgnoresHabitChange() throws Exception {
        Memory habit = habit();
        other();
        startManual(user, agent, nothingNewOutput());
        assertThat(received().getLast().instructions()).contains(OTHER).doesNotContain(HABIT);

        memoryService.reviseDocument(user, habit.id(), "구매가 끝나면 장부에 적는다", habit.revision());
        startManual(user, agent, nothingNewOutput());

        assertThat(received().getLast().input()).contains("- Memory 문맥이 지난 살펴보기와 같은지: 같음");
    }


    @Test
    @DisplayName("사용자는 화면에서 습관 문서를 보고, 보관하고, 지운다")
    void ownerStillManagesHabit() {
        Memory habit = habit();

        assertThat(memoryService.readableBy(user)).extracting(Memory::id).contains(habit.id());
        archiving.archive(user, habit.id());
        assertThat(memories.findById(habit.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        memoryService.delete(user, habit.id());
        assertThat(memories.findById(habit.id()).map(Memory::status).orElse(MemoryStatus.FORGOTTEN)).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    private Memory habit() {
        return memoryService.createDocument(user, "core", "next-step-purchase", HABIT, "구매가 끝나면 장부에 적을지 제안한다");
    }


    private Memory other() {
        return memoryService.createDocument(user, "core", "ledger", OTHER, "장부는 책상 위 파일이다");
    }


    private void organize() throws InterruptedException {
        stub().willAnswer(command -> answer("바꿀 것이 없다"));
        runner.runFor(List.of(users.findById(user.id()).orElseThrow()));
        awaitIdle();
    }


    private List<ProactiveCheck> organizeChecks() {
        return checks.findAll().stream().filter(row -> row.userId().equals(user.id()) && row.trigger() == CheckTrigger.MEMORY_ORGANIZE).toList();
    }


    private List<HermesRunCommand> received() {
        return stub().received();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
