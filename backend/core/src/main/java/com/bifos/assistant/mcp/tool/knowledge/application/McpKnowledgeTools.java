package com.bifos.assistant.mcp.tool.knowledge.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.McpSimilarTopics;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import static com.bifos.assistant.mcp.application.McpToolService.failure;
import static com.bifos.assistant.mcp.application.McpToolService.saveResult;
import static com.bifos.assistant.mcp.application.McpToolService.success;

import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.mcp.application.dto.CaptureOrigin;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import com.bifos.assistant.memory.profilehold.domain.MemoryHeldEditRefused;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 모델이 개인 지식 문서를 쓰고 보관하는 Control Plane MCP 도구 {@code knowledge_write}, {@code knowledge_archive} 의 정의와 처리다
 * (ADR-20261203 / personal-knowledge). 계약은 {@code docs/features/memory/memory/flow.md} 의 「지식 문서」 가 갖는다.
 *
 * <p>주인과 범위를 인자로 받지 않는다. 주인은 origin 실행의 사용자, 범위는 {@code USER} 다. 그래서 모델이 그룹 문서를 쓰는 길이 없다. 새 문서의 collection 은
 * 모델이 고르고 주지 않으면 {@code knowledge} 다. 그 실행이 받지 않는 collection 은 거절한다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「모델이 영역을 고르는 길(PR1)」). 출처와 상관없이 바로 쓰고, 출처 표시는 {@code memory_remember} 와 같은 {@link McpCaptureJudge} 로
 * 정한다(ADR-20261204 / memory-auto-save). 옛 인자 {@code propose_only} 는 부르는 쪽이 받고 버린다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class McpKnowledgeTools {
    public static final String WRITE = "knowledge_write";
    public static final String ARCHIVE = "knowledge_archive";
    /** 문서 key 의 모양이다. 문서 API(ADR-057)와 같다. */
    public static final Pattern DOCUMENT_KEY = Pattern.compile("[a-z0-9][a-z0-9-]{0,127}");
    public static final int TITLE_MAX = 200;
    /** 본문 길이 상한이다. 문서 API 와 같다. */
    public static final int CONTENT_MAX = MemoryHeldRevisions.KNOWLEDGE_CONTENT_MAX;
    /** {@code replaces} 에 줄 수 있는 번호 수의 상한이다. {@code memory_remember} 와 같다. */
    public static final int REPLACES_MAX = 10;

    private static final String WRITE_DESCRIPTION = "사용자의 개인 지식 문서와 영역별 이슈 문서를 남기거나 고친다. 사용자 승인 없이 바로 반영된다. "
        + "개인 지식은 목표, 마감, 반복하는 일, 진행 중인 일, 모든 일에 걸리는 작업 스타일(예: 「보고서는 표로 정리」)을 담는다. "
        + "새로 알게 된 작업 스타일은 memory_remember 보다 이 도구로 먼저 남긴다. 남기지 않을 것과 비밀값의 기준은 memory_remember 와 같다. "
        + "새 문서는 document_key(소문자, 숫자, - 로 된 짧은 이름. 예: moving-2027-01)와 title, content 를 준다. "
        + "summary 에는 매 대화에 늘 보일 한 줄 요약을 200자까지 쓴다(예: 「1월 15일 이사, 짐 정리 중」). 고칠 때 주지 않으면 지금 요약을 둔다. "
        + "content 는 Markdown 문서다. 맨 위 한 줄은 문서 안 요약이고, summary 칸의 매 대화 요약과 다르다. 그 아래에는 ## 짧은 절 제목과 절마다 - 항목을 둔다. "
        + "항목 하나에 정보 하나이고, 한 항목은 한 줄로 짧게 쓴다. 순서가 있는 절차는 번호 목록이다. "
        + "강조는 꼭 필요한 낱말에만 ** 를 쓴다. 쉼표나 가운뎃점으로 여러 정보를 한 문장에 붙이지 않는다. 표는 비교가 필요할 때만 쓴다. "
        + "기존 문서를 고칠 때도 이 형식으로 다시 쓴다. 옛 사실은 빠뜨리지 않는다. "
        + "예:\n1월 이사\n\n## 일정\n- 1월 15일에 이사한다. "
        + "content 에서 다른 지식 문서나 기억을 [[document_key]] 로 가리킬 수 있다. "
        + "이미 있는 지식 문서를 고치면 그 번호를 memory_id 로 주고 고친 전체 본문을 content 에 준다. 이때 document_key 는 주지 않는다. "
        + "collection 에는 문서를 둘 영역의 key 를 준다. 지시문의 받는 기억 영역 가운데 주제에 맞는 것을 고르고, 주지 않으면 개인 지식(knowledge)이다. "
        + "건강, 재무처럼 상태가 바뀌는 이슈는 그 영역에 이슈마다 문서 하나로 두고, 새 소식이 오면 새 문서를 만들지 않고 그 문서를 memory_id 로 고친다. "
        + MemoryKindArguments.KINDS_RULE
        + "사람이 화면에서 쓴 문서와 가져온 문서도 같은 방법으로 고친다. 고칠 때 collection 은 주지 않아도 된다. "
        + "같은 주제의 지식 문서 여럿을 하나로 합치려면 새 문서를 만들며 옛 문서 번호를 replaces 에 준다. 옛 문서는 지워지고 새 문서가 대신한다. "
        + "옛 문서의 document_key 를 그대로 쓰면 새 문서가 그 key 를 넘겨받는다. "
        + "새 문서를 만들려는데 비슷한 주제가 이미 있으면 status=similar_found 와 그 번호가 돌아온다. 같은 주제면 그 번호로 고치고, 다른 주제면 같은 호출을 다시 부른다. "
        + "부를 이름, 말투, 사는 곳과 시간대, 본인의 생일과 기념일, 지금의 직업과 회사는 남기지 않고 user_profile_update 로 쓴다. 그런 글이면 status=profile_field 가 돌아온다. "
        + McpMemoryRemember.SAVE_RULE;
    private static final String ARCHIVE_DESCRIPTION = "끝난 일이나 더 쓰지 않을 개인 지식 문서나 기억을 보관한다(예: 사용자가 「이사 끝났어」 라고 하면 이사 준비 문서). "
        + "바로 보관된다. 보관한 것은 어느 실행에도 들어가지 않고 /memory 에서 되살릴 수 있다. memory_id 에 그 번호를 준다.";

    private static final ToolFailureText ENCRYPTION_UNAVAILABLE = ToolFailureText.askUser("지금은 지식 문서를 저장할 수 없다.");
    private static final ToolFailureText DAILY_LIMIT = ToolFailureText.askUser("오늘 정리의 상한에 닿았다. 남은 합치기와 보관은 다음 날 이어서 한다.");

    private final KnowledgeDocuments knowledge;
    private final MemoryService memories;
    private final McpSimilarTopics similarTopics;
    private final McpCaptureJudge judge;


    public List<McpToolDeclaration> declarations() {
        Map<String, Object> writeProperties = new LinkedHashMap<>();
        writeProperties.put("document_key", Map.of("type", "string", "pattern", DOCUMENT_KEY.pattern()));
        writeProperties.put("title", Map.of("type", "string", "minLength", 1, "maxLength", TITLE_MAX));
        writeProperties.put("content", Map.of("type", "string", "minLength", 1, "maxLength", CONTENT_MAX));
        writeProperties.put("summary", Map.of("type", "string", "maxLength", Memory.SUMMARY_MAX));
        writeProperties.put("memory_id", Map.of("type", "integer"));
        writeProperties.put("collection", Map.of("type", "string"));
        writeProperties.put(MemoryKindArguments.FIELD, MemoryKindArguments.schema(1));
        writeProperties.put("replaces", Map.of(
            "type", "array", "items", Map.of("type", "integer"), "minItems", 1, "maxItems", REPLACES_MAX, "uniqueItems", true));
        return List.of(
            new McpToolDeclaration(WRITE, "Write, update, or merge a personal document of the user in a chosen memory area.", WRITE_DESCRIPTION, Map.of(
                "type", "object", "additionalProperties", false, "properties", writeProperties, "required", List.of("title", "content")),
                McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE),
            new McpToolDeclaration(ARCHIVE, "Archive a knowledge document or memory so it can be restored later.", ARCHIVE_DESCRIPTION, Map.of(
                "type", "object", "additionalProperties", false,
                "properties", Map.of("memory_id", Map.of("type", "integer")),
                "required", List.of("memory_id")),
                McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB));
    }


    /**
     * 새 문서를 만들거나 {@code memoryId} 의 문서를 고친다. 인자 모양은 부르는 쪽이 봤다. 새 문서는 key 가 있고 고치기는 key 가 없다.
     *
     * @param replaces 새 문서가 합쳐 대신할 옛 문서 번호. 합치기가 아니면 빈 목록이다
     * @param collection 새 문서를 둘 collection. 주지 않았으면 null 이고 개인 지식이다
     * @param kinds 붙일 커리어 종류. 주지 않았으면 null 이고 지금 종류를 둔다
     */
    public Map<String, Object> write(
        McpCaller caller, String documentKey, String title, String content, String summary, Long memoryId, List<Long> replaces,
        String collection, MemoryKinds kinds) {
        AgentExecution origin = caller.originExecution();
        String strippedTitle = title.strip();
        String strippedContent = content.strip();
        if (!within(strippedTitle, TITLE_MAX) || !within(strippedContent, CONTENT_MAX)) {
            return invalid(ToolFailureText.alternative("title 은 1자부터 200자까지, content 는 1자부터 12000자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        String strippedSummary = summary == null ? null : summary.strip();
        if (strippedSummary != null && strippedSummary.codePointCount(0, strippedSummary.length()) > Memory.SUMMARY_MAX) {
            return invalid(ToolFailureText.alternative("summary 는 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        if (collection != null && !MemoryPlacement.isCollectionKey(collection)) {
            return invalid(ToolFailureText.alternative("collection 은 소문자로 시작하는 key 다.", "받는 기억 영역 가운데 골라 다시 부른다"));
        }
        if (memoryId == null && MemoryTopics.reservedKey(documentKey)) {
            return invalid(ToolFailureText.alternative("memory- 로 시작하는 document_key 는 기억 몫이다.", "다른 document_key 로 다시 부른다"));
        }
        // 새 문서면 비슷한 주제가 있는지 먼저 본다. 기억과 지식 문서를 함께 본다. 합치기는 이미 대상을 골랐으므로 보지 않는다(스펙 DECISION15)
        // 번호로 고치기는 사용자 프로필 칸과만 본다(사용자 프로필 설계 「기억 저장 기준의 변경(PR1)」)
        if (!caller.organizing()) {
            Optional<Map<String, Object>> similar = memoryId == null && replaces.isEmpty()
                ? similarTopics.refuse(caller, caller.memoryAccess(memories::accessOf), documentKey, strippedTitle, strippedSummary, strippedContent)
                : memoryId != null ? similarTopics.refuseProfileField(caller, strippedTitle, strippedSummary, strippedContent) : Optional.empty();
            if (similar.isPresent()) {
                return similar.get();
            }
        }
        // 하루 정리 트리는 그 실행이 아니라 옮기는 제안과 합치는 옛 문서의 출처를 남긴다(설계 「하루 정리(PR2)」 의 쓰기)
        CaptureOrigin source = caller.organizing() ? judge.organizeOriginOf(caller, replaces) : judge.originOf(caller, origin);
        KnowledgeResult result;
        try {
            result = knowledge.write(caller.user(), caller.memoryAccess(memories::accessOf), new KnowledgeWriteRequest(
                documentKey, strippedTitle, strippedContent, memoryId, origin.id(), origin.conversationId(), source.externalRead(),
                source.marks(), strippedSummary, replaces, collection, kinds), judge.organizeScopeOf(caller));
        } catch (MemoryHeldEditRefused refused) {
            return saveResult(MemorySaveStatus.HELD, failure(McpMemoryRemember.heldFailure(refused)));
        } catch (DataIntegrityViolationException ex) {
            // 같은 key 를 두 호출이 함께 넣으면 유일 색인이 막고 트랜잭션은 되돌려졌다. 같은 key 의 문서가 있다고 답한다
            return saveResult(MemorySaveStatus.KEY_EXISTS, failure(ToolFailureText.alternative(
                "같은 document_key 의 지식 문서가 이미 있다.", "memory_search 로 그 문서의 번호를 찾아 memory_id 로 고친다")));
        }
        log.info("knowledge write userId={} executionId={} outcome={}", caller.user().id(), origin.id(), result.outcome());
        return saveResult(statusOf(result.outcome()), result.memoryId(), result.kinds().keys(), result.notReplaced(), writeResult(result));
    }


    /** 이 쓰기가 예매와 딸린 기록의 묶음만 바꾸는가. 새 문서면 key 의 앞머리로, 고치기면 요청자의 묶음 번호인지로 본다. */
    public boolean writesLinkedRecord(McpCaller caller, String documentKey, Long memoryId) {
        return memoryId == null ? MemoryTopics.linkedRecord(documentKey) : knowledge.ownsLinkedRecord(caller.user(), memoryId);
    }


    /** 문서 하나를 보관한다. */
    public Map<String, Object> archive(McpCaller caller, long memoryId) {
        AgentExecution origin = caller.originExecution();
        KnowledgeResult result = knowledge.archive(caller.user(), caller.memoryAccess(memories::accessOf), new KnowledgeArchiveRequest(
            memoryId, origin.id(), origin.conversationId(), origin.conversationId() != null && judge.externalRead(origin.conversationId())),
            judge.organizeScopeOf(caller));
        log.info("knowledge archive userId={} executionId={} outcome={}", caller.user().id(), origin.id(), result.outcome());
        return archiveResult(result);
    }


    /**
     * 쓰기 결과마다의 저장 여부와 상태다. 결과를 더하고 짝을 빠뜨리면 컴파일되지 않는다. 보관만 내는 결과는 쓰기에서 나올 수 없다.
     */
    public static MemorySaveStatus statusOf(Outcome outcome) {
        return switch (outcome) {
            case CREATED -> MemorySaveStatus.CREATED;
            case UPDATED, UPDATED_HELD -> MemorySaveStatus.UPDATED;
            case KINDS_UPDATED -> MemorySaveStatus.KINDS_UPDATED;
            case ALREADY_KNOWN -> MemorySaveStatus.ALREADY_SAVED;
            case ARCHIVED_COPY -> MemorySaveStatus.ARCHIVED_COPY;
            case SUPERSEDED_COPY -> MemorySaveStatus.SUPERSEDED_COPY;
            case WRONG_TOOL -> MemorySaveStatus.WRONG_TOOL;
            case NOT_ALLOWED, COLLECTION_NOT_ALLOWED -> MemorySaveStatus.NOT_ALLOWED;
            case LINKED_RECORD -> MemorySaveStatus.LINKED_RECORD;
            case KEY_EXISTS -> MemorySaveStatus.KEY_EXISTS;
            case KEY_FORGOTTEN -> MemorySaveStatus.KEY_FORGOTTEN;
            case TARGET_NOT_FOUND -> MemorySaveStatus.TARGET_NOT_FOUND;
            case SECRET_REFUSED -> MemorySaveStatus.SECRET_REFUSED;
            case NO_SOURCE -> MemorySaveStatus.NO_SOURCE;
            case DAILY_LIMIT -> MemorySaveStatus.LIMIT;
            case ENCRYPTION_UNAVAILABLE -> MemorySaveStatus.UNAVAILABLE;
            case ARCHIVED, ALREADY_ARCHIVED, RESTORED_KEPT -> throw new IllegalStateException("not a write outcome: " + outcome);
        };
    }


    private static Map<String, Object> invalid(ToolFailureText failure) {
        return saveResult(MemorySaveStatus.INVALID_ARGUMENTS, failure(failure));
    }


    /** 쓰기 결과마다의 글과 {@code isError} 다. 저장 여부 줄은 부르는 쪽이 앞에 붙인다. */
    private static Map<String, Object> writeResult(KnowledgeResult result) {
        return switch (result.outcome()) {
            case CREATED -> success("지식 문서를 남겼다. 사용자 화면에 「지식에 남겼어요」 와 되돌리기가 보인다. 답에서 짧게 알린다."
                + replacedText(result) + (result.assignedKey() == null ? ""
                    : " 다른 영역의 문서도 그 document_key 를 써서 새 문서의 document_key 는 " + result.assignedKey() + " 이다. 이 문서를 가리킬 때 [["
                        + result.assignedKey() + "]] 를 쓴다."));
            case UPDATED -> success("지식 문서를 고쳤다. 이전 값은 이력에 남았다. 답에서 무엇을 바꿨는지 짧게 알린다.");
            case UPDATED_HELD -> success("지식 문서를 고쳤다. 이전 값은 이력에 남았다. 답에서 무엇을 바꿨는지 짧게 알린다." + McpMemoryRemember.HELD_NOTICE);
            case KINDS_UPDATED -> success(McpMemoryRemember.KINDS_UPDATED);
            case ALREADY_KNOWN -> success("이미 같은 내용이 저장돼 있다. 새로 남기지 않았다.");
            case ARCHIVED_COPY -> success(McpMemoryRemember.ARCHIVED_COPY);
            case SUPERSEDED_COPY -> failure(McpMemoryRemember.SUPERSEDED_COPY);
            case WRONG_TOOL -> failure(ToolFailureText.alternative(
                "이 번호는 문서가 아니라 기억이다. 고치지 않았다.", "새로 만들지 않고 memory_remember 에 같은 번호를 memory_id 로 주어 고친다"));
            case NOT_ALLOWED -> failure(McpMemoryRemember.NOT_SAVED);
            case KEY_EXISTS -> result.memoryId() == null
                ? failure(ToolFailureText.alternative("같은 document_key 의 문서가 이미 있다.", "다른 document_key 로 다시 부른다"))
                : failure(ToolFailureText.alternative(
                    "같은 document_key 의 문서가 이미 있다(번호 " + result.memoryId() + ").", "그 번호를 memory_id 로 주어 고치거나 다른 document_key 로 다시 부른다"));
            case COLLECTION_NOT_ALLOWED -> failure(ToolFailureText.alternative(
                "이 에이전트가 문서를 둘 수 없는 collection 이다.", "지시문의 받는 기억 영역 가운데 골라 다시 부른다"));
            case KEY_FORGOTTEN -> failure(ToolFailureText.alternative(
                "같은 document_key 의 지식 문서를 사용자가 지웠고 아직 되돌릴 수 있다.", "다른 document_key 로 다시 부른다"));
            case TARGET_NOT_FOUND -> failure(ToolFailureText.alternative(
                "고칠 지식 문서를 찾지 못했다. 고치지 않았다.", "memory_search 로 번호를 다시 찾아 그 번호로 고친다"));
            case SECRET_REFUSED -> success(McpToolService.SECRET_REFUSED);
            case ENCRYPTION_UNAVAILABLE -> failure(ENCRYPTION_UNAVAILABLE);
            case NO_SOURCE -> failure(ToolFailureText.alternative(
                "정리에서는 새 지식 문서를 만들지 않는다.", "같은 주제의 옛 문서나 남은 제안 번호를 replaces 에 주어 합치거나 옮긴다. 깨진 연결이 있는 문서만 그 memory_id 로 바로 고친다"));
            case LINKED_RECORD -> failure(McpMemoryRemember.LINKED_RECORD_KEPT);
            case DAILY_LIMIT -> failure(DAILY_LIMIT);
            case ARCHIVED, ALREADY_ARCHIVED, RESTORED_KEPT -> throw new IllegalStateException("not a write outcome: " + result.outcome());
        };
    }


    /** 보관 결과마다의 글과 {@code isError} 다. 저장 도구가 아니므로 저장 여부 줄이 없다. */
    private static Map<String, Object> archiveResult(KnowledgeResult result) {
        return switch (result.outcome()) {
            case ARCHIVED -> success("보관했다. 이제 어느 실행에도 들어가지 않는다. 사용자 화면에 「보관했어요」 와 되돌리기가 보인다. 답에서 보관했다고 알린다.");
            case ALREADY_ARCHIVED -> success("이미 보관한 것이다.");
            case RESTORED_KEPT -> success("사람이 되살린 문서라 보관하지 않았다. 그대로 둔다.");
            case TARGET_NOT_FOUND -> failure(ToolFailureText.alternative(
                "보관할 지식 문서나 기억을 찾지 못했다.", "memory_search 로 번호를 찾아 다시 부른다"));
            case ENCRYPTION_UNAVAILABLE -> failure(ENCRYPTION_UNAVAILABLE);
            case DAILY_LIMIT -> failure(DAILY_LIMIT);
            default -> throw new IllegalStateException("not an archive outcome: " + result.outcome());
        };
    }


    /** 합치기 결과를 결과 글 끝에 붙인다. 대신하지 못한 번호는 첫 줄의 {@code not_replaced} 가 알린다. 합치기가 아니면 빈 글이다. */
    private static String replacedText(KnowledgeResult result) {
        return result.replaced().isEmpty() ? ""
            : " 옛 문서(번호 " + String.join(", ", result.replaced().stream().map(String::valueOf).toList()) + ")를 합쳐 대신했다.";
    }


    private static boolean within(String text, int max) {
        int length = text.codePointCount(0, text.length());
        return length >= 1 && length <= max;
    }
}
