package com.bifos.assistant.mcp.tool.taskknowledge.application;

import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeReadArguments;
import com.bifos.assistant.mcp.tool.taskknowledge.application.service.McpTaskKnowledgeReadTool;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalLayer;
import com.bifos.assistant.memory.taskknowledge.application.PersonalLayers;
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
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpTaskKnowledgeReadTest {
    @Test
    @DisplayName("기존 담당의 대화와 합성 평가도 목록과 본문에서 범용 브라우저 요령을 읽는다")
    void filtersIndexAndDirectRead() {
        var books = mock(ServicePlaybooks.class);
        var knowledge = mock(TaskKnowledge.class);
        var routes = new PlaybookRoutes(books);
        var layers = mock(PersonalLayers.class);
        var reader = new McpTaskKnowledgeReadTool(books, knowledge, mock(TaskKnowledgeTrail.class), mock(BrowserToolSites.class), routes,
            mock(PurchaseRequests.class), layers, mock(SessionOwnerResolver.class));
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
        when(books.findAvailable("store")).thenReturn(Optional.of(new PlaybookSite(book, Map.of(main, new PlaybookFile(1L, main, "", 2, null)))));
        when(layers.of(eq(user), eq("store"), any())).thenReturn(PersonalLayer.EMPTY);
        when(layers.resolveSite(user, "store")).thenReturn(Optional.of("store"));
        var index = new TaskKnowledgeReadArguments("store", null, null);
        var old = new TaskKnowledgeReadArguments("store", null, "old");
        var search = new TaskKnowledgeReadArguments("store", null, "browser-find");
        assertThat(reader.call(caller, index).text()).contains("검색 절").doesNotContain("이전 절");
        assertThat(reader.call(caller, old).text()).doesNotContain("플러그인 본문");
        assertThat(reader.call(caller, search).text()).contains("브라우저 본문");
        routes.withBrowser(7L, 3L, "store", () -> {
            assertThat(reader.call(caller, index).text()).contains("검색 절").doesNotContain("이전 절");
            assertThat(reader.call(caller, old).error()).isTrue();
            assertThat(reader.call(caller, search).text()).contains("브라우저 본문").doesNotContain("플러그인 본문");
        });
    }


    @Test
    @DisplayName("마지막 선택으로 받은 구매만 새 결제 절을 읽고, 이전 방식의 실행은 공통 요령과 사이트 요령 모두 이전 넘기기 절을 읽는다")
    void choiceSectionsOnlyForLastChoiceIntake() {
        var books = mock(ServicePlaybooks.class);
        var knowledge = mock(TaskKnowledge.class);
        var purchases = mock(PurchaseRequests.class);
        var layers = mock(PersonalLayers.class);
        var reader = new McpTaskKnowledgeReadTool(books, knowledge, mock(TaskKnowledgeTrail.class), mock(BrowserToolSites.class),
            new PlaybookRoutes(books), purchases, layers, mock(SessionOwnerResolver.class));
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var execution = mock(AgentExecution.class);
        when(execution.conversationId()).thenReturn(3L);
        var caller = new McpCaller(user, execution, new McpCallContext("root", "session", "call"));
        var main = PlaybookFormat.MAIN;
        var files = Map.of(main, new PlaybookFile(1L, main, "", 2, null));
        when(books.findAvailable("store")).thenReturn(Optional.of(new PlaybookSite(new Playbook("store", "쇼핑", List.of(), null, List.of(
            new Playbook.Section("browser-checkout", "주문서 넘기기", main, "주문서에서 사람에게 넘긴다"),
            new Playbook.Section("browser-checkout-choice", "주문서 채우고 제출", main, "마지막 선택대로 결제 단추를 누른다"))), files)));
        when(books.findAvailable(PlaybookFormat.COMMON)).thenReturn(Optional.of(new PlaybookSite(new Playbook(PlaybookFormat.COMMON, "공통", List.of(), null, List.of(
            new Playbook.Section("payment", "결제 넘기기", main, "ORDER_SHEET 로 넘긴다"),
            new Playbook.Section("payment-choice", "맡긴 구매의 결제", main, "인증 화면만 넘긴다"))), files)));
        when(layers.of(eq(user), eq("store"), any())).thenReturn(PersonalLayer.EMPTY);
        when(layers.resolveSite(user, "store")).thenReturn(Optional.of("store"));
        when(layers.of(eq(user), eq(PlaybookFormat.COMMON), any())).thenReturn(PersonalLayer.EMPTY);
        when(layers.resolveSite(user, PlaybookFormat.COMMON)).thenReturn(Optional.of(PlaybookFormat.COMMON));
        var index = new TaskKnowledgeReadArguments("store", null, null);
        var common = new TaskKnowledgeReadArguments(PlaybookFormat.COMMON, null, null);
        var choice = new TaskKnowledgeReadArguments("store", null, "browser-checkout-choice");

        assertThat(reader.call(caller, index).text()).contains("주문서 넘기기").doesNotContain("주문서 채우고 제출");
        assertThat(reader.call(caller, choice).text()).doesNotContain("결제 단추를 누른다");
        assertThat(reader.call(caller, common).text()).contains("ORDER_SHEET 로 넘긴다").doesNotContain("인증 화면만 넘긴다");

        when(purchases.usesChoice(execution)).thenReturn(true);
        assertThat(reader.call(caller, index).text()).contains("주문서 채우고 제출").doesNotContain("주문서 넘기기");
        assertThat(reader.call(caller, choice).text()).contains("결제 단추를 누른다");
        assertThat(reader.call(caller, common).text()).contains("인증 화면만 넘긴다").doesNotContain("ORDER_SHEET 로 넘긴다");
    }


    @Test
    @DisplayName("등록된 하위 에이전트가 읽은 공용 요령에만 하위 에이전트 표시를 남기고, 읽은 줄은 둘 다 남긴다")
    void marksOnlySubagentReads() {
        var books = mock(ServicePlaybooks.class);
        var trail = mock(TaskKnowledgeTrail.class);
        var layers = mock(PersonalLayers.class);
        var owners = mock(SessionOwnerResolver.class);
        var reader = new McpTaskKnowledgeReadTool(books, mock(TaskKnowledge.class), trail, mock(BrowserToolSites.class), new PlaybookRoutes(books),
            mock(PurchaseRequests.class), layers, owners);
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(5L);
        when(execution.conversationId()).thenReturn(3L);
        when(owners.subagentSession(execution, "child")).thenReturn(true);
        var main = PlaybookFormat.MAIN;
        var file = new PlaybookFile(1L, main, "", 2, null);
        when(books.findAvailable("store")).thenReturn(Optional.of(new PlaybookSite(
            new Playbook("store", "쇼핑", List.of(), null, List.of(new Playbook.Section("find", "검색", main, "본문"))), Map.of(main, file))));
        when(layers.of(eq(user), eq("store"), any())).thenReturn(PersonalLayer.EMPTY);
        when(layers.resolveSite(user, "store")).thenReturn(Optional.of("store"));
        var find = new TaskKnowledgeReadArguments("store", null, "find");

        reader.call(new McpCaller(user, execution, new McpCallContext("root", "compacted", "call-parent")), find);
        verify(trail, never()).readBySubagent(any(), any(), any(), any());
        verify(trail).read(5L, file.ref("find"), file.version(), "INLINE", "call-parent");

        reader.call(new McpCaller(user, execution, new McpCallContext("root", "child", "call-child")), find);
        verify(trail).readBySubagent(5L, file.ref("find"), file.version(), "call-child");
        verify(trail).read(5L, file.ref("find"), file.version(), "INLINE", "call-child");
    }
}
