package com.bifos.assistant.admin;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.attention.presentation.AttentionAdminController;
import com.bifos.assistant.admin.memory.presentation.AgentMemorySettingController;
import com.bifos.assistant.admin.memory.presentation.MemorySettingAdminController;
import com.bifos.assistant.admin.toolset.presentation.AgentToolAdminController;
import com.bifos.assistant.admin.toolset.presentation.ToolsetAdminController;
import com.bifos.assistant.admin.usage.presentation.LatencyAdminController;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.ToolsetCatalogService;
import com.bifos.assistant.agent.application.ToolsetVisibilityService;
import com.bifos.assistant.agent.application.dto.AgentToolsetsView;
import com.bifos.assistant.agent.application.dto.EnabledToolsetAgent;
import com.bifos.assistant.agent.application.dto.ToolsetCatalogView;
import com.bifos.assistant.attention.application.AttentionMetricsService;
import com.bifos.assistant.attention.application.dto.AttentionMetric;
import com.bifos.assistant.attention.domain.type.AttentionTrigger;
import com.bifos.assistant.chat.conversation.application.FirstResponseLatencyService;
import com.bifos.assistant.chat.conversation.application.dto.LatencyRow;
import com.bifos.assistant.chat.conversation.application.dto.LatencyStat;
import com.bifos.assistant.chat.conversation.application.dto.LatencySummary;
import com.bifos.assistant.memory.application.AgentMemorySettingService;
import com.bifos.assistant.memory.application.MemoryContextSettings;
import com.bifos.assistant.memory.application.dto.AgentMemoryCountScope;
import com.bifos.assistant.memory.application.dto.AgentMemorySetting;
import com.bifos.assistant.memory.application.dto.AgentMemorySettingCollection;
import com.bifos.assistant.memory.application.dto.MemoryContextBudget;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AdminSettingsResponseContractTest {

    private static final CurrentUser ADMIN = new CurrentUser(2L, "dad@example.com", "아빠", 10L, UserRole.ADMIN);
    private static final String AGENT = "/api/v1/admin/agents/dad";
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);


    @BeforeEach
    void setUp() {
        when(currentUser.requireAdmin()).thenReturn(ADMIN);
    }


    @Test
    @DisplayName("관리자 지표에 반응이 없으면 걸린 시간과 백분위가 null 로 온다")
    void metricsAndLatencyIncludeNullableStatistics() throws Exception {
        var attention = mock(AttentionMetricsService.class);
        var latency = mock(FirstResponseLatencyService.class);
        when(attention.metrics(30)).thenReturn(List.of(new AttentionMetric(
            AttentionTrigger.EXECUTION_FAILED, 1, 0, 0, 0, 1, 0, 0, null)));
        var empty = new LatencyStat(0, null, null);
        when(latency.summarize(ADMIN.id(), 30)).thenReturn(new LatencySummary(30, List.of(
            new LatencyRow(LocalDate.of(2026, 12, 1), null, 1, empty, empty, empty))));
        var mvc = mvc(new AttentionAdminController(attention, currentUser),
            new LatencyAdminController(currentUser, latency));

        mvc.perform(get("/api/v1/admin/attention/metrics")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/usage/latency")).andExpect(status().isOk());
    }


    @Test
    @DisplayName("그룹의 도구 목록과 에이전트가 켠 도구를 읽고 저장할 때 계약대로 응답한다")
    void readsAndSavesToolsets() throws Exception {
        var catalog = mock(ToolsetCatalogService.class);
        var visibility = mock(ToolsetVisibilityService.class);
        var tools = mock(AgentToolService.class);
        when(catalog.read(ADMIN)).thenReturn(List.of(
            new ToolsetCatalogView("web", "웹", "웹 검색", false, List.of(new EnabledToolsetAgent("dad", "비서"))),
            new ToolsetCatalogView("example", null, null, false, List.of())));
        var selection = new AgentToolsetsView(List.of(), List.of(), false, true);
        when(tools.readAsAdmin(ADMIN, "dad")).thenReturn(selection);
        when(tools.writeAsAdmin(ADMIN, "dad", List.of())).thenReturn(selection);
        when(tools.toggleAsAdmin(ADMIN, "dad", "web", false)).thenReturn(selection);
        var mvc = mvc(new ToolsetAdminController(currentUser, catalog, visibility),
            new AgentToolAdminController(tools, currentUser));

        mvc.perform(get("/api/v1/admin/toolsets")).andExpect(status().isOk());
        mvc.perform(put("/api/v1/admin/toolsets").contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":[]}"))
            .andExpect(status().isNoContent());
        mvc.perform(get(AGENT + "/tools")).andExpect(status().isOk());
        mvc.perform(put(AGENT + "/tools").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":[]}"))
            .andExpect(status().isOk());
        mvc.perform(put(AGENT + "/tools/web/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("에이전트에 붙인 기억 영역과 그룹 기억 상한을 읽고 저장할 때 계약대로 응답한다")
    void readsAndSavesMemorySettings() throws Exception {
        var agentMemory = mock(AgentMemorySettingService.class);
        var contextMemory = mock(MemoryContextSettings.class);
        var setting = new AgentMemorySetting(AgentMemoryCountScope.GROUP, null,
            List.of(new AgentMemorySettingCollection("daily", "일상", true, true, false, 1)), List.of());
        when(agentMemory.settingOf(ADMIN, "dad")).thenReturn(setting);
        when(agentMemory.replace(eq(ADMIN), eq("dad"), anyList())).thenReturn(setting);
        var budget = new MemoryContextBudget(1000, 6000);
        when(contextMemory.budgetFor(ADMIN.groupId())).thenReturn(budget);
        when(contextMemory.save(ADMIN, 1000L, 6000L)).thenReturn(budget);
        var mvc = mvc(new AgentMemorySettingController(agentMemory, currentUser),
            new MemorySettingAdminController(contextMemory, currentUser));

        mvc.perform(get(AGENT + "/memory-collections")).andExpect(status().isOk());
        mvc.perform(put(AGENT + "/memory-collections").contentType(MediaType.APPLICATION_JSON)
            .content("{\"collections\":[{\"collection\":\"daily\"}]}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/memory-settings")).andExpect(status().isOk());
        mvc.perform(put("/api/v1/admin/memory-settings").contentType(MediaType.APPLICATION_JSON)
            .content("{\"summaryMaxChars\":1000,\"maxChars\":6000}")).andExpect(status().isOk());
    }


    private static MockMvc mvc(Object... controllers) {
        return MockMvcBuilders.standaloneSetup(controllers)
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
    }
}
