package com.bifos.assistant.mcp.taskknowledge.application;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.stream.Collectors;
import java.util.Arrays;
import java.util.ArrayList;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteResult;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteRequest;
import com.bifos.assistant.memory.taskknowledge.application.OwnTaskProposals;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlayRules;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlays;
import com.bifos.assistant.memory.taskknowledge.application.PersonalLayers;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 작업 지식 쓰기와 사용 결과 도구의 인자를 검사하고 호출자의 실행을 연결한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class McpTaskKnowledgeWrites {
    public static final String WRITE = "task_knowledge_write";
    public static final String RESULT = "task_knowledge_result";
    /** 사이트 이름과 주제 칸의 길이 상한이다. 평가 묶음의 준비 검사도 이 값을 쓴다. */
    public static final int SELECTOR_MAX = 512;
    /** 구역 이름 칸의 길이 상한이다. */
    public static final int SECTION_MAX = 32;
    private static final int MAX_REFS = 50;
    private static final int REF_MAX = 80;
    /** 구역 이름의 모양이다. 평가 묶음의 준비 검사도 이 값을 쓴다. */
    public static final Pattern SECTION = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /** 제안에 화면에서 직접 확인하지 않은 내용이 들어 있는지를 비서가 알리는 칸이다. */
    private static final String UNVERIFIED = "includes_unverified";
    private static final Set<String> WRITE_FIELDS = Set.of("site", "topic", "section", "title", "content", "overlay", "proposal", UNVERIFIED,
        "item_id", "expected_revision");
    private static final Set<String> LINE_FIELDS = Set.of("kind", "mode", "about", "text");
    private static final Set<String> KINDS = Arrays.stream(OverlayKind.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    private static final Set<String> MODES = Arrays.stream(OverlayMode.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    /** 걸린 줄과 까닭을 알려 줄 수 있게 인자 검사는 정한 상한보다 넉넉히 받는다. */
    private static final int LINES_ACCEPTED = 50;
    private static final int LINE_TEXT_ACCEPTED = 2000;

    private final ServicePlaybooks playbooks;
    private final PlaybookRoutes routes;
    private final PurchaseRequests purchases;
    private final PersonalLayers layers;
    private final TaskOverlays overlays;
    private final TaskOverlayRules rules;
    private final OwnTaskProposals ownProposals;
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeTrail trail;
    private final McpCaptureJudge judge;
    private final TurnQuestions turnQuestions;
    private final TaskProposalWriter proposals;


    public List<McpToolDeclaration> declarations() {
        return List.of(
            declaration(WRITE, "Write a personal task tip or propose a change to shared task knowledge.", Set.of(McpToolRule.WRITES_MEMORY),
                "작업 지식을 남긴다. 먼저 task_knowledge_read 로 찾는다. 무엇을 알았는지에 따라 칸을 고른다. "
                    + "사이트의 화면 위치와 절차, 사용자가 말해 준 사이트의 사실은 site, section 과 proposal 에 쓴다. 관리자가 검토해 모두가 쓰고, 검토 전에는 이 사용자에게만 돌아온다. "
                    + "proposal 에는 공용 절과 다른 점 전체를 화면 위치와 절차로만 쓴다. 이름, 주소, 계정, 결제 수단, 주문번호, 상품명, 금액, 대화 글은 빼고 쓴다. "
                    + "proposal 에는 includes_unverified 를 꼭 함께 준다. proposal 의 모든 내용을 이 일에서 그 화면을 열어 직접 봤을 때만 false 다. "
                    + "사용자가 말해 준 것이나 검토 전 제안에서 옮긴 것 가운데 화면에서 보지 못한 내용이 하나라도 있으면 그 사이트에서 일했어도 true 다. 관리자가 이 값을 보고 살핀다. "
                    + "사용자가 늘 고르는 것과 하지 말라고 한 것은 site, section 과 overlay 에 쓴다. overlay 는 그 절의 줄 전체라 남길 줄을 모두 보낸다. 빈 배열은 그 절의 overlay 를 보관한다. "
                    + "이미 있는 overlay 를 고칠 때는 읽은 revision 을 expected_revision 에 준다. "
                    + "overlay 의 kind 는 USUAL_OPTION(늘 쓰는 옵션) 과 DO_NOT(하지 않기) 이고, mode 는 ADD(공용에 덧붙임) 와 REPLACE(공용이 적은 기본 선택을 대신함) 다. "
                    + "about 은 어느 선택인지, text 는 고른 것 한 줄이다. 메뉴 위치, 누르는 차례, 웹 주소, 로그인 방식은 overlay 가 아니다. "
                    + "예: 배송 방법은 늘 묶음 배송 → USUAL_OPTION, REPLACE, about 배송 방법, text 묶음 배송을 고른다. "
                    + "한 문장에 사이트의 사실과 고른 것이 섞였으면 proposal 과 overlay 로 나눠 한 번에 보낸다. 사이트를 가리지 않는 화면 요령은 site 에 browser 를 쓴다. "
                    + "사이트와 상관없는 요령(예: 회사 휴가 신청)만 topic, title, content 로 남긴다. 고칠 때는 읽은 item_id 와 revision 을 item_id 와 expected_revision 에 주고 content 에 전체 본문을 준다. "
                    + "긴 문서를 기억해 달라고 하면 남길 작업 사실과 절차를 주제별로 나눠 모두 저장하고, 실제로 저장한 항목을 답에 한 줄씩 알린다. "
                    + "content 는 Markdown 문서다. 맨 위에 한 줄 요약을 쓰고, 그 아래에는 ## 짧은 절 제목과 절마다 - 항목을 둔다. "
                    + "항목 하나에 정보 하나이고, 한 항목은 한 줄로 짧게 쓴다. 순서가 있는 절차는 번호 목록이다. "
                    + "강조는 꼭 필요한 낱말에만 ** 를 쓴다. 쉼표나 가운뎃점으로 여러 정보를 한 문장에 붙이지 않는다. 표는 비교가 필요할 때만 쓴다. "
                    + "기존 요령을 고칠 때도 이 형식으로 다시 쓴다. 옛 사실은 빠뜨리지 않는다. "
                    + "예:\n휴가 신청\n\n## 신청\n- 사내 포털에서 신청한다.",
                Map.of("site", text(SELECTOR_MAX), "topic", text(SELECTOR_MAX), "section", text(SECTION_MAX),
                    "title", text(TaskKnowledge.TITLE_MAX), "content", text(TaskKnowledge.CONTENT_MAX), "overlay", overlaySchema(),
                    "proposal", text(TaskKnowledge.CONTENT_MAX), UNVERIFIED, Map.of("type", "boolean"), "item_id", positiveInteger(),
                    "expected_revision", positiveInteger()),
                List.of(),
                List.of(writeShape(List.of("site", "section", "overlay"), List.of("topic", "title", "content", "item_id", "proposal", UNVERIFIED)),
                    writeShape(List.of("site", "section", "overlay", "proposal", UNVERIFIED), List.of("topic", "title", "content", "item_id")),
                    writeShape(List.of("site", "section", "proposal", UNVERIFIED), List.of("topic", "title", "content", "item_id", "overlay", "expected_revision")),
                    writeShape(List.of("topic", "title", "content"), List.of("site", "section", "overlay", "proposal", UNVERIFIED, "item_id", "expected_revision")),
                    writeShape(List.of("item_id", "expected_revision", "content"), List.of("site", "topic", "section", "title", "overlay", "proposal", UNVERIFIED)))),
            declaration(RESULT, "Record the result of task knowledge you followed (refs and outcome).", Set.of(McpToolRule.WRITES_MEMORY),
                "읽은 공용 절, overlay, 검토 전 제안(pending), 주제 요령의 ref 를 준다. 그대로 끝냈으면 followed, 막혔으면 failed 를 쓴다. 결과가 다르면 나눠 부른다. "
                    + "검토 전 제안대로 하다 막혔으면 공용 절로 일을 마쳤어도 그 제안의 ref 로 failed 를 쓴다. 그러면 다시 받지 않는다. 막힌 글을 새 proposal 에 옮겨 적지 않는다. "
                    + "공용 절의 ref 로 failed 를 쓸 때는 reason 에 막힌 화면과 까닭을 한 문장으로 적는다. 이 실행에서 직접 다룬 사이트면 관리자가 그 문장을 보고 절을 고친다. "
                    + "예: 주문 목록 화면에 절이 말한 기간 단추가 없고 연도 목록만 있다. reason 에도 이름, 주소, 계정, 주문번호, 상품명, 금액은 쓰지 않는다.",
                Map.of("refs", Map.of("type", "array", "minItems", 1, "maxItems", MAX_REFS, "items", text(REF_MAX)),
                    "outcome", Map.of("type", "string", "enum", List.of("followed", "failed")),
                    "reason", text(TaskProposalWriter.BLOCK_REASON_MAX)),
                List.of("refs", "outcome"), List.of()));
    }


    private Map<String, Object> overlaySchema() {
        var line = Map.of("type", "object", "additionalProperties", false,
            "properties", Map.of("kind", Map.of("type", "string", "enum", List.of(OverlayKind.USUAL_OPTION.name(), OverlayKind.DO_NOT.name())),
                "mode", Map.of("type", "string", "enum", List.of(OverlayMode.ADD.name(), OverlayMode.REPLACE.name())),
                "about", text(rules.limits().aboutMax()), "text", text(rules.limits().textMax())),
            "required", List.of("kind", "mode", "about", "text"));
        return Map.of("type", "array", "maxItems", rules.limits().maxLines(), "items", line);
    }


    public static boolean acceptsWrite(JsonNode args) {
        if (!args.isObject() || args.properties().stream().anyMatch(entry -> !WRITE_FIELDS.contains(entry.getKey()))) {
            return false;
        }
        if (args.has("item_id")) {
            JsonNode id = args.path("item_id");
            return args.size() == 3 && id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0
                && positiveInt(args.path("expected_revision")) && validText(args.path("content"), TaskKnowledge.CONTENT_MAX);
        }
        if (args.has("topic")) {
            return args.size() == 3 && validText(args.path("topic"), SELECTOR_MAX) && validText(args.path("title"), TaskKnowledge.TITLE_MAX)
                && validText(args.path("content"), TaskKnowledge.CONTENT_MAX);
        }
        return !args.has("title") && !args.has("content")
            && validText(args.path("site"), SELECTOR_MAX)
            && validText(args.path("section"), SECTION_MAX) && SECTION.matcher(args.path("section").asString()).matches()
            && (args.has("overlay") || args.has("proposal"))
            && (!args.has("overlay") || acceptsLines(args.path("overlay")))
            && (!args.has("proposal") || validText(args.path("proposal"), TaskKnowledge.CONTENT_MAX))
            && (!args.has(UNVERIFIED) || args.has("proposal") && args.path(UNVERIFIED).isBoolean())
            && (!args.has("expected_revision") || args.has("overlay") && positiveInt(args.path("expected_revision")));
    }


    private static boolean acceptsLines(JsonNode lines) {
        return lines.isArray() && lines.size() <= LINES_ACCEPTED && StreamSupport.stream(lines.spliterator(), false)
            .allMatch(line -> line.isObject() && line.size() == LINE_FIELDS.size() && LINE_FIELDS.stream().allMatch(line::has)
                && KINDS.contains(line.path("kind").asString("")) && MODES.contains(line.path("mode").asString(""))
                && validText(line.path("about"), LINE_TEXT_ACCEPTED) && validText(line.path("text"), LINE_TEXT_ACCEPTED));
    }


    private static boolean positiveInt(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() > 0;
    }


    public static boolean acceptsResult(JsonNode args) {
        JsonNode refs = args.path("refs");
        JsonNode outcome = args.path("outcome");
        return args.isObject() && args.size() == (args.has("reason") ? 3 : 2) && refs.isArray() && !refs.isEmpty() && refs.size() <= MAX_REFS
            && outcome.isString() && Set.of("followed", "failed").contains(outcome.asString())
            && (!args.has("reason") || validText(args.path("reason"), TaskProposalWriter.BLOCK_REASON_MAX))
            && StreamSupport.stream(refs.spliterator(), false).allMatch(ref -> validText(ref, REF_MAX));
    }


    public Map<String, Object> write(McpCaller caller, JsonNode args) {
        try {
            if (args.has("item_id")) {
                return reviseTopic(caller, args);
            }
            return args.has("topic") ? writeTopic(caller, args) : writeSite(caller, args);
        } catch (ApiException ex) {
            return switch (ex.code()) {
                case MEMORY_ENCRYPTION_UNAVAILABLE -> McpToolService.failure(ToolFailureText.askUser("지금은 개인 요령을 저장할 수 없다."));
                case MEMORY_REVISION_CONFLICT -> McpToolService.failure(ToolFailureText.alternative("읽은 뒤 개인 요령이 바뀌었다.",
                    "task_knowledge_read 로 다시 읽고 변경을 확인한다"));
                case MEMORY_NOT_FOUND -> McpToolService.failure(ToolFailureText.alternative("고칠 개인 요령을 찾을 수 없다.", "task_knowledge_read 로 다시 찾는다"));
                default -> throw ex;
            };
        }
    }


    private Map<String, Object> writeTopic(McpCaller caller, JsonNode args) {
        String topic = args.path("topic").asString();
        String title = args.path("title").asString().strip();
        String body = args.path("content").asString().strip();
        if (MemorySecrets.present(title, body, topic)) {
            return McpToolService.success(McpToolService.SECRET_REFUSED);
        }
        Optional<Playbook> site = playbooks.named(topic);
        if (site.isPresent()) {
            return McpToolService.failure(ToolFailureText.alternative("이 주제는 공용 playbook 이 있는 사이트라 저장하지 않았다.",
                "site 에 " + site.get().site() + " 를 주고, 사이트의 사실은 proposal, 사용자가 고른 것은 overlay 로 다시 부른다"));
        }
        var origin = caller.originExecution();
        var source = judge.originOf(caller, origin);
        var saved = knowledge.write(caller.user(), new KnowledgeWriteRequest(knowledge.topicKey(caller.user(), topic), title, body, null, origin.id(),
            origin.conversationId(), source.externalRead(), source.marks()));
        return switch (saved.outcome()) {
            case CREATED -> McpToolService.success("개인 요령을 남겼다. 번호는 " + saved.memoryId() + " 이다.");
            case UPDATED -> McpToolService.success("보관했던 개인 요령을 고쳤다. 번호는 " + saved.memoryId() + " 이다.");
            case KEY_EXISTS -> McpToolService.success("같은 자리에 개인 요령이 있다. 번호는 " + saved.memoryId()
                + " 이다. 고치려면 먼저 다시 읽고 item_id 와 expected_revision 을 준다.");
            case KEY_FORGOTTEN -> McpToolService.failure(ToolFailureText.askUser("같은 자리의 개인 요령을 사용자가 방금 지웠다. 되돌릴 수 있게 남겨 두었으니 새로 남기지 않는다."));
            case SECRET_REFUSED -> McpToolService.success(McpToolService.SECRET_REFUSED);
            default -> throw new IllegalStateException("unexpected task knowledge write outcome");
        };
    }


    private Map<String, Object> reviseTopic(McpCaller caller, JsonNode args) {
        long id = args.path("item_id").asLong();
        int revision = args.path("expected_revision").asInt();
        var origin = caller.originExecution();
        if (!trail.readsOf(origin.treeRootId()).contains("memory:" + id + "@r" + revision)) {
            return McpToolService.failure(ToolFailureText.alternative("이 실행에서 읽은 개인 요령의 버전이 아니다.",
                "task_knowledge_read 로 고칠 요령을 읽는다"));
        }
        if (TaskKnowledge.siteOf(knowledge.personal(caller.user(), id)) != null) {
            return McpToolService.failure(ToolFailureText.alternative("사이트의 절에 덧댄 overlay 는 본문으로 고칠 수 없다.",
                "site, section, overlay, expected_revision 으로 다시 부른다"));
        }
        var source = judge.originOf(caller, origin);
        var saved = knowledge.reviseFromExecution(caller.user(), new KnowledgeWriteRequest(null, null, args.path("content").asString().strip(), id,
            origin.id(), origin.conversationId(), source.externalRead(), source.marks()), revision);
        return switch (saved.outcome()) {
            case UPDATED -> McpToolService.success("개인 요령을 고쳤다. 번호는 " + id + " 이다.");
            case ALREADY_KNOWN -> McpToolService.success("같은 내용이 이미 있다.");
            case SECRET_REFUSED -> McpToolService.success(McpToolService.SECRET_REFUSED);
            default -> throw new IllegalStateException("unexpected task knowledge revise outcome");
        };
    }


    /** overlay 와 제안은 따로 저장한다. 한쪽이 거절돼도 다른 쪽은 남고 결과가 둘을 나눠 알린다. */
    private Map<String, Object> writeSite(McpCaller caller, JsonNode args) {
        Optional<String> site = layers.resolveSite(caller.user(), args.path("site").asString());
        if (site.isEmpty()) {
            return McpToolService.failure(ToolFailureText.alternative("사이트를 확인할 수 없다.", "사이트 주소나 호스트로 다시 부른다"));
        }
        String section = args.path("section").asString();
        List<Part> parts = new ArrayList<>();
        if (args.has("overlay")) {
            parts.add(saveOverlay(caller, site.get(), section, args));
        }
        if (args.has("proposal")) {
            parts.add(submitProposal(caller, site.get(), section, args));
        }
        if (parts.stream().anyMatch(Part::saved)) {
            return McpToolService.success(parts.stream().map(Part::text).collect(Collectors.joining("\n")));
        }
        return McpToolService.failure(parts.size() == 1 ? parts.getFirst().failure()
            : ToolFailureText.alternative(parts.stream().map(Part::text).collect(Collectors.joining("\n")), "칸마다 알려 준 까닭을 보고 고친 칸만 다시 부른다"));
    }


    private Part saveOverlay(McpCaller caller, String site, String section, JsonNode args) {
        var origin = caller.originExecution();
        var source = judge.siteOriginOf(caller, origin);
        Optional<PlaybookSite> visible = routes.visible(site, purchases.usesChoice(origin));
        List<TaskOverlay.Line> lines = StreamSupport.stream(args.path("overlay").spliterator(), false)
            .map(line -> new TaskOverlay.Line(OverlayKind.valueOf(line.path("kind").asString()), OverlayMode.valueOf(line.path("mode").asString()),
                line.path("about").asString(), line.path("text").asString()))
            .toList();
        OverlayWriteResult saved;
        try {
            saved = overlays.write(caller.user(), new OverlayWriteRequest(site, section, visible, new TaskOverlay(lines),
                args.has("expected_revision") ? args.path("expected_revision").asInt() : null, trail.readsOf(origin.treeRootId()),
                origin.id(), origin.conversationId(), source.externalRead(), source.marks()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return Part.failed(ToolFailureText.askUser("지금은 overlay 를 저장할 수 없다."));
            }
            throw ex;
        } catch (DataAccessException ex) {
            // 같은 호출의 제안은 따로 저장한다.
            log.warn("overlay 저장 실패 executionId={} type={}", caller.executionId(), ex.getClass().getSimpleName());
            return Part.failed(ToolFailureText.alternative("지금은 overlay 를 저장할 수 없다.", "overlay 없이 하던 일을 이어 간다"));
        }
        return switch (saved.outcome()) {
            case CREATED -> Part.done("overlay 를 남겼다.");
            case UPDATED -> Part.done("overlay 를 고쳤다.");
            case ARCHIVED -> Part.done("그 절의 overlay 를 보관했다.");
            case UNCHANGED -> Part.done("overlay 는 이미 그대로다.");
            case INVALID -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. " + saved.problem(), "걸린 줄을 고쳐 그 절의 줄 전체를 다시 보낸다"));
            case UNKNOWN_SECTION -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. 이 실행에 보이는 절이 아니다. 절 목록: " + sections(visible.orElseThrow()),
                "그 선택을 실제로 하는 절의 key 로 다시 부른다"));
            case READ_FIRST -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. 이 실행이 지금 overlay 를 읽지 않았거나 읽은 뒤 바뀌었다.",
                "task_knowledge_read 로 그 절을 읽고, overlay 가 있으면 남길 줄을 합쳐 읽은 revision 을 expected_revision 에 주고 없으면 expected_revision 없이 다시 부른다"));
            case FORGOTTEN -> Part.failed(ToolFailureText.askUser("같은 절의 overlay 를 사용자가 방금 지웠다. 되돌릴 수 있게 남겨 두었으니 새로 남기지 않는다."));
        };
    }


    private Part submitProposal(McpCaller caller, String site, String section, JsonNode args) {
        if (!args.has(UNVERIFIED)) {
            // 빠진 값을 거짓으로 보면 확인하지 않은 내용이 표시 없이 관리자에게 간다.
            return Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. includes_unverified 가 없다.",
                "이 일에서 화면을 열어 직접 보지 않은 내용이 하나라도 있으면 true, 모두 직접 봤으면 false 를 넣어 proposal 을 다시 보낸다"));
        }
        try {
            var origin = caller.originExecution();
            Optional<PlaybookSite> visible = routes.visible(site, purchases.usesChoice(origin));
            if (layers.hidden(site, section, visible)) {
                return Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 이 실행에 보이는 절이 아니다. 절 목록: " + sections(visible.orElseThrow()),
                    "그 화면을 다루는 절의 key 로 다시 부르고, 맞는 절이 없으면 공용에 없는 새 key 를 쓴다"));
            }
            // 기본 대화는 끝없이 이어지므로 대화 전체를 보면 한 번 읽은 표시가 영영 붙는다. 앞 session 은 요약이 지금 입력에 있어 함께 본다.
            Instant readsSince = origin.conversationId() == null ? null : turnQuestions.followUpReadSince(origin.conversationId()).orElse(null);
            ProposalSubmission sent = proposals.submitFromExecution(caller.user(), new ProposalRequest(origin.treeRootId(), origin.conversationId(),
                readsSince, site, section, args.path("proposal").asString(), judge.spoken(caller, origin), args.path(UNVERIFIED).asBoolean()));
            return switch (sent) {
                case STORED -> Part.done("공용 제안을 저장했다. 관리자가 검토한 뒤 모두가 쓴다. 그 전에는 이 사용자에게만 돌아온다.");
                case STORED_NOT_RETURNED -> Part.done("공용 제안을 저장했다. 관리자가 검토한 뒤 모두가 쓴다. "
                    + "이 사용자가 막혔던 글이거나, 관리자가 버린 적이 있거나, 이 제안의 바탕이 된 공용 절이 지금과 달라서 그 전에는 이 사용자에게도 돌아오지 않는다. 그때까지 공용 절을 따른다. "
                    + "공용 절이 바뀐 때는 task_knowledge_read 로 지금 절을 읽고도 같은 길이 맞으면 다시 낸다.");
                case EVALUATION -> Part.done("이 실행의 공용 제안은 저장하지 않았다.");
                case ALREADY_ACCEPTED -> Part.done("같은 제안이 이미 처리됐다. 지금 공용 절을 따른다.");
                case NOT_ALLOWED -> Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 이 실행은 그 사이트에서 일하지 않았고, 바깥 글을 읽었거나 사용자가 직접 시킨 실행이 아니다.",
                    "저장했다고 말하지 않고, 그 사이트에서 일할 때 확인하겠다고 답한다"));
                case READ_FIRST -> Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 같은 절에 이 사용자가 낸 검토 전 제안이 있다.",
                    "task_knowledge_read 로 그 절을 읽고, 옛 제안에서 맞는 것과 새로 안 것을 합쳐 proposal 을 다시 보낸다"));
            };
        } catch (ApiException ex) {
            return Part.failed(ex.code() == ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE
                ? ToolFailureText.alternative(ex.getMessage(), "개인 정보가 든 부분을 빼고 화면 위치와 절차만 한 번 다시 보낸다. 또 걸리면 남기지 않는다")
                : ToolFailureText.alternative(ex.getMessage(), "제안 없이 하던 일을 이어 간다"));
        } catch (DataAccessException ex) {
            log.warn("공용 작업 지식 제안 저장 실패 executionId={} type={}", caller.executionId(), ex.getClass().getSimpleName());
            return Part.failed(ToolFailureText.alternative("지금은 공용 제안을 저장할 수 없다.", "제안 없이 하던 일을 이어 간다"));
        }
    }


    private static String sections(PlaybookSite visible) {
        return visible.playbook().sections().stream().map(item -> item.key() + "(" + item.title() + ")").collect(Collectors.joining(", "));
    }


    /** 한 호출에 함께 온 칸 하나의 결과다. {@code failure} 는 저장했으면 null 이다. */
    private record Part(String text, ToolFailureText failure) {

        static Part done(String text) {
            return new Part(text, null);
        }


        static Part failed(ToolFailureText failure) {
            return new Part(failure.text(), failure);
        }


        boolean saved() {
            return failure == null;
        }
    }


    /** 검토 전 제안의 막힘은 까닭 없이도 먼저 적는다. 공용 절의 막힘은 관리자가 고칠 수 있게 까닭을 받아야 적는다. */
    public Map<String, Object> record(McpCaller caller, JsonNode args) {
        List<String> refs = StreamSupport.stream(args.path("refs").spliterator(), false).map(JsonNode::asString).distinct().toList();
        boolean followed = "followed".equals(args.path("outcome").asString());
        String reason = args.path("reason").asString("").strip();
        int count = 0;
        List<String> notes = new ArrayList<>();
        try {
            var origin = caller.originExecution();
            Set<String> reads = trail.readsOf(origin.treeRootId());
            Set<String> proposalReads = new HashSet<>(reads);
            if (origin.conversationId() != null) {
                proposalReads.addAll(trail.readsInConversation(origin.conversationId()));
            }
            count = ownProposals.record(caller.user(), proposalReads, refs, followed);
            if (!followed && refs.stream().anyMatch(ref -> reads.contains(ref) && sharedSection(ref))) {
                Optional<ToolFailureText> problem = reasonProblem(caller, reason, count);
                if (problem.isPresent()) {
                    return McpToolService.failure(problem.get());
                }
            }
            var usage = knowledge.record(caller.user(), reads, refs, followed);
            count += usage.changed();
            proposals.recordBlocks(caller.user(), origin.treeRootId(), usage.blocked(), reason);
            List<String> unread = refs.stream().filter(ref -> !(OwnTaskProposals.proposal(ref) ? proposalReads : reads).contains(ref)).toList();
            if (!unread.isEmpty()) {
                notes.add("읽은 기록이 없어 적지 않은 ref: " + String.join(", ", unread) + ". task_knowledge_read 로 다시 읽고 받은 ref 로 부른다.");
            }
            List<String> unreported = ownProposals.unreported(caller.user(), reads, refs);
            if (!unreported.isEmpty()) {
                notes.add("읽은 검토 전 제안 가운데 이번에 결과를 받지 않은 것: " + String.join(", ", unreported)
                    + ". 그대로 하다 막혔고 아직 적지 않았으면 그 ref 로 failed 를 쓴다. 써 보지 않았으면 그대로 둔다.");
            }
        } catch (DataAccessException | ApiException e) {
            log.warn("작업 지식 사용 결과 저장 실패 executionId={} type={}", caller.executionId(), e.getClass().getSimpleName());
        }
        notes.addFirst("표시를 바꾼 작업 지식은 " + count + "개다.");
        return McpToolService.success(String.join("\n", notes));
    }


    private static boolean sharedSection(String ref) {
        return PlaybookReadRef.parse(ref).filter(PlaybookReadRef::isFile).filter(item -> !item.isIndex()).isPresent();
    }


    /** @param recorded 이미 적은 검토 전 제안 수 */
    private Optional<ToolFailureText> reasonProblem(McpCaller caller, String reason, int recorded) {
        String done = recorded > 0 ? " 검토 전 제안의 막힘은 적었다." : "";
        if (reason.isEmpty()) {
            return Optional.of(ToolFailureText.alternative("공용 절의 막힘을 적지 않았다. reason 이 없다." + done,
                "막힌 화면과 까닭을 한 문장으로 reason 에 적어 같은 refs 로 다시 부른다"));
        }
        try {
            proposals.requireBlockReason(caller.user(), reason);
            return Optional.empty();
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE && ex.code() != ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID) {
                throw ex;
            }
            return Optional.of(ToolFailureText.alternative("공용 절의 막힘을 적지 않았다. " + ex.getMessage() + done,
                "개인 정보를 빼고 막힌 화면과 까닭만 reason 에 적어 한 번 다시 부른다. 또 걸리면 남기지 않는다"));
        }
    }


    private static boolean validText(JsonNode value, int max) {
        return value.isString() && !value.asString().isBlank() && value.asString().length() <= max;
    }


    private static Map<String, Object> positiveInteger() {
        return Map.of("type", "integer", "minimum", 1);
    }


    private static Map<String, Object> writeShape(List<String> required, List<String> forbidden) {
        return Map.of("required", required, "not", Map.of("anyOf",
            forbidden.stream().map(field -> Map.of("required", List.of(field))).toList()));
    }


    private static Map<String, Object> text(int max) {
        return Map.of("type", "string", "minLength", 1, "maxLength", max);
    }


    private static McpToolDeclaration declaration(String name, String lead, Set<McpToolRule> rules, String description, Map<String, Object> properties,
        List<String> required, List<Map<String, Object>> oneOf) {
        var schema = new LinkedHashMap<String, Object>(Map.of("type", "object", "additionalProperties", false,
            "properties", properties, "required", required));
        if (!oneOf.isEmpty()) {
            schema.put("oneOf", oneOf);
        }
        return new McpToolDeclaration(name, lead, description, schema, rules);
    }
}
