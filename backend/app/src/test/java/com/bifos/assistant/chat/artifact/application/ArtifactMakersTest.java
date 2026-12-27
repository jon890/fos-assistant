package com.bifos.assistant.chat.artifact.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.orchestration.work.application.support.DelegatorWaits;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 「내 파일」 에 자동으로 남거나 「보관」 단추로 넣은 파일에 실제로 만든 에이전트가 남는지 확인한다(스펙 workspace REQ28). */
@BackendIntegrationTest
class ArtifactMakersTest {

    @Autowired
    ArtifactService artifacts;

    @Autowired
    ArtifactVaultService vault;

    @Autowired
    ArtifactWriteService writes;

    @Autowired
    ArtifactPutFiles putFiles;

    @Autowired
    ArtifactStore store;

    @Autowired
    ChatArtifactRepository rows;

    @Autowired
    DelegatorWaits waits;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    JdbcTemplate jdbc;

    private AppUser owner;
    private Agent secretary;
    private Agent helper;
    private Conversation conversation;
    private Instant turnStartedAt;


    @BeforeEach
    void setUp() {
        String email = "makers-" + UUID.randomUUID() + "@example.test";
        owner = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        secretary = agent("비서");
        helper = agent("커리어");
        turnStartedAt = Instant.now().minus(1, ChronoUnit.MINUTES);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "이력서", secretary.id(), turnStartedAt));
        store.deleteFolder(conversation.id());
    }


    @AfterEach
    void tearDown() {
        rows.deleteAll(rows.findAll().stream().filter(row -> conversation.id().equals(row.conversationId())).toList());
        executions.deleteAll(executions.findAll().stream().filter(row -> conversation.id().equals(row.conversationId())).toList());
        store.deleteFolder(conversation.id());
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("파일 도구로 대화 폴더에 쓴 HTML 은 그 turn 을 돈 에이전트의 파일로 자동 보관과 보관 단추에 모두 남는다")
    void recordsTurnAgentForScannedHtml() {
        write("auto.html");
        write("button.html");

        recordTurn(secretary);

        assertThat(vaultAutomatically("auto.html")).isEqualTo(secretary.id());
        assertThat(makerOf(vault.vault(owner.id(), conversation.id(), "button.html").id())).isEqualTo(secretary.id());
    }


    @Test
    @DisplayName("그 turn 사이에 다른 에이전트도 일했으면 누가 쓴 HTML 인지 추측하지 않고 비워 둔다")
    void leavesUnknownWhenAnotherAgentWorked() {
        write("page.html");
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());

        recordTurn(secretary);

        assertThat(vaultAutomatically("page.html")).isNull();
    }


    @Test
    @DisplayName("turn 이 시작하기 전에 끝난 다른 에이전트의 일은 이번 turn 의 파일과 섞지 않는다")
    void ignoresAgentsThatFinishedBefore() {
        write("page.html");
        execution(helper, turnStartedAt.minusSeconds(60), turnStartedAt.minusSeconds(30));

        recordTurn(secretary);

        assertThat(vaultAutomatically("page.html")).isEqualTo(secretary.id());
    }


    @Test
    @DisplayName("답에 묶인 뒤 내용이 바뀐 파일을 보관 단추로 넣으면 만든 에이전트를 비워 둔다")
    void leavesUnknownWhenFileChangedAfterAnswer() throws Exception {
        write("page.html");
        recordTurn(secretary);
        Thread.sleep(20);
        store.write(conversation.id(), "page.html", "<h1>고친 글</h1>".getBytes(StandardCharsets.UTF_8));

        assertThat(makerOf(vault.vault(owner.id(), conversation.id(), "page.html").id())).isNull();
    }


    @Test
    @DisplayName("맡긴 일이 제목 없이 쓴 HTML 은 비서의 답에 묶이고 비서가 넣어도 맡은 에이전트의 파일로 남는다")
    void recordsDelegatedWriter() {
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), "사용자", 1L, UserRole.MEMBER);
        writes.write(user, helper.id(), new ArtifactWriteRequest(conversation.publicId(), "auto.html", "<h1>이력서</h1>", null, null, null));
        writes.write(user, helper.id(), new ArtifactWriteRequest(conversation.publicId(), "put.html", "<h1>지원서</h1>", null, null, null));
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());

        Long put = putFiles.putFromFolder(owner.id(), conversation.id(), secretary.id(), "put.html", "지원서", null, Duration.ofSeconds(5)).item().id();
        recordTurn(secretary);

        assertThat(makerOf(put)).isEqualTo(helper.id());
        assertThat(vaultAutomatically("auto.html")).isEqualTo(helper.id());
    }


    @Test
    @DisplayName("다른 에이전트가 같은 HTML 을 다시 쓰면 마지막에 쓴 에이전트가 남고 앞에 준 제목은 그대로다")
    void keepsLastWriterAndTitle() {
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), "사용자", 1L, UserRole.MEMBER);
        writes.write(user, secretary.id(), new ArtifactWriteRequest(conversation.publicId(), "a.html", "<h1>초안</h1>", null, "내 이력서", null));
        writes.write(user, helper.id(), new ArtifactWriteRequest(conversation.publicId(), "a.html", "<h1>완성</h1>", null, null, null));
        recordTurn(secretary);

        var kept = vault.vaultAutomatically(owner.id(), conversation.id(), "a.html").orElseThrow();

        assertThat(makerOf(kept.id())).isEqualTo(helper.id());
        assertThat(kept.title()).isEqualTo("내 이력서");
    }


    @Test
    @DisplayName("만든 에이전트를 모르는 옛 결과물은 비서가 다시 넣어도 추측으로 채우지 않는다")
    void doesNotGuessMakerOfOldArtifact() {
        write("old.html");
        recordTurn(secretary);
        jdbc.update("update chat_artifact set agent_id = null where conversation_id = ?", conversation.id());

        Long put = putFiles.putFromFolder(owner.id(), conversation.id(), secretary.id(), "old.html", null, null, Duration.ofSeconds(5)).item().id();

        assertThat(makerOf(put)).isNull();
    }


    @Test
    @DisplayName("비서가 도구로 쓴 HTML 을 같은 turn 에 파일 도구로 고쳐도 비서의 파일로 자동 보관된다")
    void keepsWriterWhenSameAgentEditsFile() throws Exception {
        writeByTool(secretary, "edited.html", null);
        Thread.sleep(20);
        write("edited.html");

        recordTurn(secretary);

        assertThat(vaultAutomatically("edited.html")).isEqualTo(secretary.id());
    }


    @Test
    @DisplayName("맡은 에이전트가 아직 일하는 사이 그 에이전트의 HTML 이 바뀌면 비서가 넣어도 만든 에이전트를 비워 둔다")
    void doesNotTrustUnboundRowOlderThanFile() throws Exception {
        writeByTool(helper, "edited.html", null);
        Thread.sleep(20);
        write("edited.html");
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());

        Long put = putFiles.putFromFolder(owner.id(), conversation.id(), secretary.id(), "edited.html", null, null, Duration.ofSeconds(5)).item().id();

        assertThat(makerOf(put)).isNull();
    }


    @Test
    @DisplayName("앞 답에서 맡은 에이전트가 만든 HTML 을 다음 turn 에 비서 혼자 고쳐 넣으면 비서의 파일로 남는다")
    void recordsCallerWhenOnlyCallerWorkedAfterRow() throws Exception {
        writeByTool(helper, "edited.html", null);
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());
        recordTurn(secretary);
        Thread.sleep(20);
        write("edited.html");

        Long put = putFiles.putFromFolder(owner.id(), conversation.id(), secretary.id(), "edited.html", null, null, Duration.ofSeconds(5)).item().id();

        assertThat(makerOf(put)).isEqualTo(secretary.id());
    }


    @Test
    @DisplayName("맡은 에이전트가 쓴 HTML 이 같은 turn 에 바뀌어 누가 고쳤는지 모르면 답에 묶을 때 만든 에이전트를 비운다")
    void clearsMakerOnBindWhenFileChangedAndAnotherAgentWorked() throws Exception {
        writeByTool(helper, "edited.html", null);
        Thread.sleep(20);
        write("edited.html");
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());

        recordTurn(secretary);

        assertThat(vaultAutomatically("edited.html")).isNull();
    }


    @ParameterizedTest(name = "기록={0}, 기록 뒤 바뀜={1}, 다른 에이전트도 일함={2} -> 넣기와 묶기 {3}, 보관 단추 {4}")
    @CsvSource({
        "없음, false, false, 비서, 모름",
        "없음, false, true, 모름, 모름",
        "비서, false, false, 비서, 비서",
        "비서, false, true, 비서, 비서",
        "비서, true, false, 비서, 모름",
        "비서, true, true, 모름, 모름",
        "맡은 에이전트, false, false, 맡은 에이전트, 맡은 에이전트",
        "맡은 에이전트, false, true, 맡은 에이전트, 맡은 에이전트",
        "맡은 에이전트, true, false, 비서, 모름",
        "맡은 에이전트, true, true, 모름, 모름"})
    @DisplayName("누가 쓴 기록인지, 그 뒤 파일이 바뀌었는지, 다른 에이전트도 일했는지에 따라 넣기 도구와 답에 묶기는 같은 에이전트를 적고, 가릴 수 없으면 비워 둔다")
    void recordsSameMakerOnEveryPath(String row, boolean changed, boolean otherWorked, String maker, String byButton) throws Exception {
        for (String path : List.of("put.html", "button.html", "bind.html")) {
            if (!row.equals("없음")) {
                writeByTool(row.equals("비서") ? secretary : helper, path, null);
            }
            if (row.equals("없음") || changed) {
                Thread.sleep(20);
                write(path);
            }
        }
        if (otherWorked) {
            execution(helper, turnStartedAt.plusSeconds(5), Instant.now());
        }

        assertThat(nameOf(put(secretary, "put.html"))).as("넣기 도구").isEqualTo(maker);
        assertThat(nameOf(makerOf(vault.vault(owner.id(), conversation.id(), "button.html").id()))).as("보관 단추").isEqualTo(byButton);
        recordTurn(secretary);
        assertThat(nameOf(vaultAutomatically("bind.html"))).as("답에 묶은 뒤 자동 보관").isEqualTo(maker);
    }


    @Test
    @DisplayName("비서가 결과를 기다리기만 하는 사이 맡은 에이전트가 HTML 을 만들거나 고쳐 넣으면 맡은 에이전트의 파일로 남는다")
    void doesNotCountDelegatorThatOnlyWaits() throws Exception {
        writeByTool(secretary, "secretary.html", null);
        AgentExecution delegator = running(secretary);

        waits.during(delegator.id(), () -> {
            pause();
            write("secretary.html");
            write("new.html");
            assertThat(put(helper, "secretary.html")).as("비서의 HTML 을 고침").isEqualTo(helper.id());
            assertThat(put(helper, "new.html")).as("새로 만듦").isEqualTo(helper.id());
            return null;
        });
    }


    @Test
    @DisplayName("비서가 기다리지 않고 돌고 있거나 파일이 바뀐 뒤에 기다리기 시작했으면 비서가 고쳤을 수 있어 비워 둔다")
    void countsDelegatorThatCouldHaveWritten() {
        AgentExecution delegator = running(secretary);
        write("not-waiting.html");
        write("before-wait.html");
        pause();

        assertThat(put(helper, "not-waiting.html")).isNull();
        Long afterWait = waits.during(delegator.id(), () -> put(helper, "before-wait.html"));
        assertThat(afterWait).isNull();
    }


    @Test
    @DisplayName("비서가 결과를 기다리는 동안 맡은 에이전트가 만들거나 고친 HTML 을 기다림이 끝난 비서가 넣으면 비서의 파일로 적지 않고 비워 둔다")
    void leavesUnknownWhenDelegatorPutsFileOfHelper() {
        write("secretary-file.html");
        writeByTool(secretary, "secretary-tool.html", null);
        AgentExecution delegator = running(secretary);
        waits.during(delegator.id(), () -> {
            pause();
            Instant helperStartedAt = Instant.now();
            write("new.html");
            write("secretary-file.html");
            write("secretary-tool.html");
            return execution(helper, helperStartedAt, Instant.now());
        });

        assertThat(put(secretary, "new.html")).as("맡은 에이전트가 새로 만듦").isNull();
        assertThat(put(secretary, "secretary-file.html")).as("비서가 파일 도구로 쓴 것을 고침").isNull();
        assertThat(put(secretary, "secretary-tool.html")).as("비서가 artifact_write 로 쓴 것을 고침").isNull();
    }


    @Test
    @DisplayName("같은 답 안에서 맡은 에이전트가 일을 끝낸 뒤 비서가 그 HTML 을 고치면 맡은 에이전트의 파일로 남지 않고 비서의 파일로 남는다")
    void recordsSecretaryThatEditedAfterHelperFinishedInSameAnswer() {
        writeByTool(helper, "put.html", null);
        writeByTool(helper, "bind.html", null);
        execution(helper, turnStartedAt.plusSeconds(5), Instant.now());
        pause();
        write("put.html");
        write("bind.html");

        assertThat(put(secretary, "put.html")).as("답에 묶기 전에 넣기 도구로").isEqualTo(secretary.id());
        recordTurn(secretary);
        assertThat(vaultAutomatically("bind.html")).as("답에 묶은 뒤 자동 보관").isEqualTo(secretary.id());
    }


    private AgentExecution running(Agent agent) {
        AgentExecution saved = execution(agent, turnStartedAt, Instant.now());
        jdbc.update("update agent_execution set status = 'RUNNING', finished_at = null where id = ?", saved.id());
        return saved;
    }


    private Long put(Agent agent, String path) {
        return makerOf(putFiles.putFromFolder(owner.id(), conversation.id(), agent.id(), path, null, null, Duration.ofSeconds(5)).item().id());
    }


    private String nameOf(Long agentId) {
        return agentId == null ? "모름" : agentId.equals(secretary.id()) ? "비서" : "맡은 에이전트";
    }


    /** 파일의 수정 시각이 앞의 기록이나 기다림보다 분명히 뒤가 되게 한다. */
    private static void pause() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    @Test
    @DisplayName("보관 기간이 지나 지운 표시가 있는 경로에 HTML 을 다시 쓰면 지운 파일로 보이지 않고 자동 보관 차례에 든다")
    void rewritesPathWithExpiredRow() {
        writeByTool(secretary, "again.html", "처음 제목");
        jdbc.update("update chat_artifact set deleted_at = ? where conversation_id = ?", Timestamp.from(Instant.now()), conversation.id());

        writeByTool(secretary, "again.html", null);
        recordTurn(secretary);

        List<Object> deleted = jdbc.query(
            "select deleted_at from chat_artifact where conversation_id = ? and message_id is not null",
            (row, index) -> row.getObject(1), conversation.id());
        assertThat(deleted).hasSize(1).containsOnlyNulls();
        assertThat(vaultAutomatically("again.html")).isEqualTo(secretary.id());
    }


    private void writeByTool(Agent agent, String path, String title) {
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), "사용자", 1L, UserRole.MEMBER);
        writes.write(user, agent.id(), new ArtifactWriteRequest(conversation.publicId(), path, "<h1>글</h1>", null, title, null));
    }


    private Long vaultAutomatically(String path) {
        return makerOf(vault.vaultAutomatically(owner.id(), conversation.id(), path).orElseThrow().id());
    }


    private Long makerOf(Long vaultId) {
        List<Long> found = jdbc.queryForList("select agent_id from chat_artifact where id = ?", Long.class, vaultId);
        return found.getFirst();
    }


    private void recordTurn(Agent agent) {
        AgentExecution turn = execution(agent, turnStartedAt, Instant.now());
        ChatMessage answer = messages.save(ChatMessage.fromAssistant(conversation.id(), "만들었어요", turn.id(), Instant.now()));
        artifacts.recordTurn(conversation.id(), answer.id(), turnStartedAt);
    }


    private AgentExecution execution(Agent agent, Instant startedAt, Instant finishedAt) {
        AgentExecution saved = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(startedAt)
            .build());
        jdbc.update("update agent_execution set finished_at = ? where id = ?", Timestamp.from(finishedAt), saved.id());
        return saved;
    }


    private void write(String path) {
        store.write(conversation.id(), path, ("<h1>" + path + "</h1>").getBytes(StandardCharsets.UTF_8));
    }


    private Agent agent(String name) {
        String code = "makers-" + UUID.randomUUID();
        return agents.save(Agent.of(
            code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, owner.id()));
    }
}
