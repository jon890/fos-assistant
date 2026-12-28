package com.bifos.assistant.mcp.tool.file.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultPage;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultQuery;
import com.bifos.assistant.chat.artifact.application.dto.VaultListKind;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceReadArguments;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSearchArguments;
import com.bifos.assistant.chat.artifact.application.dto.VaultFileText;
import com.bifos.assistant.chat.artifact.application.VaultFileTexts;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.application.AgentService;
import java.util.Optional;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpFileSpaceSearchTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("제목이 없으면 화면의 목록과 같은 이름을 쓴다. index.html 은 폴더 이름, 만든 그림은 확장자를 뗀 이름, 그 밖은 파일 이름이다")
    void namesUntitledFilesLikeTheScreen() {
        assertThat(McpFileSpaceSearch.displayTitle("trip/plan/index.html", null)).isEqualTo("plan");
        assertThat(McpFileSpaceSearch.displayTitle("generated/창가의 고양이.png", " ")).isEqualTo("창가의 고양이");
        assertThat(McpFileSpaceSearch.displayTitle("reports/보고서.xlsx", null)).isEqualTo("보고서.xlsx");
        assertThat(McpFileSpaceSearch.displayTitle("index.html", null)).isEqualTo("index.html");
        assertThat(McpFileSpaceSearch.displayTitle("a.csv", " 11월 가계부 ")).isEqualTo("11월 가계부");
    }


    @Test
    @DisplayName("파일 검색 예외와 읽기 중 사용 중인 파일은 서로 다른 사유로 한 번씩 재시도한다")
    void retriesSearchAndBusyReadSeparately() {
        var agents = mock(AgentService.class);
        var agent = mock(Agent.class);
        var caller = mock(McpCaller.class);
        var origin = mock(AgentExecution.class);
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        when(caller.user()).thenReturn(user);
        when(caller.executionId()).thenReturn(31L);
        when(caller.originExecution()).thenReturn(origin);
        when(origin.agentId()).thenReturn(9L);
        when(agents.findById(9L)).thenReturn(Optional.of(agent));
        when(agent.acceptsAttachmentsFrom(7L)).thenReturn(true);
        var finder = mock(ArtifactVaultFinder.class);
        when(finder.page(any(), any())).thenThrow(new IllegalStateException("private-data"));
        var search = new McpFileSpaceSearch(finder, agents, new ServiceTimeProperties("Asia/Seoul"));
        var query = new FileSpaceSearchArguments("문서", null, null, null);
        var texts = mock(VaultFileTexts.class);
        when(texts.text(any(), any(), anyInt(), anyInt())).thenReturn(VaultFileText.of(VaultFileText.Status.BUSY));
        var reader = new McpFileSpaceRead(texts, agents, null);

        assertThat(search.call(caller, query).text()).contains("server_error", "\"remaining_attempts\":1").doesNotContain("private-data");
        assertThat(search.call(caller, query).text()).contains("retry_exhausted");
        assertThat(reader.call(caller, new FileSpaceReadArguments("/files?item=1", null)).text()).contains("\"reason\":\"busy\"", "\"remaining_attempts\":1");
        assertThat(reader.call(caller, new FileSpaceReadArguments("/files?item=1", null)).text()).contains("retry_exhausted");
    }


    @Test
    @DisplayName("찾기 인자는 종류를 대소문자 없이 받고 빈 검색어는 없는 것으로 보며, 모르는 종류와 거꾸로 된 날짜 범위는 인자 오류다")
    void readsSearchArguments() {
        var finder = mock(ArtifactVaultFinder.class);
        when(finder.page(any(), any())).thenReturn(new ArtifactVaultPage(List.of(), null, 0, 0, false, List.of()));
        var agents = mock(AgentService.class);
        var agent = mock(Agent.class);
        when(agents.findById(9L)).thenReturn(Optional.of(agent));
        when(agent.acceptsAttachmentsFrom(7L)).thenReturn(true);
        var caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
        when(caller.user().id()).thenReturn(7L);
        when(caller.originExecution().agentId()).thenReturn(9L);
        var tools = TestToolCatalogs.registryOf(new McpFileSpaceSearch(finder, agents, new ServiceTimeProperties("Asia/Seoul")));

        assertThat(tools.call(McpToolName.FILE_SPACE_SEARCH, caller, JSON.readTree("{\"query\":\" \",\"kind\":\"IMAGE\"}")).error()).isFalse();
        verify(finder).page(7L, new ArtifactVaultQuery(VaultListKind.IMAGE, null, null, null, McpFileSpaceSearch.LIMIT, null, null));
        for (String rejected : List.of("{\"kind\":\"file\"}", "{\"kind\":\"\"}", "{\"from\":\"2026-12-02\",\"to\":\"2026-12-01\"}")) {
            assertThatThrownBy(() -> tools.call(McpToolName.FILE_SPACE_SEARCH, caller, JSON.readTree(rejected))).as(rejected).isInstanceOf(McpArgumentsRejected.class);
        }
    }
}
