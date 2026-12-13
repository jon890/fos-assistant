package com.bifos.assistant.mcp.taskknowledge.application;

import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpTaskKnowledgeReadTest {
    @Test
    @DisplayName("일반 대화와 합성 평가는 브라우저 요령을 읽고 기존 전용 담당만 목록과 본문에서 플러그인 절을 읽는다")
    void filtersIndexAndDirectRead() {
        var books = mock(ServicePlaybooks.class);
        var knowledge = mock(TaskKnowledge.class);
        var routes = new PlaybookRoutes(books);
        var bindings = mock(AgentConnectorBindings.class);
        var reader = new McpTaskKnowledgeRead(books, knowledge, mock(TaskKnowledgeTrail.class), mock(BrowserToolSites.class), routes, bindings);
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var execution = mock(AgentExecution.class);
        when(execution.conversationId()).thenReturn(3L);
        when(execution.agentId()).thenReturn(8L);
        var caller = new McpCaller(user, execution, new McpCallContext("root", "session", "call"));
        var main = PlaybookFormat.MAIN;
        var book = new Playbook("store", "쇼핑", List.of(), "store-plugin", List.of(
            new Playbook.Section("old", "이전 절", main, "플러그인 본문"),
            new Playbook.Section("browser-find", "검색 절", main, "브라우저 본문")));
        when(books.find("store")).thenReturn(Optional.of(new PlaybookSite(book, Map.of(main, new PlaybookFile(1L, main, "", 2, null)))));
        when(knowledge.resolveSite(user, books, "store")).thenReturn(Optional.of("store"));
        var json = JsonMapper.builder().build();
        var index = json.valueToTree(Map.of("site", "store"));
        var old = json.valueToTree(Map.of("site", "store", "section", "old"));
        var search = json.valueToTree(Map.of("site", "store", "section", "browser-find"));
        assertThat(reader.read(caller, index).toString()).contains("검색 절").doesNotContain("이전 절");
        assertThat(reader.read(caller, old).toString()).doesNotContain("플러그인 본문");
        assertThat(reader.read(caller, search).toString()).contains("브라우저 본문");
        when(bindings.dedicatedTo(7L, 8L, "store-plugin")).thenReturn(true);
        assertThat(reader.read(caller, index).toString()).contains("이전 절").doesNotContain("검색 절");
        assertThat(reader.read(caller, old).toString()).contains("플러그인 본문");
        assertThat(reader.read(caller, search).toString()).doesNotContain("브라우저 본문");
        routes.withBrowser(7L, 3L, "store", () -> {
            assertThat(reader.read(caller, index).toString()).contains("검색 절").doesNotContain("이전 절");
            assertThat(reader.read(caller, old)).containsEntry("isError", true);
            assertThat(reader.read(caller, search).toString()).contains("브라우저 본문").doesNotContain("플러그인 본문");
        });
    }
}
