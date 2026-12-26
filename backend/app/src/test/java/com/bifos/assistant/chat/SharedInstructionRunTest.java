package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.context.application.SharedInstructionEditor;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 관리자가 고친 공통 지침 절이 그 그룹 사용자의 다음 실행에 들고 다른 그룹 실행에는 들지 않는지 본다
 * (스펙 {@code docs/features/admin/shared-instructions/spec.md} 의 REQ2).
 */
@BackendIntegrationTest
class SharedInstructionRunTest {

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_413_000_000L);

    private static final String ADDED = "목록에 없는 서비스도 연동할 길이 있는지 함께 찾아본다.";

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    SharedInstructionEditor editor;

    @Autowired
    InstructionSets sets;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    JdbcTemplate jdbc;

    private Long groupA;
    private Long groupB;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        groupA = NEXT_GROUP.incrementAndGet();
        groupB = NEXT_GROUP.incrementAndGet();
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM group_setting WHERE group_id IN (?, ?)", groupA, groupB);
    }


    @Test
    @DisplayName("이 서비스의 기능 절에 더한 문장이 그 그룹 사용자의 실행 지침 같은 절 자리에 들고 다른 그룹 실행에는 없다")
    void savedSectionReachesOnlyThatGroupsRun() {
        CurrentUser adminA = user("shared-a@example.com", "shared-a", groupA);
        CurrentUser userB = user("shared-b@example.com", "shared-b", groupB);
        SharedInstructionSection before = editor.section(adminA, InstructionSectionKey.SERVICE_CONCEPTS);
        editor.save(adminA, InstructionSectionKey.SERVICE_CONCEPTS, before.body() + "\n" + ADDED, before.revision());

        stub().willReturnInOrder(reply(), reply());
        chat.send(adminA, null, "카카오 연동해 줘", "shared-a");
        chat.send(userB, null, "카카오 연동해 줘", "shared-b");

        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(serviceSection(received.get(0).instructions())).endsWith("\n" + ADDED);
        assertThat(received.get(0).instructions()).containsSubsequence("# 이 서비스의 기능\n\n", ADDED, "\n\n# 최신 정보와 출처");
        assertThat(received.get(1).instructions()).doesNotContain(ADDED).contains("# 이 서비스의 기능\n\n");
        // 관리자 미리보기는 실행 조립과 같은 함수로 만든 글이라 실행 지침에 그대로 들어 있다(설계 DECISION9)
        assertThat(received.get(0).instructions()).contains(editor.preview(adminA, InstructionScope.CONVERSATION));
    }


    @Test
    @DisplayName("DB 로 옮긴 절을 저장하면 그 전에 시작한 실행은 앞 글, 다음 실행은 새 글을 받고 두 실행의 기록에 쓴 판이 남는다")
    void storedSectionReachesTheNextRunAndRecordsItsEdition() {
        CurrentUser admin = user("shared-c@example.com", "shared-c", groupA);
        SharedInstructionSection before = editor.section(admin, InstructionSectionKey.CONNECTED_FACTS);
        int edition = sets.current().edition();

        stub().willReturnInOrder(reply(), reply());
        chat.send(admin, null, "후보 비교해 줘", "shared-c");
        editor.save(admin, InstructionSectionKey.CONNECTED_FACTS, before.body() + "\n" + ADDED, before.revision());
        chat.send(admin, null, "후보 비교해 줘", "shared-c");

        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(0).instructions()).contains("# 선택을 바꿀 사실 알리기\n\n" + before.body() + "\n\n# ").doesNotContain(ADDED);
        assertThat(received.get(1).instructions()).contains("# 선택을 바꿀 사실 알리기\n\n" + before.body() + "\n" + ADDED + "\n\n# ");
        assertThat(jdbc.queryForList("SELECT source_ref FROM execution_context_source WHERE source = 'INSTRUCTION_SET' ORDER BY execution_id", String.class))
            .endsWith("instructions@r" + edition, "instructions@r" + (edition + 1));
    }


    @Test
    @DisplayName("온전한 지시문 한 벌이 한 번도 없으면 Hermes 를 부르지 않는다")
    void doesNotStartWithoutCompleteInstructions() {
        CurrentUser admin = user("shared-d@example.com", "shared-d", groupA);
        jdbc.update("DELETE FROM memory WHERE collection = 'instructions'");
        ReflectionTestUtils.setField(sets, "verified", null);

        catchThrowable(() -> chat.send(admin, null, "안녕", "shared-d"));

        assertThat(stub().received()).isEmpty();
    }


    /** 「이 서비스의 기능」 제목 뒤부터 다음 절 제목 앞까지다. */
    private static String serviceSection(String instructions) {
        return instructions.split("# 이 서비스의 기능\n\n", 2)[1].split("\n\n# ", 2)[0];
    }


    private static HermesRunResult reply() {
        return HermesRunResult.of("run-1", "session", "completed", "알려 드릴게요.", "model", "provider", TokenUsage.empty());
    }


    private CurrentUser user(String email, String profileName, Long groupId) {
        AppUser user = users.save(AppUser.of(email, email, groupId, UserRole.ADMIN));
        primaries.make(user, agents.save(Agent.of(
            profileName,
            profileName,
            profileName,
            "http://agent-runtime.test/p/" + profileName,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
