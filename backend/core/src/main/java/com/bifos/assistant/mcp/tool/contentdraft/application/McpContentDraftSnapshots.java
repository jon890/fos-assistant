package com.bifos.assistant.mcp.tool.contentdraft.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftInputReader;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftSaveRequests;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshots;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 기존 원고의 불변 preview 를 만들고 그 snapshot 의 임시저장을 승인 카드 없이 시작한다. */
@Service
@RequiredArgsConstructor
public class McpContentDraftSnapshots {
    public static final String PREVIEW = "content_draft_preview";
    public static final String SAVE = "content_draft_save";
    private final ContentDraftSnapshots snapshots;
    private final ContentDraftSaveRequests saves;
    private final ContentDraftBindingAccess bindings;
    private final McpContentDraftTools drafts;


    /**
     * @param bindingId 생략하면 null. 요청자 에이전트의 snapshot 지원 바인딩이 정확히 하나일 때만 그것을 쓴다. 지정한 번호도
     * 같은 에이전트·요청자 범위인지 preview 가 검사한다
     */
    public Map<String, Object> preview(McpCaller caller, UUID draftId, long revision, Long bindingId) {
        return drafts.guarded(caller, () -> {
            var origin = caller.originExecution();
            Long binding = bindingId == null ? bindings.soleSnapshotBinding(caller.user(), origin.agentId()) : bindingId;
            return snapshots.preview(caller.user(), origin.conversationId(), draftId, revision, binding, origin.id());
        });
    }


    /** 같은 snapshot 의 재호출은 앞의 job 을 돌려주며 시작한 저장을 다시 시작하지 않는다. */
    public Map<String, Object> save(McpCaller caller, UUID snapshotId) {
        return drafts.guarded(caller, SAVE, () -> saves.save(caller.user(), caller.originExecution().id(), snapshotId));
    }


    public McpToolDeclaration previewDeclaration() {
        return new McpToolDeclaration(PREVIEW, "Compile a draft revision into a fixed preview for saving to a connected service.",
            "현재 대화의 원고 revision 을 연결한 서비스의 임시저장용으로 컴파일해 바뀌지 않는 preview 를 만든다. "
                + "결과의 preview 와 포함한 사진 assetIds, 빠진 사진 omittedAssetIds 를 사용자에게 그대로 알린다. 모든 사진을 썼다고 말하지 않는다. "
                + "bindingId 는 생략한다. 원고 저장을 지원하는 연결이 여럿이라는 오류를 받았을 때만 지정한다.",
            object(Map.of("draftId", uuid(), "revision", positive(ContentDraftInputReader.MAX_REVISION),
                "bindingId", positive(Long.MAX_VALUE)), List.of("draftId", "revision")));
    }


    public McpToolDeclaration saveDeclaration() {
        return new McpToolDeclaration(SAVE, "Start saving a draft preview to the connected service as a draft.",
            "content_draft_preview 로 만든 snapshot 의 임시저장을 바로 시작한다. 승인 카드는 없다. 사용자가 저장을 부탁했으면 다시 확인받지 않고, 저장할 원고가 분명하지 않을 때만 묻는다. "
                + "결과는 시작한 상태일 뿐이다. status 가 SUCCEEDED 가 아니면 저장했다고 말하지 않고 대화의 임시저장 카드에 결과가 보인다고 알린다. PREVIEW_READY 는 브라우저 차례를 기다리는 것이다. "
                + "같은 snapshotId 를 다시 보내면 앞의 저장 상태를 돌려주며 저장을 두 번 하지 않는다. 원고를 고쳤으면 새 preview 를 만든다.",
            object(Map.of("snapshotId", uuid()), List.of("snapshotId")),
            McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    private static Map<String, Object> uuid() {
        return Map.of("type", "string", "format", "uuid", "pattern", "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    }


    private static Map<String, Object> positive(long max) {
        return Map.of("type", "integer", "minimum", 1, "maximum", max);
    }


    private static LinkedHashMap<String, Object> object(Map<String, Object> properties, List<String> required) {
        return new LinkedHashMap<>(Map.of("type", "object", "additionalProperties", false, "properties", properties, "required", required));
    }
}
