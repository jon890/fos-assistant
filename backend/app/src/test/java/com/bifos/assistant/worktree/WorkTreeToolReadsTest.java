package com.bifos.assistant.worktree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.mcp.tool.worktree.application.dto.BoardColumn;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReply;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worktree.application.WorkTreeToolReads;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.assertj.core.api.InstanceOfAssertFactories;

/**
 * 비서의 작업 조회 도구가 읽는 응답(docs/features/agent/work-tree/spec.md 의 REQ4, REQ9, 설계 「조회 도구(PR1)」). 시계는 한국 시각 12월 4일 정오다.
 */
@BackendIntegrationTest
class WorkTreeToolReadsTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate TODAY = LocalDate.parse("2026-12-04");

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
    TestClock clock;

    @Autowired
    ArtifactStore store;

    @Autowired
    WorkTreeToolReads reads;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "쇼핑 도우미");
        room = fixture.room(owner, agent, NOW.minusSeconds(60 * 86400));
    }


    @AfterEach
    void tearDown() {
        store.deleteFolder(room.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("목록은 대기, 진행 중, 완료를 한 번에 주고 열과 제목 검색(공백과 대소문자 무시)으로 거른다. 남의 작업은 없다")
    void listsByColumnAndQuery() {
        fixture.followUp(owner, room, null, "병원 예약", "OPEN", null);
        AgentExecution root = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution running = fixture.delegation(root, agent, NOW.minusSeconds(3000), null, ExecutionStatus.RUNNING);
        Finished finished = finishedTask(NOW.minusSeconds(2 * 86400));
        CurrentUser stranger = fixture.user();
        fixture.followUp(stranger, null, null, "남의 병원 예약", "OPEN", null);

        Map<String, Object> all = body(reads.list(owner, new WorkTreeListArguments(null, null, null, null)));
        Map<String, Object> finishedOnly = body(reads.list(owner, new WorkTreeListArguments(BoardColumn.FINISHED, null, null, null)));
        Map<String, Object> searched = body(reads.list(owner, new WorkTreeListArguments(null, "병원예약", null, null)));

        assertThat(all).doesNotContainKey("status");
        assertThat(items(all)).extracting(item -> item.get("key"), item -> item.get("column")).contains(
            tuple("task:" + running.id(), "running"),
            tuple("task:" + finished.task().id(), "finished"));
        assertThat(items(all)).filteredOn(item -> "waiting".equals(item.get("column")))
            .singleElement()
            .satisfies(item -> assertThat(String.valueOf(item.get("line"))).startsWith("- [대기] 병원 예약(할 일)"));
        assertThat(items(finishedOnly)).extracting(item -> item.get("column")).containsOnly("finished");
        assertThat(items(finishedOnly).getFirst()).containsEntry("state", "DONE").containsEntry("day", "2026-12-02");
        assertThat(items(searched)).extracting(item -> item.get("title")).containsExactly("병원 예약");
        assertThat(all).containsEntry("finished_range", Map.of("from", "2026-11-21", "to", "2026-12-04"));
    }


    @Test
    @DisplayName("완료 범위가 오늘 뒤이거나 31일을 넘으면 읽지 않고 invalid 다")
    void rejectsInvalidRange() {
        assertThat(body(reads.list(owner, new WorkTreeListArguments(BoardColumn.FINISHED, null, null, TODAY.plusDays(1))))).containsEntry("status", "invalid");
        assertThat(body(reads.list(owner, new WorkTreeListArguments(BoardColumn.FINISHED, null, TODAY.minusDays(31), TODAY))))
            .containsEntry("status", "invalid");
        assertThat(body(reads.list(owner, new WorkTreeListArguments(BoardColumn.FINISHED, null, TODAY.minusDays(30), TODAY)))).doesNotContainKey("status");
    }


    @Test
    @DisplayName("끝난 맡긴 일은 결과 한 줄과 결과 답, 지우지 않은 결과물 링크를 주고, day 없이도 31일 안이면 찾는다. 남의 열쇠와 없는 열쇠는 같은 not_found 다")
    void readsFinishedTaskWithLinks() {
        Finished finished = finishedTask(NOW.minusSeconds(2 * 86400));
        String key = "task:" + finished.task().id();

        Map<String, Object> byDay = body(reads.read(owner, new WorkTreeReadArguments(key, LocalDate.parse("2026-12-02"), null)));
        Map<String, Object> recent = body(reads.read(owner, new WorkTreeReadArguments(key, null, null)));

        assertThat(byDay).doesNotContainKey("status");
        assertThat(byDay).containsEntry("result", "두유 2개를 장바구니에 담았어요.").containsEntry("agent", "쇼핑 도우미");
        assertThat(links(byDay)).containsExactly("answer:" + finished.answer().id(), "file:" + finished.html(), "file:" + finished.put());
        assertThat(recent).isEqualTo(byDay);
        assertThat(body(reads.read(fixture.user(), new WorkTreeReadArguments(key, null, null)))).containsEntry("status", "not_found");
        assertThat(body(reads.read(owner, new WorkTreeReadArguments("task:999999", null, null)))).containsEntry("status", "not_found");
        assertThat(body(reads.read(owner, new WorkTreeReadArguments(key, LocalDate.parse("2026-12-01"), null)))).as("다른 날로는 찾지 못한다")
            .containsEntry("status", "not_found");
    }


    @Test
    @DisplayName("끝난 할 일의 기한은 UTC 가 아니라 서비스 시간대로 초까지 적어 준다")
    void finishedDueAtUsesServiceTime() {
        UUID done = fixture.followUp(owner, room, null, "병원 예약", "DONE", NOW.minusSeconds(3600));
        jdbc.update("UPDATE follow_up SET due_at = ? WHERE public_id = ?", Timestamp.from(Instant.parse("2026-12-03T13:40:00Z")),
            FinishedWorkFixture.bytes(done));

        assertThat(body(reads.read(owner, new WorkTreeReadArguments("follow-up:" + done, null, null)))).containsEntry("due_at", "2026-12-03T22:40:00+09:00");
    }


    @Test
    @DisplayName("링크를 주면 결과 답 본문과 HTML 결과물의 태그를 뺀 글을 주고, 엑셀은 제목만 주며, 그 작업의 링크가 아니면 not_found 다")
    void readsLinkText() {
        Finished finished = finishedTask(NOW.minusSeconds(2 * 86400));
        String key = "task:" + finished.task().id();
        store.write(room.id(), "report/summary.html", "<h1>주문 요약</h1><script>x()</script><p>두유 2개</p>".getBytes(StandardCharsets.UTF_8));

        Map<String, Object> answer = body(reads.read(owner, new WorkTreeReadArguments(key, null, "answer:" + finished.answer().id())));
        Map<String, Object> html = body(reads.read(owner, new WorkTreeReadArguments(key, null, "file:" + finished.html())));
        Map<String, Object> sheet = body(reads.read(owner, new WorkTreeReadArguments(key, null, "file:" + finished.put())));

        assertThat(answer).containsEntry("text", "두유 2개를 장바구니에 담았어요. 결제는 직접 해 주세요.");
        assertThat(html).containsEntry("text", "주문 요약\n두유 2개").containsEntry("type", "HTML");
        assertThat(sheet).containsEntry("title", "가계부.xlsx").doesNotContainKey("text").containsKey("note");
        assertThat(body(reads.read(owner, new WorkTreeReadArguments(key, null, "file:" + finished.deleted())))).containsEntry("status", "not_found");
        assertThat(body(reads.read(owner, new WorkTreeReadArguments(key, null, "answer:1")))).containsEntry("status", "not_found");
    }


    @Test
    @DisplayName("그림 결과물 링크는 글 없이 제목만 주고, 남의 사용자는 같은 열쇠와 링크로 읽지 못한다")
    void imageTitleOnlyAndOthersLinkNotFound() {
        Finished finished = finishedTask(NOW.minusSeconds(2 * 86400));
        String key = "task:" + finished.task().id();
        jdbc.update("INSERT INTO chat_artifact (conversation_id, message_id, path, byte_size, created_at, auto_vault_attempts, generation_call_key)"
            + " VALUES (?, ?, 'images/poster.png', 10, ?, 0, ?)", room.id(), finished.answer().id(), Timestamp.from(NOW.minusSeconds(86400)),
            "a".repeat(64));
        Long image = jdbc.queryForObject("SELECT MAX(id) FROM chat_artifact WHERE conversation_id = ?", Long.class, room.id());

        Map<String, Object> picture = body(reads.read(owner, new WorkTreeReadArguments(key, null, "file:" + image)));

        assertThat(picture).containsEntry("type", "IMAGE").containsEntry("title", "poster.png").doesNotContainKey("text")
            .containsEntry("note", "그림이라 제목만 준다.");
        CurrentUser stranger = fixture.user();
        assertThat(body(reads.read(stranger, new WorkTreeReadArguments(key, null, "answer:" + finished.answer().id())))).containsEntry("status", "not_found");
        assertThat(body(reads.read(stranger, new WorkTreeReadArguments(key, null, "file:" + finished.html())))).containsEntry("status", "not_found");
    }


    @Test
    @DisplayName("대기와 진행 중 작업은 지금 단계 한 줄과 단계를 주고 링크가 없다")
    void readsOpenTask() {
        AgentExecution root = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution asking = fixture.delegation(root, agent, NOW.minusSeconds(2000), null, ExecutionStatus.RUNNING);
        fixture.action(asking, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        String key = "task:" + asking.id();

        Map<String, Object> read = body(reads.read(owner, new WorkTreeReadArguments(key, null, null)));

        assertThat(read).doesNotContainKey("status");
        assertThat(read).containsEntry("column", "waiting").containsEntry("links", List.of());
        assertThat(String.valueOf(read.get("line"))).contains("승인을 기다린다", "key=" + key);
        assertThat(read.get("steps")).asInstanceOf(InstanceOfAssertFactories.LIST).hasSize(1);
        assertThat(body(reads.read(owner, new WorkTreeReadArguments(key, null, "answer:1")))).containsEntry("status", "not_found");
    }


    /** 결과 답과 결과물 셋(HTML, 지운 HTML, 넣은 엑셀)을 가진 끝난 맡긴 일이다. */
    private Finished finishedTask(Instant at) {
        AgentExecution root = fixture.root(owner, agent, room, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage answer = fixture.answer(room, root, "두유 2개를 장바구니에 담았어요. 결제는 직접 해 주세요.", at.plusSeconds(4));
        AgentExecution task = fixture.delegation(root, agent, at.plusSeconds(1), at.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        Long html = fixture.htmlArtifact(room, answer, "report/summary.html", at.plusSeconds(4), null);
        Long deleted = fixture.htmlArtifact(room, answer, "old.html", at.plusSeconds(4), at.plusSeconds(50));
        Long put = fixture.putFile(owner, room, answer, "files/가계부.xlsx", at.plusSeconds(4));
        return new Finished(task, answer, html, deleted, put);
    }


    /** 모델이 받는 JSON 이다. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> body(WorkTreeReply reply) {
        return JSON.readValue(JSON.writeValueAsString(reply), Map.class);
    }


    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> result) {
        return (List<Map<String, Object>>)result.get("items");
    }


    @SuppressWarnings("unchecked")
    private static List<String> links(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("links")).stream().map(link -> String.valueOf(link.get("link"))).toList();
    }


    private record Finished(AgentExecution task, ChatMessage answer, Long html, Long deleted, Long put) {
    }
}
