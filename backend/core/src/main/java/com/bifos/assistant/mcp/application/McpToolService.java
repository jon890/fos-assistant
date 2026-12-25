package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteResult;
import com.bifos.assistant.chat.artifact.application.ArtifactWriteService;
import com.bifos.assistant.chat.artifact.domain.ArtifactSourceRejectedException;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.domain.FollowUpDueAt;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.application.dto.MemoryKindsPage;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.application.dto.MemorySearchPage;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult.Failure;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.orchestration.subtask.domain.DelegationFailureText;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@Slf4j
@RequiredArgsConstructor
public class McpToolService {
    public static final String MEMORY_READ = "memory_read";
    public static final String MEMORY_SEARCH = "memory_search";
    public static final String ARTIFACT_WRITE = "artifact_write";
    public static final String AGENT_LIST = "agent_list";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final ToolFailureText INVALID_CONTEXT = ToolFailureText.askUser("호출 맥락을 확인할 수 없습니다. 새 대화에서 다시 시도해 주세요.");
    /** 서버 쪽 실패의 다음 방법이다. 같은 호출을 다시 부르지 않는다(docs/features/agent/tool-fallback/spec.md 의 DECISION10). */
    public static final String SERVER_FAILURE_NEXT = "다른 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다";
    /** 맡긴 실행이 실패했을 때의 다음 방법이다. 다시 맡기기는 한 번이다(multi-task-card 설계 「실패한 하위 작업 다시 하기」). */
    static final String FAILED_NEXT = "까닭을 보고 방법을 고쳐 한 번만 다시 맡기거나 직접 한다. 또 실패하면 못 한 것과 까닭을 사용자에게 말한다. "
        + "브라우저로 열었을 때 사이트가 막아 멈춘 일은 그 사이트를 다시 열거나 다시 맡기지 않는다";
    private static final Set<String> SAFE_ARTIFACT_FAILURE_MESSAGES = Set.of(
        "this conversation does not exist",
        "could not store artifact",
        "artifact source download is busy",
        "artifact source download interrupted",
        "artifact source download timed out",
        "could not download artifact source",
        "artifact source host has no addresses",
        "artifact source host resolves to a non-public address",
        "could not connect to artifact source",
        "artifact source did not return success",
        "artifact source content type is invalid",
        "artifact source length is invalid",
        "artifact source length is truncated",
        "artifact source is too large",
        "artifact source URL is invalid",
        "artifact source host is not allowed");
    private static final String FOLLOW_UP_OPENED = "할 일로 적었다. 바로 챙긴다. 답에 /now 링크를 붙인다.";
    /** 이 도구의 결과를 보고 바로 답을 끝내느라 습관을 남기지 않는 일이 있어, 절을 받은 실행에만 붙인다. 남기라는 지시가 아니라 절에 맞는지 보라는 말이다. */
    private static final String NEXT_STEP_HABIT_CHECK = " 답을 쓰기 전에, 이 할 일이 앞 답에서 끝낸 일에 이어 시킨 것인지 공통 지침의 이어서 할 일 절에 비춰 본다. "
        + "해당하고 아직 남기지 않았으면 그 절대로 하고, 해당하지 않으면 그대로 답한다.";
    private static final String EXECUTION_NOT_FOUND = "실행을 찾을 수 없습니다.";
    private static final ToolFailureText NOT_ALLOWED_IN_CHECK = ToolFailureText.askUser("먼저 살펴보기에서는 쓸 수 없는 도구입니다.");
    /** 비밀값을 담은 기억 쓰기의 결과 글이다. 실패가 아니라 모델이 사용자에게 까닭을 알리게 한다(ADR-20261204 / memory-auto-save). */
    public static final String SECRET_REFUSED = "status=secret_refused. 비밀값(신분번호, 계좌와 카드 번호, 비밀번호와 PIN)은 기억하지 않는다. 저장하지 않았다. "
        + "답에서 까닭을 말하고, 로그인 정보는 외부 서비스 연결이나 브라우저의 로그인 저장에 두라고 안내한다.";
    /** {@code agent_delegate} 의 {@code task} 길이 상한. 대화 메시지 상한과 같다. */
    public static final int TASK_MAX_CHARS = 8000;

    private static final ToolFailureText DUE_AT_FORMAT = ToolFailureText.alternative(
        "due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다.", "형식에 맞게 고쳐 다시 부른다");
    private static final ToolFailureText ARTIFACT_FAILED = ToolFailureText.alternative("결과물을 저장할 수 없습니다.", SERVER_FAILURE_NEXT);

    private final MemoryService memories;
    private final QueryEmbedder queryEmbedder;
    private final ArtifactWriteService artifacts;
    private final AgentDelegationService delegations;
    private final SentTextAttachments sentTexts;
    private final DelegationWaiter waiter;
    private final AgentCapabilitiesReader capabilitiesReader;
    private final ExecutionDeliveryWriter deliveryWriter;
    private final ExecutionOutputs executionOutputs;
    /** {@code memory_read} 로 본문을 낸 항목을 그 실행의 문맥 기록 끝에 덧붙인다. */
    private final ExecutionContextSourceWriter contextSourceWriter;

    private final AgentRepository agents;
    private final AgentConnectorBindings bindings;
    private final McpFollowUpTools followUpTools;
    private final McpToolCatalog catalog;
    private final KnowledgeDocuments knowledge;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final ExecutionProgress executionProgress;


    public List<Map<String, Object>> tools() {
        return catalog.tools();
    }


    /** 그 도구를 부를 수 있는 조건이다. */
    public Set<McpToolRule> rulesOf(String toolName) {
        return catalog.rulesOf(toolName);
    }


    /**
     * 요청자를 정하지 못한 호출의 도구 결과다.
     * <p>서명 오류, profile 불일치, 부모 없음, 부모 둘 이상, 사용자 없음을 모두 이 결과 하나로 답한다(ADR-032).
     */
    public Map<String, Object> invalidContext() {
        return failure(INVALID_CONTEXT);
    }


    /** 먼저 살펴보기 트리에서 받지 않는 도구를 부른 호출의 도구 결과다. 도구는 돌리지 않는다(ADR-080). */
    public Map<String, Object> notAllowedInCheck() {
        return failure(NOT_ALLOWED_IN_CHECK);
    }


    /** 하루 정리 트리에서 기억 도구 밖의 도구를 부른 호출의 도구 결과다. 도구는 돌리지 않는다(ADR-20261204 / memory-job-runs). */
    public Map<String, Object> notAllowedInOrganize() {
        return failure(ToolFailureText.askUser("기억 정리는 기억 도구(memory_search, memory_read, memory_remember, knowledge_write, knowledge_archive)만 쓴다."));
    }


    /**
     * 하루 정리 트리에서 종류를 주거나 바꾸려 한 호출의 도구 결과다. 정리를 멈추지 않고 이어 가게 다음 일을 알린다.
     *
     * @param kindsOnly 종류만 바꾸는 도구면 참이다. 저장 도구면 거짓이고 종류를 빼고 다시 부르게 한다
     */
    public Map<String, Object> noKindsInOrganize(boolean kindsOnly) {
        return failure(kindsOnly
            ? ToolFailureText.alternative("기억 정리에서는 종류(kinds)를 바꾸지 않는다. 바꾸지 않았다.", "이 도구를 다시 부르지 않고 남은 정리를 이어 간다")
            : ToolFailureText.alternative("기억 정리에서는 종류(kinds)를 주지 않는다. 저장하지 않았다.",
                "kinds 없이 같은 호출을 다시 부른다. 합치면 옛 문서의 종류를 저절로 이어받는다"));
    }


    /** 하루 정리 트리가 새 루트 실행으로 이어지는 도구(로그인 부탁, 예약 작업 바꾸기)를 부른 호출의 도구 결과다. 도구는 돌리지 않는다. */
    public Map<String, Object> opensNoRunInOrganize() {
        return failure(ToolFailureText.alternative(
            "하루 정리는 바깥 서비스를 읽기만 한다. 로그인을 부탁하거나 예약 작업을 만들고 바꾸지 않는다.",
            "이 도구를 다시 부르지 않는다. 읽지 못한 것에 걸린 문서는 그대로 두고 기억 정리를 이어 간다"));
    }


    public Map<String, Object> memoryWriteInPromotedWork() {
        return failure(ToolFailureText.alternative("예약 작업이나 아침 브리핑에서 올라온 일은 기억을 읽기만 한다.", "기억을 쓰지 않고 일을 이어 간다. 카드 답에 저장 결과로 적힌 것 밖에는 저장하거나 고치거나 지우지 않았다고 결과에 적는다"));
    }


    /** 사람이 시작한 일의 결과를 전하는 답이 예매와 딸린 기록의 묶음 말고 다른 기억을 쓰려 한 호출의 도구 결과다. 묶음의 보관과 옛 문서 대신하기도 든다. */
    public Map<String, Object> onlyLinkedRecordInResultAnswer() {
        return failure(ToolFailureText.alternative(
            "맡긴 일의 결과를 전하는 답에서는 딸린 기록 묶음만 knowledge_write 로 새로 쓰거나 고칠 수 있다. 보관하거나 옛 문서를 대신하지 못하고, 다른 문서와 기억은 쓰지 못한다.",
            "묶음이면 replaces 없이 knowledge_write 로 쓴다. 그 밖의 것은 쓰지 않고, 일의 결과에 카드에서 저장했다고 적힌 것 밖에는 저장하거나 고치거나 지우지 않았다고 답에 적는다"));
    }


    static McpToolDeclaration memoryReadDeclaration() {
        return new McpToolDeclaration(MEMORY_READ, "Read the full body of a saved memory item by its id.",
            "지금 묻는 사람의 Memory 항목 본문을 번호로 읽는다. 번호는 지시문의 요약 구역이나 색인, memory_search 결과에 있다. "
                + "커리어 종류가 붙은 글이면 끝에 지금 종류를 한 줄로 알린다.",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("id", Map.of("type", "integer")),
                "required",
                List.of("id")),
            McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB);
    }


    public Map<String, Object> readMemory(McpCaller caller, Long id) {
        CurrentUser user = caller.user();
        try {
            MemoryAccess access = caller.memoryAccess(memories::accessOf);
            Memory memory = memories.bodyFor(user, access, id);
            // 지식 문서면 본문의 [[key]] 를 번호로 푼 줄을 덧붙인다
            String content = memories.contentOf(memory) + knowledge.appendixOf(user, access, memory)
                + (caller.organizing() ? knowledge.selfLinkOf(memory) : "") + MemoryKindArguments.lineOf(memory.kinds());
            log.info("memory read userId={} memoryId={} executionId={}", user.id(), id, caller.executionId());
            // 본문을 낸 호출만 도구 호출 id 와 함께 남긴다. 작업 과정의 「기억을 떠올렸어요」 줄이 이 줄로 제목을 붙인다
            ContextSourceRef read = new ContextSourceRef("MEMORY_READ", "memory:" + id, "INLINE", "UNKNOWN");
            contextSourceWriter.append(caller.executionId(), read, caller.context().toolCallId());
            return success(content);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_NOT_FOUND) {
                return failure(ToolFailureText.alternative("Memory 항목을 읽을 수 없습니다.", "memory_search 로 다른 항목을 찾는다"));
            }
            throw ex;
        }
    }


    static McpToolDeclaration memorySearchDeclaration() {
        return new McpToolDeclaration(MEMORY_SEARCH, "Search saved memories and documents by text, or list career documents by kind.",
            "query 와 kinds 가운데 하나만 준다. 커리어 문서(경력, 역할 선호, 지원 이력, 이력서, 공부, 면접 준비)를 모을 때는 query 없이 kinds 를 준다. "
                + "종류가 하나라도 겹치는 개인 기억과 문서를 번호가 큰 것부터 내고, 여러 종류를 한 번에 찾는다. 결과의 kinds 가 그 문서의 종류다. "
                + "query 는 색인에 없는 기억도 현재 실행의 권한으로 제목과 본문에서 찾아 관련도 순으로 낸다. 결과의 id로 memory_read를 불러 본문을 읽는다. nextCursor가 있으면 cursor에 넣어 다음 페이지를 읽는다.",
            Map.of(
                "type",
                "object",
                "additionalProperties",
                false,
                "properties",
                Map.of(
                    "query", Map.of("type", "string", "minLength", 1, "maxLength", 200),
                    MemoryKindArguments.FIELD, MemoryKindArguments.schema(1),
                    "limit",
                    Map.of(
                        "type", "integer", "minimum", 1, "maximum", 50,
                        "default", 10),
                    "cursor", Map.of("type", "string", "minLength", 1, "maxLength", 200))),
            McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB);
    }


    /** 제목만 반환한다. 본문 사용 기록은 뒤이은 성공한 memory_read가 남긴다. */
    public Map<String, Object> searchMemory(McpCaller caller, String query, int limit, MemorySearchCursor cursor) {
        // 질문 임베딩은 검색의 2초 트랜잭션 밖에서 한다. 늦거나 실패하면 키워드 점수만 쓴다
        // 키워드만으로 매긴 검색의 다음 페이지는 같은 규칙으로 잇도록 임베딩하지 않는다
        Optional<float[]> queryVector = cursor.needsQueryVector() ? queryEmbedder.embed(query) : Optional.empty();
        MemorySearchPage page = memories.searchFor(
            caller.user(), caller.memoryAccess(memories::accessOf), query, limit, cursor, queryVector);
        Map<String, Object> data = new LinkedHashMap<>();
        // 모델이 시각을 그대로 옮길 수 있어 서비스 시간대로 적는다
        data.put("items", page.items().stream().map(item -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", item.id());
            line.put("title", item.title());
            line.put("revision", item.revision());
            line.put("updatedAt", serviceTimeOf(item.updatedAt()));
            line.put("kinds", item.kinds());
            return line;
        }).toList());
        data.put("nextCursor", page.nextCursor());
        log.info(
            "memory search executionId={} resultCount={} selector={}",
            caller.executionId(),
            page.items().size(),
            page.selector());
        return success(ExternalData.wrap(JSON.writeValueAsString(data)));
    }


    private String serviceTimeOf(Instant at) {
        return at == null ? null : at.atZone(serviceTime.zone()).toOffsetDateTime().toString();
    }


    /** 종류로 찾는다. 고르는 규칙과 받는 칸은 {@code docs/features/memory/career-doc-types/design.md} 의 「종류로 찾기」 가 갖는다. 종류는 로그에 남기지 않는다. */
    public Map<String, Object> findMemoryByKinds(McpCaller caller, MemoryKinds kinds, int limit, MemoryKindsCursor cursor) {
        MemoryKindsPage page = memories.findByKinds(caller.user(), caller.memoryAccess(memories::accessOf), kinds, limit, cursor);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", page.items().stream().map(item -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", item.id());
            line.put("title", item.title());
            line.put("kinds", item.kinds());
            line.put("updatedAt", serviceTimeOf(item.updatedAt()));
            return line;
        }).toList());
        data.put("nextCursor", page.nextCursor());
        log.info("memory kinds search executionId={} resultCount={}", caller.executionId(), page.items().size());
        return success(ExternalData.wrap(JSON.writeValueAsString(data)));
    }


    static McpToolDeclaration artifactWriteDeclaration() {
        return new McpToolDeclaration(ARTIFACT_WRITE, "Write an HTML, CSS, or image file as a conversation artifact.",
            "대화의 결과물에 쓸 파일을 저장한다. conversation_id는 비우면 지금 대화에 쓴다. 다른 대화에 쓰려면 그 대화 UUID를 넣는다. path에는 폴더 안 상대 경로를 준다. content로 html 또는 css 본문을 쓰거나 source_url로 png, jpg, jpeg, gif, webp 이미지를 가져온다. 두 방식은 하나만 쓰며 파일 하나는 5MB를 넘을 수 없다. 실행 공간의 파일은 content에 본문을 넣는다. source_url에 file 주소는 넣지 않는다. 같은 path는 새 내용으로 바뀐다. HTML에는 title에 짧은 한국어 제목, description에 한 줄 설명을 붙인다. 사용자의 파일 공간(내 파일)에 그 제목으로 보인다.",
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
                "required", List.of("path"),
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
                        Map.of("required", List.of("content"))))));
    }


    public Map<String, Object> writeArtifact(McpCaller caller, ArtifactWriteRequest request) {
        CurrentUser user = caller.user();
        try {
            ArtifactWriteResult written = artifacts.write(user, request);
            return success(toJson(written));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                if (ex instanceof ArtifactSourceRejectedException rejected) {
                    log.warn(
                        "artifact source rejected userId={} executionId={} errorCode={} reason={}",
                        user.id(), caller.executionId(), ex.code(), rejected.reason());
                    // 막힌 호스트를 다른 길로 열지 않고 허용된 다른 호스트를 쓰게 한다(docs/features/agent/tool-fallback/spec.md 의 DECISION9).
                    return failure("allowed_host".equals(rejected.reason())
                        ? ToolFailureText.alternative(
                            "source_url의 호스트가 허용되지 않았습니다. 제공받은 주소는 글자 그대로 전달하세요.",
                            "허용된 이미지 호스트의 주소로 다시 부른다")
                        : ToolFailureText.alternative(
                            "source_url 주소 형식이 올바르지 않습니다. 제공받은 주소는 글자 그대로 전달하세요.",
                            "HTTPS 이미지 주소인지 확인하고 주소를 고쳐 다시 부른다"));
                }
                throw ex;
            }
            log.warn(
                "artifact write failed userId={} executionId={} exceptionClass={} errorCode={} reason={}",
                user.id(),
                caller.executionId(),
                ex.getClass().getSimpleName(),
                ex.code(),
                safeArtifactFailureMessage(ex));
            return failure(ARTIFACT_FAILED);
        } catch (RuntimeException ex) {
            log.warn(
                "artifact write failed userId={} executionId={} exceptionClass={} errorCode={} reason={}",
                user.id(),
                caller.executionId(),
                ex.getClass().getSimpleName(),
                ErrorCode.INTERNAL_ERROR,
                "unexpected artifact write failure");
            return failure(ARTIFACT_FAILED);
        }
    }


    static McpToolDeclaration agentListDeclaration() {
        return new McpToolDeclaration(AGENT_LIST, "List agents the user can delegate work to, with their connectors and skills.",
            "지금 묻는 사람이 일을 맡길 수 있는 에이전트의 code, 이름, 한 줄 소개(description), 붙은 서비스(connectors), 스킬(skills)을 읽는다. 소개와 서비스, 스킬을 보고 맡길 에이전트를 고른다. 시킨 일의 서비스 도구가 내 도구에 없으면 다른 도구로 대신 하기 전에 이것을 불러 그 서비스가 붙은 에이전트가 있는지 본다. detached_connectors 는 사용자가 그 에이전트에서 직접 떼어 지금 쓸 수 없는 서비스다. 비어 있는 칸은 빠진다.",
            Map.of("type", "object", "additionalProperties", false, "properties", Map.of()),
            McpToolRule.RETRYABLE);
    }


    /**
     * 요청자가 쓸 수 있는 에이전트를 JSON 배열로 돌려준다. {@code code}, {@code name} 에 더해 소개와 할 수 있는 일을 비어 있지 않을 때만
     * 싣는다(docs/features/agent/agent-team/spec.md 의 REQ2). 매 위임 판단에 실리므로 빈 칸을 빼 글을 줄인다. profile, 주소, 모델, 공개
     * 범위는 싣지 않는다. 플러그인이 없어진 에이전트는 맡겨도 할 수 있는 일이 없으므로 뺀다(docs/features/agent/agent-team/README.md
     * 「플러그인이 없어진 에이전트」).
     */
    public Map<String, Object> listAgents(McpCaller caller) {
        List<Agent> listable = delegations.list(caller.user());
        Map<Long, AgentCapabilities> capabilities = capabilitiesReader.read(listable);
        List<Map<String, Object>> listed = listable.stream()
            .map(agent -> Map.entry(agent, capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE)))
            .filter(entry -> !entry.getValue().connectorRemoved())
            .map(entry -> agentSummary(entry.getKey(), entry.getValue()))
            .toList();
        return success(JSON.writeValueAsString(listed));
    }


    /**
     * 맡긴 실행 하나의 상태를 JSON 글로 돌려준다.
     * <p>{@code SUCCEEDED} 는 답을, {@code FAILED} 는 오류 코드와 뜻, 멈춘 답 일부와 다음 방법을, {@code CANCELLED} 는 답이 있으면 답을 싣는다.
     * run 번호, profile, 토큰 수, 금액, 예외 문구는 싣지 않는다. 물을 수 없는 실행은 없는 실행과 같은 결과다.
     * <p>끝난 결과를 돌려주면 호출한 실행이 받은 것으로 적는다. 그 결과를 부모 대화에 다시 전하지 않기 위해서다.
     * <p>연결용 에이전트의 답은 외부 서비스의 글을 담으므로 부모 대화에 전할 때와 같이 {@code <external-data>} 로
     * 감싼다. 에이전트 행이 없는 실행도 출처를 모르므로 감싼다(ADR-049).
     * @param wait 그 실행이 끝나기를 기다릴 시간. 0 이면 곧바로 답한다. 먼저 살펴보기 트리가 아니면 기다리지 않고 상한은
     * {@link AgentDelegationService} 가 줄인다
     */
    public Map<String, Object> agentStatus(McpCaller caller, Long executionId, Duration wait) {
        return delegations
            .status(caller.user(), caller.originExecution(), executionId, wait)
            .map(execution -> {
                markDeliveredIfFinished(execution, caller.originExecution());
                return success(JSON.writeValueAsString(statusOf(execution)));
            })
            .orElseGet(() -> jsonFailure(failureBody("NOT_FOUND", EXECUTION_NOT_FOUND), ToolFailureText.askUser(EXECUTION_NOT_FOUND)));
    }


    /**
     * 맡긴 실행 하나를 멈추고 그 뒤의 상태를 {@link #agentStatus} 와 같은 모양의 JSON 글로 돌려준다.
     * <p>짧게 기다려도 아직 {@code RUNNING} 이고 이번 호출이 실제로 중지 표시를 켰거나 Hermes 에 중지를 보냈으면
     * {@code stop_requested: true} 를 더한다. run 번호가 없어 아무것도 보내지 못한 끊긴 실행은 {@code RUNNING} 만 준다.
     * 이미 끝난 실행은 멈추지 않고 끝난 상태를 준다. 물을 수 없는 실행은 없는 실행과 같은 결과다.
     */
    public Map<String, Object> agentStop(McpCaller caller, Long executionId) {
        return delegations
            .stop(caller.user(), caller.originExecution(), executionId)
            .map(stop -> {
                AgentExecution execution = stop.execution();
                markDeliveredIfFinished(execution, caller.originExecution());
                Map<String, Object> status = statusOf(execution);
                if (execution.status() == ExecutionStatus.RUNNING && stop.stopRequested()) {
                    status.put("stop_requested", true);
                }
                return success(JSON.writeValueAsString(status));
            })
            .orElseGet(() -> jsonFailure(failureBody("NOT_FOUND", EXECUTION_NOT_FOUND), ToolFailureText.askUser(EXECUTION_NOT_FOUND)));
    }


    /**
     * 다른 에이전트의 실행을 시작하고 번호를 JSON 글로 돌려준다. 대화 turn 의 루트가 맡기면 {@link DelegationWaiter} 가 상한까지 결과를 기다려 끝난 결과를 함께 돌려준다(ADR-20261121 / delegate-wait). 부모는 요청자를 정한 origin 실행이다. 같은 호출을 알아보는 키는 그 실행의 profile 과 서명한 {@code _fos_ctx} 의 세 값으로 만든다(ADR-032 「{@code delegation_key}」). 거절하면 정해 둔 코드와 한국어 한 줄만 싣는다. {@code withUserMessage} 의 판정과 거절은 {@link SentTextAttachments#handOver} 가 갖는다.
     */
    public Map<String, Object> delegate(
        McpCaller caller, String agentCode, String task, boolean withUserMessage, boolean wait, String title) {
        AgentExecution origin = caller.originExecution();
        SentTextHandover sent = withUserMessage
            ? sentTexts.handOver(caller.user().id(), origin.conversationId(), origin.treeRootId(), agentCode, SERVER_FAILURE_NEXT)
            : SentTextHandover.passed("");
        if (!sent.accepted()) {
            return jsonFailure(failureBody(sent.code(), sent.message()), ToolFailureText.alternative(sent.message(), sent.next()));
        }
        DelegationKey key = DelegationKey.of(origin.profileName(), caller.context().rootSessionId(), caller.context().sessionId(), caller.context().toolCallId());
        DelegationResult delegated = delegations.delegate(caller.user(), origin, key, agentCode, sent.prefix() + task);
        if (!delegated.accepted()) {
            Failure failure = delegated.failure();
            return jsonFailure(failureBody(failure.name(), delegationFailureMessage(failure)), delegationFailure(failure));
        }
        executionProgress.recordTitle(delegated.executionId(), caller.user().id(), title);
        DelegationWait waited = wait ? waiter.await(origin, delegated.executionId()) : DelegationWait.NOT_WAITED;
        if (waited.deliverable()) {
            markDeliveredIfFinished(waited.execution(), origin);
            return success(JSON.writeValueAsString(statusOf(waited.execution())));
        }
        return McpWorkTools.pendingExecution(delegated, waited, origin.unattended());
    }


    /**
     * 할 일을 남기고 그 결과를 한 줄 글로 돌려준다. 결과마다의 글과 {@code isError} 는 이 메서드가 갖는다.
     * <p>모델이 사용자가 시켰다고 했고({@code requested}) 실행의 출처가 맞으면 바로 챙기는 {@code OPEN} 이고, 아니면 {@code PROPOSED}
     * 제안이다(스펙 service-concepts REQ11). 출처 판정은 {@link McpFollowUpTools#userDirected} 가 갖는다.
     * 시킨 할 일이 제안으로 남을 때는 대화의 제안 상한과 거절한 제목의 쉬는 기간을 보지 않는다.
     * <p>주인과 대화는 origin 실행에서 정한다. 인자로 받지 않는다(ADR-032). 값이 틀린 인자는 모델이 고쳐 다시 부를 수 있게
     * {@code isError} 와 무엇이 틀렸는지 한 줄로 답한다.
     * @param dueAt 모델이 준 기한 글. 없으면 null
     * @param requested 모델이 사용자가 직접 시킨 할 일이라고 했는가
     * @param text 스스로 낸 제안의 카드 글과 시작 글. 사용자가 시킨 할 일이면 보지 않는다
     */
    public Map<String, Object> proposeFollowUp(McpCaller caller, String title, String dueAt, boolean waiting, boolean requested, ProposalText text) {
        AgentExecution origin = caller.originExecution();
        Long conversationId = origin.conversationId();
        if (conversationId == null) {
            return failure(ToolFailureText.askUser("대화 밖의 실행에서는 할 일을 제안할 수 없다."));
        }
        String stripped = title.strip();
        int length = stripped.codePointCount(0, stripped.length());
        if (length < 1 || length > FollowUpService.TITLE_MAX) {
            return failure(ToolFailureText.alternative("title 은 1자부터 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        Optional<Instant> due = dueAt == null ? Optional.empty() : FollowUpDueAt.parseLenient(dueAt, serviceTime.zone());
        if (dueAt != null && due.isEmpty()) {
            return failure(DUE_AT_FORMAT);
        }
        boolean direct = requested && followUpTools.userDirected(caller);
        // 사용자가 시켰지만 바로 적지 못하는 할 일은 카드 글 없이 받아들일지 묻는다. 사람이 시키지 않은 실행은 시켰다고 해도 스스로 낸 제안이다
        boolean asked = requested && followUpTools.askedBySomeone(caller);
        Optional<String> problem = asked ? Optional.empty() : text.problem();
        if (problem.isPresent()) {
            return failure(ToolFailureText.alternative(problem.get() + " 스스로 낸 제안에는 reason, source, offer, start_text 가 모두 있어야 한다.",
                "빠지거나 틀린 칸을 고쳐 다시 부른다. 비서가 할 수 있는 일이 아니면 제안하지 않고 답에 적는다"));
        }
        FollowUpProposalOutcome outcome = followUpTools.save(caller, stripped, due.orElse(null), waiting, direct, asked ? null : text);
        return switch (outcome) {
            case OPENED -> success(FOLLOW_UP_OPENED + (receivesNextStepHabit(caller) ? NEXT_STEP_HABIT_CHECK : ""));
            case CREATED -> success(asked
                ? "할 일로 제안했다. 사용자가 지금 화면에서 받아들이면 챙긴다."
                : "제안 카드로 띄웠다. 아직 시작하지 않았다. 사용자가 카드의 「지금 바로 진행하기」 를 누르면 start_text 로 시작한다.");
            case DUPLICATE -> success("같은 할 일이 이미 있다. 새로 만들지 않았다.");
            case DECLINED_BEFORE -> failure(ToolFailureText.askUser("사용자가 이 할 일을 거절했다. 다시 제안하지 않는다."));
            case TOO_MANY_PROPOSALS -> failure(
                ToolFailureText.askUser("이 대화에 받아들이기를 기다리는 제안이 많다. 사용자가 정한 뒤에 제안한다."));
            case TOO_MANY_IN_RUN -> failure(ToolFailureText.askUser(direct
                ? "이번 답에서 이미 할 일을 많이 적었다. 더 적지 않았다. 남은 것은 사용자에게 알린다."
                : "이번 답에서 이미 제안을 많이 냈다. 이 할 일은 더 적지 않았다. 남은 것은 사용자에게 알린다."));
        };
    }


    /**
     * 공통 지침의 「이어서 할 일」 절을 받은 실행의 호출인가. 사람이 시작한 일의 대화 답만 그 절을 받는다. 예약 작업, 먼저 살펴보기, 맡긴 하위 실행과 질문을 올려 따로 도는 일은
     * 받지 않는다({@code docs/features/proactive/next-step-habit/design.md} 의 「새 절」).
     */
    private static boolean receivesNextStepHabit(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return !caller.fromUnattendedWork() && origin.parentExecutionId() == null && origin.subtaskId() == null;
    }


    /** 위임 실패마다 모델이 해 볼 다음 방법이다. 글의 앞부분은 {@link #delegationFailureMessage} 다. */
    private static ToolFailureText delegationFailure(Failure failure) {
        String message = delegationFailureMessage(failure);
        return switch (failure) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> ToolFailureText.alternative(message, "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다");
            case DEPTH_EXCEEDED, CHECK_LIMIT -> ToolFailureText.alternative(message, "맡기지 않고 직접 처리한다");
            case TOO_MANY_CHILDREN -> ToolFailureText.alternative(message, "맡긴 일이 끝나기를 기다리거나 멈춘 뒤 다시 맡긴다");
            case BUSY -> ToolFailureText.alternative(message, "직접 처리하거나 앞의 작업이 끝난 뒤 다시 맡긴다");
            case SUBMIT_FAILED -> ToolFailureText.alternative(message, SERVER_FAILURE_NEXT);
            case SUBMIT_TIMEOUT -> ToolFailureText.alternative(message, "같은 일을 한 번만 다시 맡긴다. 또 실패하면 직접 처리하거나 잠시 뒤 다시 해 달라고 알린다");
            case CHECK_TARGET -> ToolFailureText.alternative(message, "맡기지 않고 필요한 도구를 직접 부른다");
        };
    }


    private static String delegationFailureMessage(Failure failure) {
        return switch (failure) {
            case AGENT_UNAVAILABLE -> "맡길 수 없는 에이전트입니다.";
            case AGENT_DISABLED -> "꺼진 에이전트입니다.";
            case DEPTH_EXCEEDED -> "더 깊이 맡길 수 없습니다.";
            case TOO_MANY_CHILDREN -> "이미 맡긴 일이 많습니다. 앞의 일이 끝난 뒤 다시 맡겨 주세요.";
            case BUSY -> "지금은 맡길 수 없습니다. 직접 처리하거나 앞의 작업이 끝난 뒤 다시 맡겨 주세요.";
            case SUBMIT_FAILED -> "실행을 시작하지 못했습니다.";
            case SUBMIT_TIMEOUT -> "제한 시간 안에 실행을 시작하지 못했습니다. 잠깐 바빴을 수 있습니다.";
            case CHECK_TARGET -> "이번 살펴보기에서는 이 에이전트에 맡길 수 없습니다. 판정 plugin 이 없는 에이전트이거나 사건 실행입니다.";
            case CHECK_LIMIT -> "이번 살펴보기에서는 더 맡길 수 없습니다.";
        };
    }


    /**
     * 끝난 실행이면 결과를 전했다고 적는다. {@code RUNNING} 은 결과가 아직 없으므로 적지 않는다. 하위 작업의 실행은 적지 않는다. 그 결과는 일의 결과 답이
     * 전하고, 적으면 결과 답이 열리지 않는다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    private void markDeliveredIfFinished(AgentExecution execution, AgentExecution receiver) {
        if (execution.status() != ExecutionStatus.RUNNING && execution.subtaskId() == null) {
            deliveryWriter.markResultReceived(execution.id(), receiver.id(), clock.instant());
        }
    }


    private static Map<String, Object> agentSummary(Agent agent, AgentCapabilities capabilities) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("code", agent.code());
        summary.put("name", agent.name());
        if (agent.description() != null) {
            summary.put("description", agent.description());
        }
        if (!capabilities.connectors().isEmpty()) {
            summary.put("connectors", capabilities.connectors());
        }
        if (!capabilities.skills().isEmpty()) {
            summary.put("skills", capabilities.skills());
        }
        if (!capabilities.detachedConnectors().isEmpty()) {
            summary.put("detached_connectors", capabilities.detachedConnectors());
        }
        if (!capabilities.preparingConnectors().isEmpty()) {
            summary.put("preparing_connectors", capabilities.preparingConnectors().stream().map(preparing -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", preparing.name());
                if (preparing.readyInMinutes() != null) {
                    item.put("ready_in_minutes", preparing.readyInMinutes());
                }
                return item;
            }).toList());
        }
        return summary;
    }


    private Map<String, Object> statusOf(AgentExecution execution) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("execution_id", execution.id());
        status.put("status", execution.status().name());
        ExecutionStatus value = execution.status();
        if (value == ExecutionStatus.SUCCEEDED || value == ExecutionStatus.CANCELLED) {
            String output = executionOutputs.open(execution);
            if (output != null) {
                status.put("output", isExternalResult(execution) ? ExternalData.wrap(output) : output);
            }
        }
        if (value == ExecutionStatus.FAILED) {
            // 코드만 주면 모델이 다시 할지 정하지 못한다. 뜻과 멈추기 전까지 쓴 답, 다음 방법을 함께 준다(multi-task-card 설계 「실패한 하위 작업 다시 하기」)
            if (execution.errorCode() != null) {
                status.put("error_code", execution.errorCode());
            }
            status.put("error", DelegationFailureText.of(execution.errorCode()));
            String partial = executionOutputs.open(execution);
            if (partial != null && !partial.isBlank()) {
                status.put("partial_output", ExternalData.wrap(partial));
            }
            status.put("next", FAILED_NEXT);
        }
        return status;
    }


    /** 연결이 붙은 에이전트의 실행이거나, 에이전트를 찾지 못한 실행이다(ADR-20261008 / read-data-flow). */
    private boolean isExternalResult(AgentExecution execution) {
        if (execution.agentId() == null) {
            return true;
        }
        return agents.findById(execution.agentId())
            .map(agent -> bindings.hasBindings(agent.id()))
            .orElse(true);
    }


    private static Map<String, Object> failureBody(String code, String message) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("code", code);
        failure.put("message", message);
        return failure;
    }


    private static String safeArtifactFailureMessage(ApiException exception) {
        String message = exception.getMessage();
        return message != null && SAFE_ARTIFACT_FAILURE_MESSAGES.contains(message) ? message : "artifact write failed";
    }


    private static String toJson(ArtifactWriteResult result) {
        return JSON.writeValueAsString(Map.of("path", result.path(), "byteSize", result.byteSize()));
    }


    public static Map<String, Object> success(String text) {
        return toolResult(text, false);
    }


    /** 끝 줄이 있는 실패 글만 받는다(docs/features/agent/tool-fallback/spec.md 의 REQ3). */
    public static Map<String, Object> failure(ToolFailureText failure) {
        return toolResult(failure.text(), true);
    }


    /** 저장 도구의 글로 된 결과 앞에 저장 여부 줄을 붙인다. {@code isError} 와 나머지 글은 그대로다. */
    public static Map<String, Object> saveResult(MemorySaveStatus status, Map<String, Object> result) {
        return saveResult(status, null, List.of(), List.of(), result);
    }


    /**
     * 저장 도구의 글로 된 결과 앞에 저장 여부 줄을 붙인다.
     *
     * @param memoryId 알릴 번호. 없으면 null 이다
     * @param kinds 저장한 뒤 그 줄의 종류 key
     * @param notReplaced 합치기에서 대신하지 못한 번호
     */
    public static Map<String, Object> saveResult(
        MemorySaveStatus status, Long memoryId, List<String> kinds, List<Long> notReplaced, Map<String, Object> result) {
        return toolResult(status.line(memoryId, kinds, notReplaced) + "\n" + textOf(result), Boolean.TRUE.equals(result.get("isError")));
    }


    /** 글 하나로 된 도구 결과의 글이다. */
    public static String textOf(Map<String, Object> result) {
        return String.valueOf(((Map<?, ?>)((List<?>)result.get("content")).getFirst()).get("text"));
    }


    /** 실패를 JSON 글로 돌려주는 도구의 결과다. 글 끝에 줄을 붙이면 JSON 이 깨지므로 같은 끝 줄을 {@code next} 칸에 넣는다. */
    public static Map<String, Object> jsonFailure(Map<String, ?> fields, ToolFailureText next) {
        return jsonFailure(fields, next, false);
    }


    /**
     * 잘못이 아니라 기다리거나 사람이 답하면 풀리는 상태의 결과다. {@link #jsonFailure} 와 같은 칸을 주되 {@code isError} 가 아니다. Hermes 는 같은 서버의 {@code isError}
     * 결과가 이어지면 그 서버의 도구를 모두 잠시 막으므로, 기다리며 다시 읽는 호출이 다른 도구를 막지 않게 한다(hermes/docs/contract/tool-hooks.md 의 「MCP 서버 일시 정지」).
     */
    public static Map<String, Object> waiting(Map<String, ?> fields, ToolFailureText next) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("next", next.endLine());
        return success(JSON.writeValueAsString(body));
    }


    /** @param external 외부 서비스에서 온 글이 들어 있어 {@code <external-data>} 로 감싸야 하는가 */
    public static Map<String, Object> jsonFailure(Map<String, ?> fields, ToolFailureText next, boolean external) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("next", next.endLine());
        String json = JSON.writeValueAsString(body);
        return toolResult(external ? ExternalData.wrap(json) : json, true);
    }


    private static Map<String, Object> toolResult(String text, boolean error) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", text)));
        result.put("isError", error);
        return result;
    }


    /** 한 번 더 시도할 후보인가. 기준은 {@link RetryFailure#temporary} 가 갖는다. */
    public static boolean temporaryFailure(RuntimeException failure) {
        return RetryFailure.temporary(failure);
    }


    public static Map<String, Object> retryServerFailure(RunRetryBudget budget, McpCaller caller, String tool) {
        return retryServerFailure(budget, caller, tool, "unavailable");
    }


    public static Map<String, Object> retryServerFailure(RunRetryBudget budget, McpCaller caller, String tool, String status) {
        return retryFailure(budget, caller, tool, Map.of("code", "INTERNAL_ERROR", "status", status), RetryFailure.SERVER_ERROR,
            RetryFailure.SERVER_MESSAGE, RetryFailure.SERVER_NEXT);
    }


    public static Map<String, Object> retryFailure(RunRetryBudget budget, McpCaller caller, String status, String reason, String message, String next) {
        return retryFailure(budget, caller, status, Map.of("status", status), reason, message, next);
    }


    public static Map<String, Object> recheckFailure(RunRetryBudget budget, McpCaller caller, String tool, String code, String message, String next) {
        return retryFailure(budget, caller, tool, Map.of("code", code), "state_changed", message, next);
    }


    private static Map<String, Object> retryFailure(RunRetryBudget budget, McpCaller caller, String key, Map<String, String> fields, String reason, String message, String next) {
        boolean retry = budget.take(caller.executionId(), key + "/" + reason);
        return retryResult(fields, retry, reason, message, retry ? ToolFailureText.alternative(message, next) : ToolFailureText.askUser(message));
    }


    /** 카드처럼 다음 방법이 달라져도 원래 응답의 연결 정보와 재시도 상한을 함께 돌려준다. */
    public static Map<String, Object> retryResult(Map<String, ?> fields, boolean retry, String reason, String message, ToolFailureText next) {
        Map<String, Object> body = new LinkedHashMap<>(fields);
        body.put("reason", retry ? reason : "retry_exhausted");
        body.put("message", message);
        body.put("remaining_attempts", retry ? 1 : 0);
        body.put("retry_after_seconds", retry ? 2 : 0);
        return jsonFailure(body, next);
    }
}
