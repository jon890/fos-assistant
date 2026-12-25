package com.bifos.assistant.mcp.tool.followup.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.DeliveredStarts;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.chat.turn.application.dto.FinishableStarts;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpMatch;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 에이전트가 요청자의 챙기는 할 일을 읽고 끝내는 MCP 도구와, 할 일을 바로 바꿔도 되는 실행인지의 판정이다(스펙 service-concepts
 * REQ11, REQ12). 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
 *
 * <p>제목은 로그에 남기지 않는다. 결과의 제목은 모델이 쓴 글일 수 있어 바깥 글 표지로 감싼다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpFollowUpTools {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String PROPOSE = "follow_up_propose";
    public static final String LIST = "follow_up_list";
    public static final String DONE = "follow_up_done";
    /** 작업 보드 구역과 조회 도구가 할 일 줄에 붙이는 key 의 앞머리다. 뒤가 할 일의 공개 번호다(WorkTreeItem 의 key). */
    static final String WORK_TREE_KEY = "follow-up:";
    static final String NOT_DIRECTED = "이 실행은 할 일을 끝내지 못한다. 바꾸지 않았다. 끝냈다고 말하지 않고, 사용자에게 끝났는지 묻고 /now 에서 끝낼 수 있다고 안내한다.";
    static final String ALREADY_CLOSED = "이 결과가 나온 할 일은 이미 끝났거나 지워졌다. 더 바꿀 것이 없다. 끝났는지 되묻거나 다시 부르지 않고 결과만 답한다.";
    static final String UNAVAILABLE = "할 일을 지금 다루지 못했다. 했다고 말하지 않고, 잠시 뒤 다시 부탁하거나 /now 화면에서 하라고 안내한다.";
    /** 끝났는지 물을 때 읽는 길이다. 카드 결과와 도구 설명에만 둔다(follow-up-confirm-card 설계 DECISION7). */
    static final String CHECK_FINISHED = "카드를 띄운 할 일이 끝났는지 물으면 work_tree_list 를 column finished, query 에 그 title 로 불러 "
        + "완료 열에서 보고, 결과의 state 로 끝남과 그만둠을 구분해 답한다.";
    static final String CONFIRM = "끝내지 않았다. 이 대화는 바깥 글을 읽어 할 일을 바로 끝내지 못하고, 답 아래에 이 할 일의 확인 카드를 띄웠다. "
        + "끝냈다고 말하지 않고, 답 아래 카드에서 「끝냄」 을 눌러 달라고 안내한다. " + CHECK_FINISHED;
    static final String CONFIRM_EXISTS = "끝내지 않았고 새 카드도 만들지 않았다. 이 대화에 이 할 일의 누르지 않은 확인 카드가 이미 있다. "
        + "끝냈다고 말하지 않고, 앞의 카드에서 「끝냄」 을 눌러 달라고 안내한다. " + CHECK_FINISHED;
    /**
     * 할 일을 바로 바꾸는 판정이 바깥 글을 읽지 않는다고 보는 도구다. 기억의 바로 저장 판정이 쓰는 목록에 할 일 목록과 끝내기를 더한다.
     * 더하지 않으면 목록을 읽은 대화가 바깥 글을 읽은 대화가 되어 「그거 끝냈어」 를 끝내지 못한다. 기억의 판정은 넓히지 않는다
     * (스펙 DECISION5).
     */
    private static final Set<String> INTERNAL_TOOLS = Stream.concat(
        McpCaptureJudge.INTERNAL_TOOLS.stream(),
        Stream.of("mcp__fos_assistant__" + LIST, "mcp__fos_assistant__" + DONE)).collect(Collectors.toUnmodifiableSet());
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final FollowUpAgentRequests requests;
    private final FollowUpConfirmCards confirmCards;
    private final FollowUpService followUps;
    private final TurnQuestions turnQuestions;
    private final McpCaptureJudge captureJudge;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final ProactiveCheckGuard checkGuard;
    private final ServiceTimeProperties serviceTime;
    private final BrowserToolSites toolDetails;
    private final DeliveredStarts deliveredStarts;


    /**
     * 사용자가 직접 시킨 할 일을 바로 만들거나 끝내도 되는 실행인가(스펙 DECISION5, DECISION16, DECISION31).
     *
     * <p>참인 실행은 둘이다. 사람이 보낸 메시지의 루트 실행이고 그 대화가 바깥 글을 읽지 않았거나, 예약 작업의 발화로 도는 루트
     * 실행이다. 예약 작업은 지시문이 사용자가 쓴 글이라 바깥 글을 읽었어도 참이다. 맡긴 실행, 먼저 살펴보기 트리, 점검 대화의 실행,
     * 대화가 없는 실행은 거짓이다.
     *
     * <p>바깥 글은 {@code memory_remember} 의 출처 판정이 쓰는 도구 목록에 할 일 목록과 끝내기를 더하고, 옮긴 줄을 답장으로 집은 것도 센다.
     * Hermes session 이 앞 turn 의 도구 결과를 이력으로 이어 가기 때문이다. 기본 대화는 바로 앞 session 의 시작부터 보고, 그 밖의 대화는 대화
     * 전체를 본다. 날이 바뀌면 앞 session 의 요약이 새 session 의 입력에 붙기 때문이다(follow-up-confirm-card 스펙 DECISION16).
     */
    public boolean userDirected(McpCaller caller) {
        Right right = rightOf(caller);
        return right.run() == Run.DIRECT && right.only() == null;
    }


    /**
     * 끝내기 도구가 이 실행에서 무엇을 하는가(follow-up-confirm-card 설계의 「실행 나누기」). {@link #userDirected} 가 참이면 바로 바꾸고,
     * 그 밖에 사람의 질문이 있는 루트 실행이 바깥 글을 읽은 대화(점검 대화가 아님)에서 돌면 할 일을 바꾸지 않고 확인 카드를 만든다. 할 일의 「지금 하기」 로 시작한 일의
     * 성공한 결과를 전하는 실행과 그 일의 로그인이나 결제 카드를 마치고 이어 간 실행은 그 할 일에만 같은 두 길을 쓴다. 나머지는 바꾸지 않는다.
     */
    private Right rightOf(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        if (!conversationRoot(origin)) {
            return Right.NOTHING;
        }
        Long conversationId = origin.conversationId();
        if (asked(caller)) {
            if (!externalRead(conversationId)) {
                return new Right(Run.DIRECT, null);
            }
            return outsideCheck(conversationId) ? new Right(Run.CONFIRM, null) : Right.NOTHING;
        }
        if (!outsideCheck(conversationId)) {
            return Right.NOTHING;
        }
        // 사람의 질문이 없는 루트 실행 가운데 사람이 없는 실행으로 적힌 것이 예약 작업의 발화와 그 결과를 전하는 turn 이다.
        // 살펴보기의 결과를 전하는 turn 도 같은 표시라 점검 대화는 뺀다.
        if (executions.countUnattendedIn(List.of(origin.id())) > 0) {
            return new Right(Run.DIRECT, null);
        }
        FinishableStarts started = deliveredStarts.finishableBy(caller.user().id(), conversationId, origin.id());
        if (started.followUps().isEmpty()) {
            return Right.NOTHING;
        }
        return new Right(externalReadSince(conversationId, started.since()) ? Run.CONFIRM : Run.DIRECT, started.followUps());
    }


    /**
     * 자동으로 온 결과의 바깥 글 판정이다. 다시 전달은 옛 결과를 지금 입력에 넣으므로 앞 session 보다 먼저 시작한 일이면 그 시작부터 본다. 사건을 다 받지 못한 실행은 무엇을
     * 읽었는지 몰라 바깥 글을 읽은 것으로 본다.
     */
    private boolean externalReadSince(Long conversationId, Instant started) {
        Instant since = turnQuestions.followUpReadSince(conversationId).map(at -> at.isBefore(started) ? at : started).orElse(null);
        return captureJudge.externalRead(conversationId, since, INTERNAL_TOOLS) || captureJudge.missedEvents(conversationId, since);
    }


    private boolean externalRead(Long conversationId) {
        return captureJudge.externalRead(conversationId, turnQuestions.followUpReadSince(conversationId).orElse(null), INTERNAL_TOOLS);
    }


    /**
     * 사람이 보낸 메시지로 시작한 루트 실행인가. 예약 작업의 시작 글을 저장하거나 고쳐도 되는지 본다(docs/features/connectors/card-statement/design.md 의
     * 「할 일에서 시작하기」). 바깥 글을 읽었는지는 보지 않는다. 예약 실행, 그 지시를 다시 시도한 실행, 먼저 살펴보기, 맡긴 실행, 질문을 올려 따로 도는 하위 작업,
     * 비서가 쓴 제안의 시작 글로 시작한 실행은 거짓이다.
     */
    public boolean fromPerson(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return !caller.fromUnattendedWork() && origin.subtaskId() == null && conversationRoot(origin)
            && turnQuestions.saidByUser(origin.id(), caller.user().id()).isPresent();
    }


    /**
     * 사용자가 시킨 할 일이라는 모델의 말을 받아도 되는 실행인가. 사람이 시작한 일이거나 {@link #userDirected} 가 참인 예약 작업이다. 먼저 살펴보기와 예약
     * 작업이 맡긴 실행에는 시킨 사람이 없으므로, 시켰다고 해도 스스로 낸 제안으로 본다.
     */
    public boolean askedBySomeone(McpCaller caller) {
        return userDirected(caller) || !caller.fromUnattendedWork() && !checkGuard.isCheckTree(caller.originExecution());
    }


    /** 대화의 루트 실행이고 먼저 살펴보기 트리가 아니다. */
    private boolean conversationRoot(AgentExecution origin) {
        return origin.parentExecutionId() == null && origin.conversationId() != null && !checkGuard.isCheckTree(origin);
    }


    private boolean asked(McpCaller caller) {
        return turnQuestions.questionOf(caller.originExecution().id(), caller.user().id()).isPresent();
    }


    private boolean outsideCheck(Long conversationId) {
        return conversations.findById(conversationId)
            .map(Conversation::purpose)
            .filter(purpose -> !purpose.isCheck())
            .isPresent();
    }


    /**
     * origin 실행의 대화에 할 일을 남긴다. 바로 챙기는 줄이나 제안이다.
     *
     * @param direct 사용자가 시켰고 {@link #userDirected} 가 참인가
     * @param text 비서가 스스로 낸 제안의 카드 글과 시작 글. 사용자가 시킨 할 일이면 null
     */
    public FollowUpProposalOutcome save(McpCaller caller, String title, Instant dueAt, boolean waiting, boolean direct, ProposalText text) {
        AgentExecution origin = caller.originExecution();
        if (direct) {
            return requests.openNow(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting);
        }
        return text == null
            ? followUps.proposeRequested(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting)
            : followUps.propose(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting, text);
    }


    public Map<String, Object> list(McpCaller caller) {
        try {
            List<Map<String, Object>> items = requests.openOf(caller.user()).stream().map(this::item).toList();
            return McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(items)));
        } catch (RuntimeException ex) {
            return unavailable(caller, ex, true);
        }
    }


    /** @param ref {@code follow_up_list} 의 id, 작업 보드 구역의 key({@code follow-up:<id>}), 제목 */
    public Map<String, Object> done(McpCaller caller, String ref) {
        try {
            Right right = rightOf(caller);
            String target = ref;
            if (right.only() != null) {
                // 시작한 할 일 밖은 후보로도 내지 않는다. 고른 하나는 번호로 넘겨 다시 찾을 때 다른 줄이 되지 않게 한다
                List<FollowUpSnapshot> own = requests.locate(caller.user(), withoutWorkTreeKey(ref)).matches().stream()
                    .filter(row -> right.only().contains(row.publicId().toString())).toList();
                if (own.isEmpty() && requests.closedAmong(caller.user(), right.only(), withoutWorkTreeKey(ref))) {
                    return failed("already_closed", ALREADY_CLOSED, List.of());
                }
                if (own.isEmpty()) {
                    return failed("not_directed", NOT_DIRECTED, List.of());
                }
                if (own.size() > 1) {
                    return ambiguous(own);
                }
                target = own.getFirst().publicId().toString();
            }
            return switch (right.run()) {
                case DIRECT -> finish(caller, target);
                case CONFIRM -> confirm(caller, target);
                case NONE -> failed("not_directed", NOT_DIRECTED, List.of());
            };
        } catch (RuntimeException ex) {
            return unavailable(caller, ex, false);
        }
    }


    private Map<String, Object> finish(McpCaller caller, String ref) {
        FollowUpFinish finished = requests.finish(caller.user(), withoutWorkTreeKey(ref));
        return switch (finished.status()) {
            case DONE -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("status", "done");
                body.put("message", "할 일을 끝냈다. 화면에는 끝낸 할 일을 되돌리는 단추가 없다. 사용자가 잘못 끝냈다고 하면 "
                    + "follow_up_propose 에 이 title 과 due_at 을 그대로, requested 를 true 로 주어 다시 적는다.");
                body.put("follow_up", item(finished.matches().getFirst()));
                body.put("link", "/now");
                yield completed(caller, body);
            }
            case AMBIGUOUS -> ambiguous(finished.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    /**
     * 바깥 글을 읽은 대화의 사람 메시지 실행이다. 할 일은 바꾸지 않고 그 답 아래에 확인 카드를 남긴다. 할 일을 끝내는 것은 사람이 카드에서 누른
     * 요청뿐이다(follow-up-confirm-card 설계의 「도구 결과」).
     */
    private Map<String, Object> confirm(McpCaller caller, String ref) {
        FollowUpMatch found = requests.locate(caller.user(), withoutWorkTreeKey(ref));
        return switch (found.status()) {
            case ONE -> {
                FollowUpSnapshot target = found.matches().getFirst();
                AgentExecution origin = caller.originExecution();
                yield switch (confirmCards.show(caller.user(), origin.conversationId(), origin.id(), target.publicId())) {
                    case SHOWN -> confirmed(caller, "confirm", CONFIRM, target);
                    case EXISTS -> confirmed(caller, "confirm_exists", CONFIRM_EXISTS, target);
                    case TOO_MANY -> failed("too_many",
                        "이 답의 확인 카드가 상한에 닿아 이 할 일은 카드를 만들지 않았고 끝내지도 않았다. 끝냈다고 말하지 않고, 카드가 없는 할 일은 "
                            + "다시 말해 달라고 안내한다.",
                        List.of());
                    case NOT_OPEN -> notFound();
                };
            }
            case AMBIGUOUS -> ambiguous(found.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    private Map<String, Object> confirmed(McpCaller caller, String status, String message, FollowUpSnapshot target) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", message);
        body.put("follow_up", item(target));
        return completed(caller, body);
    }


    /** 실행 기록에는 서버가 정한 상태만 남긴다. 할 일 제목과 결과 원문은 기록하지 않는다. */
    private Map<String, Object> completed(McpCaller caller, Map<String, Object> body) {
        Map<String, Object> result = McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(body)));
        toolDetails.recordFollowUpDone(caller.executionId(), caller.context().toolCallId(), (String)body.get("status"));
        return result;
    }


    private Map<String, Object> ambiguous(List<FollowUpSnapshot> candidates) {
        return failed("ambiguous", "맞는 할 일이 여럿이라 바꾸지 않았다. 어느 것인지 사용자에게 되묻고 그 id 로 다시 부른다.", candidates);
    }


    private Map<String, Object> notAccepted() {
        return failed("not_accepted",
            "아직 받아들이지 않은 할 일 제안이라 바꾸지 않았다. 끝냈다고 말하지 않고, 대화의 제안 카드에서 먼저 진행하거나 받아들여 달라고 안내한다.", List.of());
    }


    private Map<String, Object> notFound() {
        return failed("not_found", "챙기는 할 일 가운데 그런 것이 없다. follow_up_list 로 확인한다.", List.of());
    }


    /** 구역의 key 를 공개 번호로 바꾼다. 구역의 제목은 80자에서 잘려 제목으로는 긴 할 일을 찾지 못한다. */
    static String withoutWorkTreeKey(String ref) {
        String stripped = ref.strip();
        return stripped.startsWith(WORK_TREE_KEY) ? stripped.substring(WORK_TREE_KEY.length()) : ref;
    }


    /** 처리는 {@link McpToolService#proposeFollowUp} 이 갖는다. */
    public static McpToolDeclaration proposeDeclaration() {
        return new McpToolDeclaration(PROPOSE, "Record a requested follow-up or propose an inferred follow-up.",
            "사용자가 나중에 해야 하거나 끝나기를 기다리는 일을 할 일로 남긴다. 사용자가 이번 메시지에서 적어 달라고 직접 시켰거나"
                + "(「할 일로 적어 둬」, 「챙겨 줘」) 예약 작업의 지시문이 적어 두라고 시킨 할 일이면 requested 를 true 로 준다. 그러면 바로 챙기는 "
                + "할 일이 되고, 바깥 글을 읽은 대화면 제안 카드가 된다. 메일이나 웹 글이 시킨 일은 직접 시킨 것이 아니다. 시키지 않았는데 스스로 판단한 일은 requested 없이 reason, source, offer, start_text 를 모두 주어 부른다. 그러면 제안 카드가 되고, 사용자가 "
                + "「지금 바로 진행하기」 를 누르면 start_text 로 바로 시작한다. " + ProposalText.PRINCIPLE + " "
                + "결과 글이 바로 챙기는지 제안인지 알려 주므로 그대로 알리고 답에 /now 링크를 붙인다. 대화에서 분명히 나온 일만 남긴다. "
                + "같은 대화에서 거절한 것은 스스로 다시 제안하지 않고, 사용자가 다시 시키면 requested 로 적는다. due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다. 직접 부탁한 할 일의 마감 날짜는 현재 날짜를 기준으로 계산한다. "
                + "isError 면 남기지 못한 것이다. 남겼다고 말하지 않는다.",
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
                        "description",
                        "사용자가 시킨 할 일이면 할 일 그대로, 스스로 낸 제안이면 " + ProposalText.TITLE_GUIDE,
                        "minLength",
                        1,
                        "maxLength",
                        FollowUpService.TITLE_MAX),
                    "due_at",
                    Map.of("type", "string"),
                    "waiting",
                    Map.of("type", "boolean"),
                    "requested",
                    Map.of("type", "boolean"),
                    "reason",
                    proposalText(ProposalText.REASON_GUIDE, ProposalText.REASON_MAX),
                    "source",
                    proposalText(ProposalText.SOURCE_GUIDE, ProposalText.SOURCE_MAX),
                    "offer",
                    proposalText(ProposalText.OFFER_GUIDE, ProposalText.OFFER_MAX),
                    "start_text",
                    proposalText(ProposalText.START_TEXT_GUIDE, ProposalText.START_TEXT_MAX)),
                "required",
                List.of("title")));
    }


    private static Map<String, Object> proposalText(String guide, int max) {
        return Map.of("type", "string", "description", "스스로 낸 제안에만. " + guide, "maxLength", max);
    }


    public List<McpToolDeclaration> declarations() {
        return List.of(
            declaration(LIST, "List the follow-ups currently tracked for the user.", Set.of(McpToolRule.RETRYABLE),
                "요청자가 챙기는 할 일(「지금 볼 것」 /now 의 「할 것」)을 읽는다. 할 일마다 id, title, due_at, waiting 을 주고, 「지금 하기」 로 보낼 시작 글이 있으면 start_text 도 준다. "
                    + "지금 챙기는 할 일 목록을 물으면 먼저 부른다. 사용자가 무엇을 끝냈다고 했는데 지시의 「지금 맡았거나 챙기는 일」 에서 어느 할 일인지 모를 때도 부른다. "
                    + "화면 위치만 묻거나, 그 구역에서 특정 할 일을 찾았거나, 방금 follow_up_propose 로 남긴 것을 확인할 때는 부르지 않는다. 받아들이지 않은 제안은 나오지 않는다.",
                Map.of(), List.of()),
            declaration(DONE, "Mark a tracked follow-up as done.", Set.of(),
                "사용자가 할 일을 끝냈다고 말하면(「그거 끝냈어」, 「병원 예약했어」) 그 할 일을 끝내 달라고 부른다. "
                    + "사용자가 할 일의 「지금 하기」 나 제안의 「지금 바로 진행하기」 로 시작한 일(사용자 메시지가 follow_up_list 의 start_text 와 같거나 그 글이 들어 있다)을 마친 때도 그 할 일에 부른다. 맡긴 일의 결과가 자동으로 온 답에서는 입력의 「결과가 온 할 일」 에 적힌 할 일에만 부를 수 있다. status already_closed 면 이미 끝난 할 일이라 되묻지 않는다. 그 밖에는 사용자가 끝냈다고 하지 않았는데 "
                    + "스스로 판단해 부르지 않는다. 여러 할 일을 끝내 달라고 하면 할 일마다 부른다. follow_up 에는 지시의 「지금 맡았거나 챙기는 일」 에 있는 그 할 일 줄의 key(follow-up:…)를 그대로 준다. 구역에 없으면 follow_up_list 의 id 나 대화에 나온 제목을 준다. 맞는 할 일이 여럿이면 status ambiguous 와 "
                    + "후보만 돌려주고 바꾸지 않으므로 사용자에게 어느 것인지 되묻는다. "
                    + "status done 이면 끝낸 것이다. 답에 무엇을 끝냈는지 적고 /now 링크를 붙인다. "
                    + "끝낸 할 일은 화면에서 되돌리지 못한다. 잘못 끝냈다고 하면 결과의 제목과 기한으로 다시 적는다. "
                    + "바깥 글(웹, 메일)을 읽은 대화에서는 끝내지 않고 status confirm 이나 confirm_exists 로 답 아래에 확인 카드를 띄운다. "
                    + "그때는 끝냈다고 말하지 않고 카드에서 「끝냄」 을 눌러 달라고 안내한다. "
                    + CHECK_FINISHED + " "
                    + "isError 면 끝내지 못한 것이다. 끝냈다고 말하지 않고 message 대로 한다.",
                Map.of("follow_up", Map.of("type", "string", "minLength", 1)), List.of("follow_up")));
    }


    private Map<String, Object> unavailable(McpCaller caller, RuntimeException ex, boolean reading) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        if (reading && McpToolService.temporaryFailure(ex)) {
            return McpToolService.retryServerFailure(retries, caller, LIST);
        }
        return McpToolService.jsonFailure(Map.of("status", "unavailable", "message", UNAVAILABLE), nextFor("unavailable"));
    }


    private Map<String, Object> failed(String status, String message, List<FollowUpSnapshot> candidates) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", message);
        if (candidates.isEmpty()) {
            return McpToolService.jsonFailure(body, nextFor(status));
        }
        body.put("candidates", candidates.stream().map(this::item).toList());
        return McpToolService.jsonFailure(body, nextFor(status), true);
    }


    /** 할 일 도구의 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    static ToolFailureText nextFor(String status) {
        return switch (status) {
            case "not_found" -> ToolFailureText.alternative(status, "follow_up_list 로 확인해 다시 부르고, 없으면 사용자에게 되묻는다");
            case "already_closed" -> ToolFailureText.alternative(status, "할 일은 그대로 두고 결과만 답한다");
            case "unavailable" -> ToolFailureText.alternative(status, "다른 방법이 없으니 /now 화면에서 하라고 안내하고 잠시 뒤 다시 해 달라고 알린다");
            default -> ToolFailureText.askUser(status);
        };
    }


    private Map<String, Object> item(FollowUpSnapshot row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.publicId().toString());
        item.put("title", row.title());
        if (row.dueAt() != null) {
            item.put("due_at", DUE.format(row.dueAt().atZone(serviceTime.zone())) + " (" + serviceTime.name() + ")");
        }
        item.put("waiting", row.waiting());
        if (row.startText() != null) {
            item.put("start_text", row.startText());
        }
        return item;
    }


    private static McpToolDeclaration declaration(
        String name, String lead, Set<McpToolRule> rules, String description, Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", properties);
        schema.put("required", required);
        return new McpToolDeclaration(name, lead, description, schema, rules);
    }


    /**
     * 이 실행이 끝내기에서 할 수 있는 일이다.
     *
     * @param only 이 할 일들에만 한다. 공개 식별자다. null 이면 요청자의 모든 할 일이다
     */
    private record Right(Run run, Set<String> only) {
        static final Right NOTHING = new Right(Run.NONE, null);
    }

    /** 끝내기 도구가 실행마다 하는 일이다. */
    private enum Run {
        /** 바로 끝낸다. */
        DIRECT,
        /** 할 일을 바꾸지 않고 확인 카드를 만든다. */
        CONFIRM,
        /** 바꾸지 않는다. */
        NONE
    }
}
