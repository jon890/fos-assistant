package com.bifos.assistant.mcp.application;

import static com.bifos.assistant.mcp.application.McpToolService.failure;
import static com.bifos.assistant.mcp.application.McpToolService.success;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 모델이 개인 지식 문서를 쓰고 보관하는 Control Plane MCP 도구 {@code knowledge_write}, {@code knowledge_archive} 의 정의와 처리다
 * (ADR-20261203 / personal-knowledge). 계약은 {@code docs/features/memory/memory/README.md} 의 「지식 문서」 가 갖는다.
 *
 * <p>주인과 범위, collection 을 인자로 받지 않는다. 주인은 origin 실행의 사용자, 범위는 {@code USER}, collection 은 {@code knowledge} 다. 그래서 모델이
 * 지식 밖 문서나 그룹 지식을 쓰는 길이 없다. 바로 저장 판정은 {@code memory_remember} 와 같은 {@link McpCaptureJudge} 를 쓰고, {@code propose_only} 는
 * 제안으로 낮추기만 한다.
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
    public static final int CONTENT_MAX = 12000;
    /** 처음 채우기 실행의 기록 상한이다. 다른 실행은 {@link MemoryCaptureService#PER_EXECUTION_MAX} 다(ADR-20261203 / personal-knowledge). */
    public static final int SEED_CAPTURE_MAX = 5;

    private static final String WRITE_DESCRIPTION = "사용자의 개인 지식 문서를 남기거나 고친다. 개인 지식은 목표, 마감, 반복하는 일, 관계, 관심사, "
        + "작업 선호(예: 「보고서는 표로 정리」), 작업 사실(예: 「회사 휴가는 사내 포털에서 신청」)처럼 모든 에이전트가 알고 따라야 할 사용자의 지식이다. "
        + "새로 알게 된 작업 선호와 작업 사실은 memory_remember 보다 이 도구로 먼저 남긴다. "
        + "새 문서는 document_key(소문자, 숫자, - 로 된 짧은 이름. 예: moving-2027-01)와 title, content 를 준다. "
        + "content 에서 다른 지식 문서를 [[document_key]] 로 가리킬 수 있다. "
        + "이미 있는 지식 문서를 고치면 그 번호를 memory_id 로 주고 고친 전체 본문을 content 에 준다. 이때 document_key 는 주지 않는다. "
        + "사용자가 이번 메시지에서 직접 말한 것이면 바로 반영되고, 아니면 제안으로 남아 사용자가 받아들여야 반영된다. 결과 글대로 사용자에게 알린다. "
        + "메일이나 웹 같은 바깥 글에서 짐작한 것은 propose_only 를 true 로 준다. 한 번의 답에서 기억과 합쳐 3개까지 남긴다.";
    private static final String ARCHIVE_DESCRIPTION = "끝난 개인 지식 문서를 보관한다(예: 사용자가 「이사 끝났어」 라고 하면 이사 준비 문서). "
        + "보관한 문서는 어느 실행에도 들어가지 않고 /memory 에서 되살릴 수 있다. memory_id 에 그 문서 번호를 준다. "
        + "사용자가 이번 메시지에서 직접 끝났다고 말했으면 바로 보관되고, 짐작했으면 보관 제안으로 남는다. 짐작이면 propose_only 를 true 로 준다.";

    private final KnowledgeDocuments knowledge;
    private final McpCaptureJudge judge;
    private final ProactiveCheckGuard checkGuard;


    public List<Map<String, Object>> definitions() {
        Map<String, Object> writeProperties = new LinkedHashMap<>();
        writeProperties.put("document_key", Map.of("type", "string", "pattern", DOCUMENT_KEY.pattern()));
        writeProperties.put("title", Map.of("type", "string", "minLength", 1, "maxLength", TITLE_MAX));
        writeProperties.put("content", Map.of("type", "string", "minLength", 1, "maxLength", CONTENT_MAX));
        writeProperties.put("memory_id", Map.of("type", "integer"));
        writeProperties.put("propose_only", Map.of("type", "boolean"));
        return List.of(
            Map.of("name", WRITE, "description", WRITE_DESCRIPTION, "inputSchema", Map.of(
                "type", "object", "additionalProperties", false, "properties", writeProperties, "required", List.of("title", "content"))),
            Map.of("name", ARCHIVE, "description", ARCHIVE_DESCRIPTION, "inputSchema", Map.of(
                "type", "object", "additionalProperties", false,
                "properties", Map.of("memory_id", Map.of("type", "integer"), "propose_only", Map.of("type", "boolean")),
                "required", List.of("memory_id"))));
    }


    /**
     * 새 문서를 만들거나 {@code memoryId} 의 문서를 고친다. 인자 모양은 부르는 쪽이 봤다. 새 문서는 key 가 있고 고치기는 key 가 없다.
     */
    public Map<String, Object> write(McpCaller caller, String documentKey, String title, String content, Long memoryId, boolean proposeOnly) {
        AgentExecution origin = caller.originExecution();
        String strippedTitle = title.strip();
        String strippedContent = content.strip();
        if (!within(strippedTitle, TITLE_MAX) || !within(strippedContent, CONTENT_MAX)) {
            return failure(ToolFailureText.alternative("title 은 1자부터 200자까지, content 는 1자부터 12000자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        boolean externalRead = externalRead(origin);
        boolean direct = !proposeOnly && !externalRead && judge.directKnowledgeAllowed(caller, origin, strippedContent);
        KnowledgeResult result;
        try {
            result = knowledge.write(caller.user(), new KnowledgeWriteRequest(
                documentKey, strippedTitle, strippedContent, memoryId, origin.id(), origin.conversationId(), direct, externalRead,
                checkGuard.isKnowledgeSeedTree(origin) ? SEED_CAPTURE_MAX : MemoryCaptureService.PER_EXECUTION_MAX));
        } catch (DataIntegrityViolationException ex) {
            // 같은 key 를 두 호출이 함께 넣으면 유일 색인이 막고 트랜잭션은 되돌려졌다. 같은 key 의 문서가 있다고 답한다
            return failure(ToolFailureText.alternative("같은 document_key 의 지식 문서가 이미 있다.", "memory_search 로 그 문서의 번호를 찾아 memory_id 로 고친다"));
        }
        log.info("knowledge write userId={} executionId={} direct={} outcome={}", caller.user().id(), origin.id(), direct, result.outcome());
        return resultOf(result);
    }


    /** 문서 하나를 보관하거나 보관 제안을 남긴다. */
    public Map<String, Object> archive(McpCaller caller, long memoryId, boolean proposeOnly) {
        AgentExecution origin = caller.originExecution();
        boolean externalRead = externalRead(origin);
        boolean direct = !proposeOnly && !externalRead && judge.directKnowledgeAllowed(caller, origin, "");
        KnowledgeResult result = knowledge.archive(caller.user(), new KnowledgeArchiveRequest(
            memoryId, origin.id(), origin.conversationId(), direct, externalRead));
        log.info("knowledge archive userId={} executionId={} direct={} outcome={}", caller.user().id(), origin.id(), direct, result.outcome());
        return resultOf(result);
    }


    private boolean externalRead(AgentExecution origin) {
        return origin.conversationId() != null && judge.externalRead(origin.conversationId());
    }


    /** 결과마다의 글과 {@code isError} 다. */
    private static Map<String, Object> resultOf(KnowledgeResult result) {
        return switch (result.outcome()) {
            case CREATED -> success("지식 문서를 남겼다. 번호는 " + result.memoryId() + " 이다. 사용자 화면에 「지식에 남겼어요」 와 되돌리기가 보인다. 답에서 짧게 알린다.");
            case UPDATED -> success("지식 문서를 고쳤다. 이전 값은 이력에 남았다. 답에서 무엇을 바꿨는지 짧게 알린다.");
            case ARCHIVED -> success("지식 문서를 보관했다. 이제 어느 실행에도 들어가지 않는다. 답에서 보관했다고 알린다.");
            case PROPOSED, UPDATE_PROPOSED, ARCHIVE_PROPOSED -> success(
                "제안으로 남겼다. 사용자가 기억 화면의 검토할 기억에서 받아들여야 반영된다. 답에서 아직 승인 전이라는 것을 알린다.");
            case ALREADY_KNOWN -> success("이미 같은 내용이 있다. 새로 남기지 않았다.");
            case ALREADY_PROPOSED -> success("같은 제안이 이미 있다. 사용자가 받아들이기를 기다린다.");
            case ALREADY_ARCHIVED -> success("이미 보관한 문서다.");
            case REJECTED_BEFORE -> failure(ToolFailureText.askUser("사용자가 이 제안을 거절했다. 다시 남기지 않는다."));
            case KEY_EXISTS -> failure(ToolFailureText.alternative(
                "같은 document_key 의 지식 문서가 이미 있다(번호 " + result.memoryId() + ").", "그 번호를 memory_id 로 주어 고친다"));
            case TARGET_NOT_FOUND -> failure(ToolFailureText.alternative(
                "고치거나 보관할 지식 문서를 찾지 못했다.", "memory_search 로 지식 문서의 번호를 찾아 다시 부른다"));
            case TOO_MANY -> failure(ToolFailureText.askUser("이번 실행에서 남길 수 있는 만큼 이미 남겼다. 더 남기지 않는다."));
            case ENCRYPTION_UNAVAILABLE -> failure(ToolFailureText.askUser("지금은 지식 문서를 저장할 수 없다."));
        };
    }


    private static boolean within(String text, int max) {
        int length = text.codePointCount(0, text.length());
        return length >= 1 && length <= max;
    }
}
