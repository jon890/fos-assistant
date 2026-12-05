package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 호출 시점의 설정과 각 도구 서비스의 정의를 기존 순서로 모은다. 실행 handler는 갖지 않는다. */
@Service
@RequiredArgsConstructor
public class McpToolCatalog {
    private final LiveProperties<DelegationProperties> delegationProperties;
    private final McpMemoryRemember memoryRemember;
    private final McpMediaObservationTools mediaObservations;
    private final McpContentDraftTools contentDrafts;
    private final McpContentDraftSnapshots contentSnapshots;
    private final McpApprovalResumeTool approvalResume;
    private final McpFileSpaceTools fileSpace;
    private final McpConnectorListTool connectorList;
    private final McpTaskTools taskTools;
    private final McpFollowUpTools followUpTools;
    private final McpMemoryForgetTool memoryForget;
    private final McpKnowledgeTools knowledgeTools;
    private final McpConnectorAttachTool connectorAttach;
    private final McpBrowserTabTools browserTabs;
    private final McpServiceConnectTool serviceConnect;
    private final McpTaskKnowledgeRead taskKnowledge;


    public List<Map<String, Object>> tools() {
        DelegationProperties delegation = delegationProperties.current();
        return Stream.of(List.<Map<String, Object>>of(
            Map.of(
                "name",
                "memory_read",
                "description",
                "지금 묻는 사람의 Memory 항목 본문을 번호로 읽는다. 번호는 지시문의 요약 구역이나 색인, memory_search 결과에 있다.",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "properties",
                    Map.of("id", Map.of("type", "integer")),
                    "required",
                    List.of("id"))),
            Map.of(
                "name",
                "artifact_write",
                "description",
                "대화의 결과물에 쓸 파일을 저장한다. conversation_id에는 대화 UUID, path에는 폴더 안 상대 경로를 준다. content로 html 또는 css 본문을 쓰거나 source_url로 png, jpg, jpeg, gif, webp 이미지를 가져온다. 두 방식은 하나만 쓰며 파일 하나는 5MB를 넘을 수 없다. 같은 path는 새 내용으로 바뀐다. HTML에는 title에 짧은 한국어 제목, description에 한 줄 설명을 붙인다. 사용자의 파일 공간(내 파일)에 그 제목으로 보인다.",
                "inputSchema",
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties",
                    Map.of(
                        "conversation_id", Map.of("type", "string"),
                        "path", Map.of("type", "string"),
                        "content", Map.of("type", "string"),
                        "source_url", Map.of("type", "string"),
                        "title", Map.of("type", "string"),
                        "description", Map.of("type", "string")),
                    "required", List.of("conversation_id", "path"),
                    "oneOf",
                    List.of(
                        Map.of(
                            "required",
                            List.of("content"),
                            "not",
                            Map.of("required", List.of("source_url"))),
                        Map.of(
                            "required",
                            List.of("source_url"),
                            "not",
                            Map.of("required", List.of("content")))))),
            Map.of(
                "name",
                "agent_list",
                "description",
                "지금 묻는 사람이 일을 맡길 수 있는 에이전트의 code, 이름, 한 줄 소개(description), 붙은 서비스(connectors), 스킬(skills)을 읽는다. 소개와 서비스, 스킬을 보고 맡길 에이전트를 고른다. 시킨 일의 서비스 도구가 내 도구에 없으면 다른 도구로 대신 하기 전에 이것을 불러 그 서비스가 붙은 에이전트가 있는지 본다. 비어 있는 칸은 빠진다.",
                "inputSchema",
                Map.of("type", "object", "additionalProperties", false, "properties", Map.of())),
            Map.of(
                "name",
                "agent_delegate",
                "description",
                delegateDescription(delegation),
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "additionalProperties",
                    false,
                    "properties",
                    Map.of(
                        "agent_code", Map.of("type", "string"),
                        "task", Map.of("type", "string", "minLength", 1, "maxLength", McpToolService.TASK_MAX_CHARS),
                        "with_user_message", Map.of("type", "boolean"),
                        "wait", Map.of("type", "boolean", "default", true),
                        "title", Map.of("type", "string", "maxLength", ExecutionProgress.TITLE_LIMIT)),
                    "required",
                    List.of("agent_code", "task"))),
            Map.of(
                "name",
                "agent_status",
                "description",
                "다른 에이전트에게 맡긴 실행의 지금 상태와 결과를 읽는다. execution_id 에는 agent_delegate 로 받은 번호를 넣는다. 결과는 끝나면 자동으로 전달되므로 기다리려고 반복해서 부르지 않는다. 사용자가 진행 상황을 물을 때 한 번 부른다. 먼저 살펴보기에서는 wait_seconds 로 끝나기를 기다린다(최대 "
                    + delegation.statusWaitMax().toSeconds() + "초).",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "additionalProperties",
                    false,
                    "properties",
                    Map.of(
                        "execution_id", Map.of("type", "integer"),
                        "wait_seconds", Map.of("type", "integer", "minimum", 0)),
                    "required",
                    List.of("execution_id"))),
            Map.of(
                "name",
                "agent_stop",
                "description",
                "다른 에이전트에게 맡긴 실행 하나를 멈추고 그 뒤의 상태를 돌려준다. execution_id 에는 agent_delegate 로 받은 번호를 넣는다. 그 실행이 다시 맡긴 실행은 멈추지 않는다. 이미 끝난 실행은 끝난 상태를 그대로 돌려준다. 중지를 요청했는데 아직 RUNNING 이면 stop_requested 가 true 이고, 결과는 agent_status 로 다시 읽는다. stop_requested 가 없는 RUNNING 은 멈추지 못한 것이다.",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "additionalProperties",
                    false,
                    "properties",
                    Map.of("execution_id", Map.of("type", "integer")),
                    "required",
                    List.of("execution_id"))),
            Map.of(
                "name",
                "follow_up_propose",
                "description",
                "사용자가 나중에 해야 하거나 끝나기를 기다리는 일을 할 일로 남긴다. 사용자가 이번 메시지에서 적어 달라고 직접 시켰거나"
                    + "(「할 일로 적어 둬」, 「챙겨 줘」) 예약 작업의 지시문이 적어 두라고 시킨 할 일이면 requested 를 true 로 준다. 그러면 바로 챙기는 "
                    + "할 일이 된다. 시키지 않았는데 스스로 판단한 후속 작업은 requested 없이 부른다. 그러면 제안으로 남고 사용자가 받아들여야 챙긴다. "
                    + "결과 글이 바로 챙기는지 제안인지 알려 주므로 그대로 알리고 답에 /now 링크를 붙인다. 대화에서 분명히 나온 일만 남기고, "
                    + "같은 대화에서 거절한 것은 다시 제안하지 않는다. due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다. "
                    + "isError 면 남기지 못한 것이다. 남겼다고 말하지 않는다.",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "additionalProperties",
                    false,
                    "properties",
                    Map.of(
                        "title",
                        Map.of(
                            "type",
                            "string",
                            "minLength",
                            1,
                            "maxLength",
                            FollowUpService.TITLE_MAX),
                        "due_at",
                        Map.of("type", "string"),
                        "waiting",
                        Map.of("type", "boolean"),
                        "requested",
                        Map.of("type", "boolean")),
                    "required",
                    List.of("title"))),
            mediaObservations.listDefinition(),
            mediaObservations.recordDefinition(),
            contentDrafts.writeDefinition(),
            contentDrafts.readDefinition(),
            contentDrafts.imageDefinition(),
            contentSnapshots.previewDefinition(),
            contentSnapshots.saveDefinition(),
            approvalResume.definition(),
            fileSpace.definition(),
            connectorList.definition(),
            memoryRemember.definition(),
            Map.of(
                "name", "memory_search",
                "description",
                "색인에 없는 기억도 현재 실행의 권한으로 제목과 본문에서 찾아 관련도 순으로 낸다. 결과의 id로 memory_read를 불러 본문을 읽는다. nextCursor가 있으면 cursor에 넣어 다음 페이지를 읽는다.",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "additionalProperties",
                    false,
                    "properties",
                    Map.of(
                        "query", Map.of("type", "string", "minLength", 1, "maxLength", 200),
                        "limit",
                        Map.of(
                            "type", "integer", "minimum", 1, "maximum", 50,
                            "default", 10),
                        "cursor", Map.of("type", "string", "minLength", 1, "maxLength", 200)),
                    "required",
                    List.of("query")))),
            taskTools.definitions(), followUpTools.definitions(),
            List.of(memoryForget.definition(), connectorAttach.definition(), serviceConnect.definition()), browserTabs.definitions(),
            knowledgeTools.definitions(), List.of(taskKnowledge.definition()))
            .flatMap(List::stream)
            .map(McpToolCatalog::allowRuntimeContext).toList();
    }


    private static Map<String, Object> allowRuntimeContext(Map<String, Object> tool) {
        if (!(tool.get("inputSchema") instanceof Map<?, ?> schema)
            || !Boolean.FALSE.equals(schema.get("additionalProperties"))) {
            return tool;
        }
        // fos-ctx가 붙이는 서명 인자를 Hermes가 도구 호출 전에 거절하지 않게 한다.
        var inputSchema = new LinkedHashMap<>(schema);
        inputSchema.remove("additionalProperties");
        var definition = new LinkedHashMap<>(tool);
        definition.put("inputSchema", inputSchema);
        return definition;
    }


    /** 기다림 상한이 0 이면 지금 설명, 아니면 그 초까지 기다려 결과를 함께 돌려준다는 설명이다(ADR-20261121 / delegate-wait). */
    private static String delegateDescription(DelegationProperties delegation) {
        String target = "agent_code 에는 agent_list 나 지시문의 「맡길 수 있는 에이전트」 구역에서 받은 code 를, task 에는 그 에이전트에게 줄 지시를 넣는다. "
            + "구매를 맡길 때 결제 금액처럼 승인 전에 확인할 수 없는 값은 준비를 시작하는 조건으로 붙이지 않는다. "
            + "사용자가 정한 예산은 카드와 주문서를 확인할 때 알려 주고, 최종 가격 판단과 결제는 사용자가 한다. "
            + "task 에 확인받는 방법(승인 카드, 넘기기 카드)을 정해 적지 않는다. 언제 무엇으로 확인받을지는 맡은 에이전트의 스킬과 도구가 정한다. "
            + "맡긴 일의 결과가 사용자에게 물을 것으로 끝나면 그 질문을 선택 카드로 묻고, 답을 받으면 그 답을 붙여 같은 에이전트에게 이어서 맡긴다. "
            + "바로 답해야 하는 동안 맡긴 일을 계속 진행하게 하려면 wait 를 false 로 준다. 실행 번호만 바로 돌아온다. "
            + "title 에는 맡긴 일 카드에 보일 짧은 작업 이름(예: 구매를 맡길 때 「두유 주문」, " + ExecutionProgress.TITLE_LIMIT + "자까지)을 줄 수 있다. 없으면 카드는 맡은 에이전트 이름을 보인다. "
            + "사용자가 붙여 넣은 글을 근거나 원문으로 넘길 때는 task 에 옮겨 적거나 요약하지 말고 with_user_message 를 true 로 켠다. "
            + "그러면 이번 사용자 메시지가 원문 그대로 파일로 저장되고 그 경로가 맡은 에이전트에게 간다. 요청자의 비공개 에이전트에게만 쓸 수 있다. ";
        long waitSeconds = delegation.delegateWaitMax().toSeconds();
        if (waitSeconds <= 0) {
            return "다른 에이전트에게 일을 맡기고 실행 번호를 바로 돌려받는다. 끝날 때까지 기다리지 않는다. " + target
                + "맡긴 뒤 남은 일을 계속하고, 할 일이 끝나면 맡긴 일을 알리고 답을 마친다. 맡긴 일이 끝나면 그 결과가 이 대화의 다음 차례에 자동으로 전달된다.";
        }
        return "다른 에이전트에게 일을 맡긴다. 대화에서는 최대 " + waitSeconds + "초까지 결과를 기다려 output 으로 함께 돌려주므로, 결과가 오면 그것으로 답한다. "
            + "status 가 RUNNING 이면 note 를 따른다. " + target
            + "맡긴 일이 그때까지 끝나지 않으면 그 결과는 이 대화의 다음 차례에 자동으로 전달된다.";
    }
}
