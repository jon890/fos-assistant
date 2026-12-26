package com.bifos.assistant.mcp.tool.followup.application;

import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpDoneArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpFailure;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpItem;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpProposeArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReply;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReplyStatus;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpRight;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.followup.domain.FollowUpDueAt;
import java.util.Optional;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.followup.application.service.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.service.FollowUpChatStarts;
import com.bifos.assistant.followup.application.service.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpMatch;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 에이전트가 요청자의 할 일을 남기고, 읽고, 끝내는 도구다(스펙 service-concepts REQ11, REQ12). 바로 바꿔도 되는 실행인지는 {@link FollowUpRights} 가 정한다. 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
 *
 * <p>제목은 로그에 남기지 않는다. 결과의 제목은 모델이 쓴 글일 수 있어 바깥 글 표지로 감싼다.
 */
@McpToolBean
@Slf4j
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
    static final String FINISHED = "할 일을 끝냈다. 화면에는 끝낸 할 일을 되돌리는 단추가 없다. 사용자가 잘못 끝냈다고 하면 "
        + "follow_up_propose 에 이 title 과 due_at 을 그대로, requested 를 true 로 주어 다시 적는다.";
    static final String UNAVAILABLE = "할 일을 지금 다루지 못했다. 했다고 말하지 않고, 잠시 뒤 다시 부탁하거나 /now 화면에서 하라고 안내한다.";
    /** 끝났는지 물을 때 읽는 길이다. 카드 결과와 도구 설명에만 둔다(follow-up-confirm-card 설계 DECISION7). */
    static final String CHECK_FINISHED = "카드를 띄운 할 일이 끝났는지 물으면 work_tree_list 를 column finished, query 에 그 title 로 불러 "
        + "완료 열에서 보고, 결과의 state 로 끝남과 그만둠을 구분해 답한다.";
    static final String CONFIRM = "끝내지 않았다. 이 대화는 바깥 글을 읽어 할 일을 바로 끝내지 못하고, 답 아래에 이 할 일의 확인 카드를 띄웠다. "
        + "끝냈다고 말하지 않고, 답 아래 카드에서 「다 했어요」 를 눌러 달라고 안내한다. " + CHECK_FINISHED;
    static final String CONFIRM_EXISTS = "끝내지 않았고 새 카드도 만들지 않았다. 이 대화에 이 할 일의 누르지 않은 확인 카드가 이미 있다. "
        + "끝냈다고 말하지 않고, 앞의 카드에서 「다 했어요」 를 눌러 달라고 안내한다. " + CHECK_FINISHED;
    static final String STARTED = "이 제안을 대화에서 시작한 것으로 내렸다. 답 아래에 내린 제안과 되돌리는 단추가 보이니 답에 따로 적지 않고, 사용자가 부탁한 일을 이어서 한다. "
        + "그 일을 모두 마치면 같은 follow_up 으로 started 없이 다시 불러 끝낸다.";
    static final String NOT_STARTED = "이 실행은 제안을 대화에서 시작한 것으로 내리지 못한다. 바꾸지 않았다. 제안 이야기는 하지 않고 하던 일을 계속한다.";
    static final String NO_SUGGESTION = "열린 제안 가운데 그런 key 가 없다. 바꾸지 않았다. 제안 이야기는 하지 않고 하던 일을 계속한다.";
    private static final String FOLLOW_UP_OPENED = "할 일로 적었다. 바로 챙긴다. 답에 /now 링크를 붙인다.";
    /** 이 도구의 결과를 보고 바로 답을 끝내느라 습관을 남기지 않는 일이 있어, 절을 받은 실행에만 붙인다. 남기라는 지시가 아니라 절에 맞는지 보라는 말이다. */
    private static final String NEXT_STEP_HABIT_CHECK = " 답을 쓰기 전에, 이 할 일이 앞 답에서 끝낸 일에 이어 시킨 것인지 공통 지침의 이어서 할 일 절에 비춰 본다. "
        + "해당하고 아직 남기지 않았으면 그 절대로 하고, 해당하지 않으면 그대로 답한다.";
    private static final ToolFailureText DUE_AT_FORMAT = ToolFailureText.alternative(
        "due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다.", "형식에 맞게 고쳐 다시 부른다");
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final FollowUpRights rights;
    private final FollowUpAgentRequests requests;
    private final FollowUpConfirmCards confirmCards;
    private final FollowUpService followUps;
    private final ServiceTimeProperties serviceTime;
    private final BrowserToolSites toolDetails;
    private final FollowUpChatStarts chatStarts;


    /**
     * 할 일을 남기고 그 결과를 한 줄 글로 돌려준다. 결과마다의 글과 {@code isError} 는 이 메서드가 갖는다.
     * <p>모델이 사용자가 시켰다고 했고({@code requested}) 실행의 출처가 맞으면 바로 챙기는 {@code OPEN} 이고, 아니면 {@code PROPOSED}
     * 제안이다(스펙 service-concepts REQ11). 출처 판정은 {@link FollowUpRights#userDirected} 가 갖는다.
     * 시킨 할 일이 제안으로 남을 때는 대화의 제안 상한과 거절한 제목의 쉬는 기간을 보지 않는다.
     * <p>주인과 대화는 origin 실행에서 정한다. 인자로 받지 않는다(ADR-032). 값이 틀린 인자는 모델이 고쳐 다시 부를 수 있게
     * {@code isError} 와 무엇이 틀렸는지 한 줄로 답한다.
     * @param dueAt 모델이 준 기한 글. 없으면 null
     * @param requested 모델이 사용자가 직접 시킨 할 일이라고 했는가
     * @param text 스스로 낸 제안의 카드 글과 시작 글. 사용자가 시킨 할 일이면 보지 않는다
     */
    @McpTool(name = PROPOSE, order = 115, lead = "Record a requested follow-up or propose an inferred follow-up.")
    public McpToolResult propose(McpCaller caller, FollowUpProposeArguments arguments) {
        boolean requested = Boolean.TRUE.equals(arguments.requested());
        boolean waiting = Boolean.TRUE.equals(arguments.waiting());
        String dueAt = arguments.dueAt();
        ProposalText text = arguments.text();
        AgentExecution origin = caller.originExecution();
        Long conversationId = origin.conversationId();
        if (conversationId == null) {
            return McpToolResult.failed(ToolFailureText.askUser("대화 밖의 실행에서는 할 일을 제안할 수 없다."));
        }
        String stripped = arguments.title().strip();
        int length = stripped.codePointCount(0, stripped.length());
        if (length < 1 || length > FollowUpService.TITLE_MAX) {
            return McpToolResult.failed(ToolFailureText.alternative("title 은 1자부터 200자까지다.", "길이에 맞게 고쳐 다시 부른다"));
        }
        Optional<Instant> due = dueAt == null ? Optional.empty() : FollowUpDueAt.parseLenient(dueAt, serviceTime.zone());
        if (dueAt != null && due.isEmpty()) {
            return McpToolResult.failed(DUE_AT_FORMAT);
        }
        boolean direct = requested && rights.userDirected(caller);
        // 사용자가 시켰지만 바로 적지 못하는 할 일은 카드 글 없이 받아들일지 묻는다. 사람이 시키지 않은 실행은 시켰다고 해도 스스로 낸 제안이다
        boolean asked = requested && rights.askedBySomeone(caller);
        Optional<String> problem = asked ? Optional.empty() : text.problem();
        if (problem.isPresent()) {
            return McpToolResult.failed(ToolFailureText.alternative(problem.get() + " 스스로 낸 제안에는 reason, source, offer, start_text 가 모두 있어야 한다.",
                "빠지거나 틀린 칸을 고쳐 다시 부른다. 비서가 할 수 있는 일이 아니면 제안하지 않고 답에 적는다"));
        }
        FollowUpProposalOutcome outcome = save(caller, stripped, due.orElse(null), waiting, direct, asked ? null : text);
        return switch (outcome) {
            case OPENED -> McpToolResult.text(FOLLOW_UP_OPENED + (receivesNextStepHabit(caller) ? NEXT_STEP_HABIT_CHECK : ""));
            case CREATED -> McpToolResult.text(asked
                ? "할 일로 제안했다. 사용자가 지금 화면에서 받아들이면 챙긴다."
                : "제안 카드로 띄웠다. 아직 시작하지 않았다. 사용자가 카드의 「지금 바로 진행하기」 를 누르면 start_text 로 시작한다.");
            case DUPLICATE -> McpToolResult.text("같은 할 일이 이미 있다. 새로 만들지 않았다.");
            case DECLINED_BEFORE -> McpToolResult.failed(ToolFailureText.askUser("사용자가 이 할 일을 거절했다. 다시 제안하지 않는다."));
            case TOO_MANY_PROPOSALS -> McpToolResult.failed(
                ToolFailureText.askUser("이 대화에 받아들이기를 기다리는 제안이 많다. 사용자가 정한 뒤에 제안한다."));
            case TOO_MANY_IN_RUN -> McpToolResult.failed(ToolFailureText.askUser(direct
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


    /**
     * origin 실행의 대화에 할 일을 남긴다. 바로 챙기는 줄이나 제안이다.
     *
     * @param direct 사용자가 시켰고 {@link FollowUpRights#userDirected} 가 참인가
     * @param text 비서가 스스로 낸 제안의 카드 글과 시작 글. 사용자가 시킨 할 일이면 null
     */
    private FollowUpProposalOutcome save(McpCaller caller, String title, Instant dueAt, boolean waiting, boolean direct, ProposalText text) {
        AgentExecution origin = caller.originExecution();
        if (direct) {
            return requests.openNow(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting);
        }
        return text == null
            ? followUps.proposeRequested(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting)
            : followUps.propose(caller.user(), origin.conversationId(), origin.id(), title, dueAt, waiting, text);
    }


    @McpTool(name = LIST, order = 360, lead = "List the follow-ups currently tracked for the user.", rules = McpToolRule.RETRYABLE)
    public McpToolResult list(McpCaller caller) {
        try {
            return McpToolResult.external(requests.openOf(caller.user()).stream().map(this::item).toList());
        } catch (RuntimeException ex) {
            warn(caller, ex);
            return RetryFailure.temporary(ex) ? RetryFailure.server(retries, caller, LIST) : unavailable();
        }
    }


    @McpTool(name = DONE, order = 370, lead = "Mark a tracked follow-up as done, or an open suggestion as started in chat.")
    public McpToolResult done(McpCaller caller, FollowUpDoneArguments arguments) {
        String ref = arguments.followUp();
        try {
            if (Boolean.TRUE.equals(arguments.started())) {
                return startInChat(caller, ref);
            }
            FollowUpRight right = rights.rightOf(caller, arguments.userSaid());
            String target = ref;
            if (right.only() != null) {
                // 시작한 할 일 밖은 후보로도 내지 않는다. 고른 하나는 번호로 넘겨 다시 찾을 때 다른 줄이 되지 않게 한다
                List<FollowUpSnapshot> own = requests.locate(caller.user(), withoutWorkTreeKey(ref)).matches().stream()
                    .filter(row -> right.only().contains(row.publicId().toString())).toList();
                if (own.isEmpty() && requests.closedAmong(caller.user(), right.only(), withoutWorkTreeKey(ref))) {
                    return failed(FollowUpReplyStatus.ALREADY_CLOSED, ALREADY_CLOSED, List.of());
                }
                if (own.isEmpty()) {
                    return failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
                }
                if (own.size() > 1) {
                    return ambiguous(own);
                }
                target = own.getFirst().publicId().toString();
            }
            return switch (right.run()) {
                case DIRECT -> finish(caller, target);
                case CONFIRM -> confirm(caller, target);
                case NONE -> failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
            };
        } catch (RuntimeException ex) {
            warn(caller, ex);
            return unavailable();
        }
    }


    /**
     * 사용자가 대화에서 부탁한 일이 열린 제안과 같은 일이라 그 제안을 내린다. 같은 일인지는 모델이 정하고 key 로 가리킨다. 여기서는 사람이 보낸 글로 시작한 실행인지와
     * 요청자의 열린 제안인지만 본다. 제목으로 찾지 않는다.
     */
    private McpToolResult startInChat(McpCaller caller, String ref) {
        if (!rights.fromPerson(caller)) {
            return notStarted(FollowUpReplyStatus.NOT_DIRECTED, NOT_STARTED);
        }
        AgentExecution origin = caller.originExecution();
        return publicId(ref)
            .flatMap(id -> chatStarts.start(caller.user(), origin.conversationId(), origin.id(), id))
            .map(row -> completed(caller, new FollowUpReply(FollowUpReplyStatus.STARTED, STARTED, item(row), null)))
            .orElseGet(() -> notStarted(FollowUpReplyStatus.NOT_FOUND, NO_SUGGESTION));
    }


    /** 제안을 내리지 못한 것은 부탁한 일을 막지 않는다. 끝내기의 실패처럼 되묻거나 할 일 목록을 다시 보게 하지 않는다. */
    private static McpToolResult notStarted(FollowUpReplyStatus status, String message) {
        return McpToolResult.failed(new FollowUpFailure(status, message, List.of()),
            ToolFailureText.alternative(status.wire(), "제안은 그대로 두고 사용자가 부탁한 일을 계속한다"));
    }


    private static Optional<UUID> publicId(String ref) {
        try {
            return Optional.of(UUID.fromString(withoutWorkTreeKey(ref).strip()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    private McpToolResult finish(McpCaller caller, String ref) {
        FollowUpFinish finished = requests.finish(caller.user(), withoutWorkTreeKey(ref));
        return switch (finished.status()) {
            case DONE -> completed(caller, new FollowUpReply(FollowUpReplyStatus.DONE, FINISHED, item(finished.matches().getFirst()), "/now"));
            case AMBIGUOUS -> ambiguous(finished.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    /**
     * 바깥 글을 읽은 대화의 사람 메시지 실행이고 사용자가 직접 한 말을 확인하지 못했다. 할 일은 바꾸지 않고 그 답 아래에 확인 카드를 남긴다. 이때 할 일을 끝내는 것은 사람이 카드에서 누른
     * 요청뿐이다(follow-up-confirm-card 설계의 「도구 결과」).
     */
    private McpToolResult confirm(McpCaller caller, String ref) {
        FollowUpMatch found = requests.locate(caller.user(), withoutWorkTreeKey(ref));
        return switch (found.status()) {
            case ONE -> {
                FollowUpSnapshot target = found.matches().getFirst();
                AgentExecution origin = caller.originExecution();
                if (requests.startedByAssistant(caller.user(), origin.conversationId(), target.publicId())) {
                    // 사용자가 비서에게 맡긴 일이다. 비서가 마쳤으니 사용자에게 다 했는지 묻지 않는다
                    yield finish(caller, target.publicId().toString());
                }
                yield switch (confirmCards.show(caller.user(), origin.conversationId(), origin.id(), target.publicId())) {
                    case SHOWN -> confirmed(caller, FollowUpReplyStatus.CONFIRM, CONFIRM, target);
                    case EXISTS -> confirmed(caller, FollowUpReplyStatus.CONFIRM_EXISTS, CONFIRM_EXISTS, target);
                    case TOO_MANY -> failed(FollowUpReplyStatus.TOO_MANY,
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


    private McpToolResult confirmed(McpCaller caller, FollowUpReplyStatus status, String message, FollowUpSnapshot target) {
        return completed(caller, new FollowUpReply(status, message, item(target), null));
    }


    /** 실행 기록에는 서버가 정한 상태만 남긴다. 할 일 제목과 결과 원문은 기록하지 않는다. */
    private McpToolResult completed(McpCaller caller, FollowUpReply reply) {
        McpToolResult result = McpToolResult.external(reply);
        toolDetails.recordFollowUpDone(caller.executionId(), caller.context().toolCallId(), reply.status().wire());
        return result;
    }


    private McpToolResult ambiguous(List<FollowUpSnapshot> candidates) {
        return failed(FollowUpReplyStatus.AMBIGUOUS, "맞는 할 일이 여럿이라 바꾸지 않았다. 어느 것인지 사용자에게 되묻고 그 id 로 다시 부른다.", candidates);
    }


    private McpToolResult notAccepted() {
        return failed(FollowUpReplyStatus.NOT_ACCEPTED,
            "아직 받아들이지 않은 할 일 제안이라 바꾸지 않았다. 끝냈다고 말하지 않고, 대화의 제안 카드에서 먼저 진행하거나 받아들여 달라고 안내한다.", List.of());
    }


    private McpToolResult notFound() {
        return failed(FollowUpReplyStatus.NOT_FOUND, "챙기는 할 일 가운데 그런 것이 없다. follow_up_list 로 확인한다.", List.of());
    }


    /** 구역의 key 를 공개 번호로 바꾼다. 구역의 제목은 80자에서 잘려 제목으로는 긴 할 일을 찾지 못한다. */
    static String withoutWorkTreeKey(String ref) {
        String stripped = ref.strip();
        return stripped.startsWith(WORK_TREE_KEY) ? stripped.substring(WORK_TREE_KEY.length()) : ref;
    }


    private static void warn(McpCaller caller, RuntimeException ex) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
    }


    private McpToolResult unavailable() {
        return failed(FollowUpReplyStatus.UNAVAILABLE, UNAVAILABLE, List.of());
    }


    private McpToolResult failed(FollowUpReplyStatus status, String message, List<FollowUpSnapshot> candidates) {
        FollowUpFailure body = new FollowUpFailure(status, message, candidates.stream().map(this::item).toList());
        // 후보의 제목은 모델이 쓴 글일 수 있어 바깥 글로 감싼다
        return candidates.isEmpty() ? McpToolResult.failed(body, nextFor(status)) : McpToolResult.externalFailed(body, nextFor(status));
    }


    /** 할 일 도구의 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    private static ToolFailureText nextFor(FollowUpReplyStatus status) {
        return switch (status) {
            case NOT_FOUND -> ToolFailureText.alternative(status.wire(), "follow_up_list 로 확인해 다시 부르고, 없으면 사용자에게 되묻는다");
            case ALREADY_CLOSED -> ToolFailureText.alternative(status.wire(), "할 일은 그대로 두고 결과만 답한다");
            case UNAVAILABLE -> ToolFailureText.alternative(status.wire(), "다른 방법이 없으니 /now 화면에서 하라고 안내하고 잠시 뒤 다시 해 달라고 알린다");
            default -> ToolFailureText.askUser(status.wire());
        };
    }


    private FollowUpItem item(FollowUpSnapshot row) {
        String dueAt = row.dueAt() == null ? null : DUE.format(row.dueAt().atZone(serviceTime.zone())) + " (" + serviceTime.name() + ")";
        return new FollowUpItem(row.publicId().toString(), row.title(), dueAt, row.waiting(), row.startText());
    }
}
