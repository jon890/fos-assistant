package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.mcp.application.port.ConnectorAttachRequests;
import com.bifos.assistant.mcp.application.port.ConnectorListing;
import com.bifos.assistant.mcp.application.port.TaskRequests;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpToolCatalogTest {
    @Test
    @DisplayName("작업 지식 읽기는 외부 출처 판단에서 안쪽 도구로 보지 않는다")
    void classifiesTaskKnowledgeAsExternalReading() {
        assertThat(McpCaptureJudge.INTERNAL_TOOLS)
            .doesNotContain("mcp__fos_assistant__task_knowledge_read")
            .contains("mcp__fos_assistant__task_knowledge_write", "mcp__fos_assistant__task_knowledge_result");
    }


    @Test
    @DisplayName("정의 순서를 유지하고 호출할 때마다 먼저 살펴보기의 현재 대기 상한을 읽는다")
    @SuppressWarnings("unchecked")
    void keepsDefinitionOrderAndReadsCurrentWaitMaxAtEveryCall() {
        LiveProperties<DelegationProperties> properties = mock(LiveProperties.class);
        var remember = mock(McpMemoryRemember.class);
        var observations = mock(McpMediaObservationTools.class);
        var drafts = mock(McpContentDraftTools.class);
        when(drafts.writeDefinition()).thenReturn(Map.of("name", McpContentDraftTools.WRITE));
        when(drafts.readDefinition()).thenReturn(Map.of("name", McpContentDraftTools.READ));
        when(drafts.imageDefinition()).thenReturn(Map.of("name", McpContentDraftTools.IMAGE));
        var snapshots = mock(McpContentDraftSnapshots.class);
        when(snapshots.previewDefinition()).thenReturn(Map.of("name", McpContentDraftSnapshots.PREVIEW));
        when(snapshots.saveDefinition()).thenReturn(Map.of("name", McpContentDraftSnapshots.SAVE));
        Map<String, Object> list = Map.of("name", McpMediaObservationTools.LIST);
        Map<String, Object> record = Map.of("name", McpMediaObservationTools.RECORD);
        Map<String, Object> memory = Map.of("name", "memory_remember");
        when(observations.listDefinition()).thenReturn(list);
        when(observations.recordDefinition()).thenReturn(record);
        when(remember.definition()).thenReturn(memory);
        when(properties.current()).thenReturn(settings(20), settings(40));
        var catalog = new McpToolCatalog(properties, remember, observations, drafts, snapshots,
            new McpApprovalResumeTool(mock(ApprovalResumes.class)),
            new McpFileSpaceTools(null, null, null),
            new McpConnectorListTool(mock(ConnectorListing.class)),
            new McpTaskTools(mock(TaskRequests.class), new ServiceTimeProperties("Asia/Seoul")),
            new McpFollowUpTools(null, null, null, null, null, null, null, new ServiceTimeProperties("Asia/Seoul")),
            new McpMemoryForgetTool(null, null, null, null),
            new McpKnowledgeTools(null, null, null, null),
            new McpConnectorAttachTool(mock(ConnectorAttachRequests.class)),
            new McpServiceConnectTool(null, null, null, null, null, null), new McpBrowserTurnWaitTool(null, null),
            new McpTaskKnowledgeRead(null, null, null, null), new McpTaskKnowledgeWrites(null, null, null, null, null));

        var first = catalog.tools();
        assertThat(first).extracting(tool -> tool.get("name"))
            .doesNotHaveDuplicates()
            .containsExactly("memory_read", "artifact_write", "agent_list", "agent_delegate", "agent_delegate_steps", "agent_status",
                "agent_stop", "agent_report", "ask_user", "follow_up_propose", McpMediaObservationTools.LIST, McpMediaObservationTools.RECORD,
                McpContentDraftTools.WRITE, McpContentDraftTools.READ, McpContentDraftTools.IMAGE, McpContentDraftSnapshots.PREVIEW, McpContentDraftSnapshots.SAVE,
                McpApprovalResumeTool.NAME, McpFileSpaceTools.PUT, McpConnectorListTool.NAME, "memory_remember",
                "memory_search", McpTaskTools.LIST, McpTaskTools.CREATE, McpTaskTools.UPDATE, McpTaskTools.SET_STATE,
                McpTaskTools.DELETE, McpFollowUpTools.LIST, McpFollowUpTools.DONE, McpMemoryForgetTool.NAME, McpConnectorAttachTool.NAME,
                McpServiceConnectTool.NAME, McpBrowserTurnWaitTool.NAME,
                McpBrowserTabTools.TABS, McpBrowserTabTools.READ, McpBrowserTabTools.SCREENSHOT, McpBrowserTabTools.CLOSE, McpBrowserTabTools.OPEN,
                McpBrowserTabTools.CLICK, McpBrowserTabTools.ACT, McpKnowledgeTools.WRITE, McpKnowledgeTools.ARCHIVE, McpTaskKnowledgeRead.NAME,
                McpTaskKnowledgeWrites.WRITE, McpTaskKnowledgeWrites.RESULT);
        assertThat(first).contains(list, record, memory);
        assertThat(description(first, McpTaskTools.CREATE)).contains("시각은 Asia/Seoul 기준이고");
        assertThat(description(first, "agent_delegate"))
            .contains("승인 전에 확인할 수 없는 값은 준비를 시작하는 조건으로 붙이지 않는다",
                "최종 가격 판단과 결제는 사용자가 한다",
                "task 에 확인받는 방법(승인 카드, 넘기기 카드)을 정해 적지 않는다",
                "그 질문을 선택 카드로 묻고, 답을 받으면 그 답을 붙여 같은 에이전트에게 이어서 맡긴다");
        assertThat(description(first, "agent_status"))
            .contains("결과는 끝나면 자동으로 전달되므로 기다리려고 반복해서 부르지 않는다. 사용자가 진행 상황을 묻거나 맡긴 일을 고치려 할 때 한 번 부른다.")
            .endsWith("먼저 살펴보기에서는 execution_id 와 wait_seconds 로 끝나기를 기다린다(최대 20초).");
        assertThat(description(catalog.tools(), "agent_status")).endsWith("먼저 살펴보기에서는 execution_id 와 wait_seconds 로 끝나기를 기다린다(최대 40초).");
    }


    @Test
    @DisplayName("맡김 대기 상한이 0 이면 기다리지 않는다는 설명이고, 아니면 그 초까지 기다려 결과를 함께 준다는 설명이다")
    @SuppressWarnings("unchecked")
    void describesDelegateWaitFromCurrentSetting() {
        LiveProperties<DelegationProperties> properties = mock(LiveProperties.class);
        when(properties.current()).thenReturn(settings(20), settings(20, Duration.ofMinutes(2)));
        var catalog = catalog(properties);

        assertThat(description(catalog.tools(), "agent_delegate")).contains("끝날 때까지 기다리지 않는다.");
        assertThat(description(catalog.tools(), "agent_delegate"))
            .contains("최대 120초까지 결과를 기다려 output 으로 함께 돌려주므로")
            .contains("status 가 끝나지 않은 상태면 note 를 따른다.");
    }


    @Test
    @DisplayName("모든 도구는 모델에게 서명 인자를 노출하지 않고 실행 맥락을 허용한다")
    @SuppressWarnings("unchecked")
    void allowsRuntimeContextForEveryTool() {
        LiveProperties<DelegationProperties> properties = mock(LiveProperties.class);
        when(properties.current()).thenReturn(settings(20));
        var catalog = catalog(properties);

        assertThat(catalog.tools()).allSatisfy(tool -> {
            assertThat(tool.get("inputSchema")).isInstanceOf(Map.class);
            var schema = (Map<String, Object>)tool.get("inputSchema");
            assertThat(schema).as("%s의 루트 스키마", tool.get("name"))
                .doesNotContainKey("additionalProperties");
            assertThat((Map<String, Object>)schema.get("properties")).doesNotContainKey("_fos_ctx");
            assertThat((List<String>)schema.getOrDefault("required", List.of())).doesNotContain("_fos_ctx");
        });
    }


    @Test
    @DisplayName("계획 카드 설정이 꺼지면 맡기기 도구 정의가 지금과 같고, 켜지면 preview 와 질문 칸이 생기며 단계의 agent_code 가 필수가 아니다")
    @SuppressWarnings("unchecked")
    void addsPlanArgumentsOnlyWhenPlanPreviewIsOn() {
        DelegationProperties off = settings(20);
        DelegationProperties on = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO,
            Duration.ofSeconds(30), 4, 20_000, true);
        LiveProperties<DelegationProperties> properties = mock(LiveProperties.class);
        when(properties.current()).thenReturn(off, on);
        var catalog = catalog(properties);

        List<Map<String, Object>> plain = catalog.tools();
        List<Map<String, Object>> planned = catalog.tools();

        Map<String, Object> plainSteps = schema(plain, "agent_delegate_steps");
        assertThat((Map<String, Object>)plainSteps.get("properties")).doesNotContainKey("preview").doesNotContainKey("questions");
        assertThat((List<String>)stepItems(plainSteps).get("required")).contains("agent_code");
        assertThat((Map<String, Object>)schema(plain, "agent_stop").get("properties")).doesNotContainKey("work_id");
        assertThat(description(plain, "agent_delegate_steps")).doesNotContain("계획 카드");

        Map<String, Object> plannedSteps = schema(planned, "agent_delegate_steps");
        assertThat((Map<String, Object>)plannedSteps.get("properties")).containsKeys("preview", "questions", "known", "login_check");
        assertThat((List<String>)stepItems(plannedSteps).get("required")).doesNotContain("agent_code");
        assertThat((Map<String, Object>)stepItems(plannedSteps).get("properties")).containsKey("summary");
        assertThat((Map<String, Object>)schema(planned, "agent_stop").get("properties")).containsKey("work_id");
        assertThat(description(planned, "agent_delegate_steps")).contains("계획 카드").contains("이대로 시작");
        assertThat(description(planned, "agent_delegate")).contains("preview 로 계획을 먼저 보인다");
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema(List<Map<String, Object>> definitions, String name) {
        return definitions.stream().filter(tool -> name.equals(tool.get("name")))
            .map(tool -> (Map<String, Object>)tool.get("inputSchema")).findFirst().orElseThrow();
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object> stepItems(Map<String, Object> schema) {
        return (Map<String, Object>)((Map<String, Object>)((Map<String, Object>)schema.get("properties")).get("steps")).get("items");
    }


    private static McpToolCatalog catalog(LiveProperties<DelegationProperties> properties) {
        return new McpToolCatalog(properties,
            new McpMemoryRemember(null, null, null, null),
            new McpMediaObservationTools(null, null, null, null, null),
            new McpContentDraftTools(null, null, null, null, null),
            new McpContentDraftSnapshots(null, null, null, null),
            new McpApprovalResumeTool(mock(ApprovalResumes.class)),
            new McpFileSpaceTools(null, null, null),
            new McpConnectorListTool(mock(ConnectorListing.class)),
            new McpTaskTools(mock(TaskRequests.class), new ServiceTimeProperties("Asia/Seoul")),
            new McpFollowUpTools(null, null, null, null, null, null, null, new ServiceTimeProperties("Asia/Seoul")),
            new McpMemoryForgetTool(null, null, null, null),
            new McpKnowledgeTools(null, null, null, null),
            new McpConnectorAttachTool(mock(ConnectorAttachRequests.class)),
            new McpServiceConnectTool(null, null, null, null, null, null), new McpBrowserTurnWaitTool(null, null),
            new McpTaskKnowledgeRead(null, null, null, null), new McpTaskKnowledgeWrites(null, null, null, null, null));
    }


    private static String description(List<Map<String, Object>> definitions) {
        return description(definitions, "agent_status");
    }


    private static String description(List<Map<String, Object>> definitions, String name) {
        return definitions.stream().filter(tool -> name.equals(tool.get("name")))
            .map(tool -> (String)tool.get("description")).findFirst().orElseThrow();
    }


    private static DelegationProperties settings(int waitSeconds) {
        return settings(waitSeconds, Duration.ZERO);
    }


    private static DelegationProperties settings(int waitSeconds, Duration delegateWait) {
        return new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(waitSeconds), delegateWait);
    }
}
