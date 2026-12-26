package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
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
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 하루 정리는 예매와 딸린 기록을 묶은 문서를 보고, 먼저 살펴보기는 보지 않는지 본다(docs/features/proactive/linked-change/design.md 의 「사람이 없는 실행」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class LinkedRecordCheckTest extends ProactiveTestSupport {

    private static final String LINKED = "딸린 기록: 영화 별빛 항해";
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
    @DisplayName("묶음 하나만 있는 사용자도 하루 정리가 열리고, 지시문에 묶음의 제목과 다루는 규칙, 바깥 서비스에 쓰지 않는다는 말이 있다")
    void organizeOpensForLinkedRecordAlone() throws Exception {
        linked();

        organize();

        assertThat(organizeChecks()).hasSize(1);
        assertThat(received().getLast().instructions()).contains(LINKED, "합치거나 고칠 수 없고, 그 예매나 구매가 더 바뀔 일이 없을 때만 보관한다", "바깥 서비스에는 쓰지 않는다");
    }


    @Test
    @DisplayName("살펴보기는 묶음을 보지 않고, 묶음만 바뀌었으면 기억이 지난번과 같다고 알린다")
    void checkIgnoresLinkedRecord() throws Exception {
        Memory linked = linked();
        memoryService.createDocument(user, "core", "ledger", OTHER, "장부는 책상 위 파일이다");
        startManual(user, agent, nothingNewOutput());
        assertThat(received().getLast().instructions()).contains(OTHER).doesNotContain(LINKED);

        memoryService.reviseDocument(user, linked.id(), "영화 17시 15분", linked.revision());
        startManual(user, agent, nothingNewOutput());

        assertThat(received().getLast().input()).contains("- Memory 문맥이 지난 살펴보기와 같은지: 같음").doesNotContain(LINKED);
    }


    private Memory linked() {
        return memoryService.createDocument(user, "core", "linked-record-movie", LINKED, "영화 15시, 지출 19,000원");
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
