package com.bifos.assistant.mcp.tool.followup.application.service;

import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpMatch;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.FollowUpDueAt;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpDoneArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpFailure;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpItem;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpProposeRefusal;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReply;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReplyStatus;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpRight;
import com.bifos.assistant.mcp.tool.followup.application.support.FollowUpReplies;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 요청자의 할 일을 끝내거나 제목과 기한을 고치거나, 열린 제안을 대화에서 시작한 것으로 내리는 도구다(스펙 service-concepts REQ12). 바로 바꿔도 되는 실행인지는 {@link FollowUpRights} 가 정한다. 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
 *
 * <p>제목은 로그에 남기지 않는다. 결과의 제목은 모델이 쓴 글일 수 있어 바깥 글 표지로 감싼다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpFollowUpDoneTool implements McpTool<FollowUpDoneArguments> {
    /** 작업 보드 구역과 조회 도구가 할 일 줄에 붙이는 key 의 앞머리다. 뒤가 할 일의 공개 번호다(WorkTreeItem 의 key). */
    static final String WORK_TREE_KEY = "follow-up:";
    static final String NOT_DIRECTED = "이 실행은 할 일을 끝내지 못한다. 바꾸지 않았다. 끝냈다고 말하지 않고, 사용자에게 끝났는지 묻고 /todo 에서 끝낼 수 있다고 안내한다.";
    static final String ALREADY_CLOSED = "이 결과가 나온 할 일은 이미 끝났거나 지워졌다. 더 바꿀 것이 없다. 끝났는지 되묻거나 다시 부르지 않고 결과만 답한다.";
    static final String FINISHED = "할 일을 끝냈다. 화면에는 끝낸 할 일을 되돌리는 단추가 없다. 사용자가 잘못 끝냈다고 하면 "
        + "follow_up_propose 에 이 title 과 due_at 을 그대로, requested 를 true 로 주어 다시 적는다.";
    static final String PAYMENT_CLOSED = "할 일을 닫았고 결제됐는지는 확인하지 못했다. 이대로 알리고, 결제됐다거나 결제되지 않았다고 말하지 않는다. 이 결제를 다시 하거나 새로 맡기지 않는다.";
    static final String PURCHASE_ENDED = " closed_purchase 가 이 할 일에 딸린 구매이고, 할 일과 함께 닫혀 비서가 더 진행하지 않는다.";
    static final String PURCHASE_REQUEST = " closed_purchase 의 request 가 이 구매를 맡긴 사용자의 메시지다.";
    static final String WORK_OPEN = " closed_purchase 의 work 는 이 구매를 맡은 일이다. 이 일이 진행 중으로 보이는 것만으로 구매가 남았다고 하지 않는다.";
    static final String WORK_PAYMENTS = " work_payments 는 같은 부탁에서 끝난 다른 결제다. CONFIRMED 는 결제를 확인한 것이고, UNKNOWN 과 CLOSED 는 결제됐는지 모른다. "
        + "이 결제들을 남은 구매라고 하거나 다시 사자고 하지 않는다.";
    /** 부탁의 글은 비서가 읽고 판단한다. 서버는 그 글에서 상품을 가르지 않는다. */
    static final String REQUEST_TELLS = " 이 일에 남은 구매가 있는지는 request 와 그 대화에서 함께 부탁한 것을 보고 답한다. closed_purchase 말고 다른 상품을 부탁했고 "
        + "그 상품이 work_payments 와 other_open_purchases 에 없으면, 이 일이 이어 갈 수 있다고 그 상품의 이름과 함께 알린다. 다른 상품에 선행 조건(예: 앞 결제 완료 확인)이 있으면 조건이 충족됐거나 사용자가 명시적으로 바꾼 경우에만 이어 간다. 할 일 닫기는 결제 완료가 아니며, 충족 여부를 모르면 보류하고 조회나 위임도 시작하지 않는다. 조건 없이 따로 부탁한 구매는 기존대로 처리한다. "
        + "다른 상품을 부탁하지 않았으면 이 일에 남은 구매는 없다. 무엇을 부탁했는지 알 수 없으면 더 있는지 모른다고 답한다.";
    static final String WORK_UNKNOWN = " 함께 부탁한 다른 상품이 있으면 이 일이 이어 갈 수 있는데, 더 있는지는 여기 준 기록으로 알 수 없다. 다른 상품에 선행 조건(예: 앞 결제 완료 확인)이 있으면 조건이 충족됐거나 사용자가 명시적으로 바꾼 경우에만 이어 간다. 할 일 닫기는 결제 완료가 아니며, 충족 여부를 모르면 보류하고 조회나 위임도 시작하지 않는다. 조건 없이 따로 부탁한 구매는 기존대로 처리한다. 없다고 하지 않고 모른다고 답한다.";
    static final String PURCHASE_LEFT = " closed_purchase 가 이 할 일에 딸린 구매이고, 아직 닫히지 않았다.";
    static final String NO_OTHER_ACTIVE = " 이 대화와 사용자가 맡긴 일에서 진행 중이거나 기다리는 다른 구매는 없다. 함께 부탁한 다른 상품을 샀다는 뜻은 아니다.";
    static final String NO_ACTIVE_ELSEWHERE = " 이 일 말고는 이 대화와 사용자가 맡긴 일에서 진행 중이거나 기다리는 구매가 없다.";
    static final String OTHER_PURCHASES = " other_open_purchases 는 이것과 다른 구매이고 닫지 않아 그대로 남아 있다. 답에 그 이름도 알린다.";
    static final String OPEN_WORKS = " other_open_works 는 아직 끝나지 않은 다른 일이고, 그 일에 구매가 있는지는 서버 기록으로 알 수 없다. "
        + "결제가 끝난 뒤에도 그 일이 진행 중으로 보일 수 있어, 그 일의 이름만 보고 남은 구매로 안내하지 않는다.";
    static final String OTHERS_UNKNOWN = " 이것 말고 남은 구매가 더 있는지는 서버 기록으로 알 수 없다.";
    private static final String UNNAMED_PURCHASE = "이름을 읽지 못한 구매";
    private static final String UNNAMED_WORK = "이름을 읽지 못한 일";
    /** 끝났는지 물을 때 읽는 길이다. 카드 결과와 도구 설명에만 둔다(follow-up-confirm-card 설계 DECISION7). */
    static final String CHECK_FINISHED = "카드를 띄운 할 일이 끝났는지 물으면 work_tree_list 를 column finished, query 에 그 title 로 불러 "
        + "완료 열에서 보고, 결과의 state 로 끝남과 하지 않음을 구분해 답한다.";
    static final String CONFIRM = "끝내지 않았다. 이 대화는 바깥 글을 읽어 할 일을 바로 끝내지 못하고, 답 아래에 이 할 일의 확인 카드를 띄웠다. "
        + "끝냈다고 말하지 않고, 답 아래 카드에서 「다 했어요」 를 눌러 달라고 안내한다. " + CHECK_FINISHED;
    static final String CONFIRM_EXISTS = "끝내지 않았고 새 카드도 만들지 않았다. 이 대화에 이 할 일의 누르지 않은 확인 카드가 이미 있다. "
        + "끝냈다고 말하지 않고, 앞의 카드에서 「다 했어요」 를 눌러 달라고 안내한다. " + CHECK_FINISHED;
    static final String REVISED = "할 일을 고쳤다. 끝낸 것이 아니라 계속 챙긴다. 답에 무엇을 어떻게 바꿨는지 적고 /todo 링크를 붙인다.";
    static final String NOT_REVISED = "이 실행은 이 할 일을 바로 고치지 못한다. 바꾸지 않았다. 고쳤다고 말하지 않고, 바꿀 제목이나 기한을 할 일의 「다르게 하기」 에 적어 달라고 안내한다.";
    static final String REVISE_CONFLICT = "그 사이 할 일이 닫혔거나 같은 제목의 다른 할 일이 있어 고치지 못했다. 고쳤다고 말하지 않는다. follow_up_list 로 확인한다.";
    static final String STARTED = "이 제안을 대화에서 시작한 것으로 내렸다. 답 아래에 내린 제안과 되돌리는 단추가 보이니 답에 따로 적지 않고, 사용자가 부탁한 일을 이어서 한다. "
        + "그 일을 모두 마치면 같은 follow_up 으로 started 없이 다시 불러 끝낸다.";
    static final String NOT_STARTED = "이 실행은 제안을 대화에서 시작한 것으로 내리지 못한다. 바꾸지 않았다. 제안 이야기는 하지 않고 하던 일을 계속한다.";
    static final String NO_SUGGESTION = "열린 제안 가운데 그런 key 가 없다. 바꾸지 않았다. 제안 이야기는 하지 않고 하던 일을 계속한다.";
    private final FollowUpRights rights;
    private final TurnQuestions questions;
    private final FollowUpAgentRequests requests;
    private final FollowUpConfirmCards confirmCards;
    private final BrowserToolSites toolDetails;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpReplies replies;
    private final ServiceTimeProperties serviceTime;


    @Override
    public McpToolName name() {
        return McpToolName.FOLLOW_UP_DONE;
    }


    @Override
    public int order() {
        return 370;
    }


    @Override
    public Class<FollowUpDoneArguments> arguments() {
        return FollowUpDoneArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, FollowUpDoneArguments arguments) {
        String ref = arguments.followUp();
        try {
            if (Boolean.TRUE.equals(arguments.started())) {
                return startInChat(caller, ref);
            }
            FollowUpPatch patch = null;
            if (arguments.revises()) {
                Optional<McpToolResult> refused = refusal(arguments);
                if (refused.isPresent()) {
                    return refused.get();
                }
                patch = new FollowUpPatch(arguments.title(), arguments.dueAt() != null, dueAt(arguments).orElse(null), null);
            }
            FollowUpRight right = rights.rightOf(caller, arguments.userSaid());
            if (right.only() != null) {
                // 시작한 할 일 밖은 목록으로도 내지 않는다
                FollowUpMatch found = requests.locate(caller.user(), withoutWorkTreeKey(ref));
                List<FollowUpSnapshot> own = found.matches().stream().filter(row -> right.only().contains(row.publicId().toString())).toList();
                if (own.isEmpty() && requests.closedAmong(caller.user(), right.only(), withoutWorkTreeKey(ref))) {
                    return replies.failed(FollowUpReplyStatus.ALREADY_CLOSED, ALREADY_CLOSED, List.of());
                }
                if (own.isEmpty()) {
                    return replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
                }
                if (found.status() == FollowUpMatch.Status.ID_REQUIRED) {
                    return idRequired(own);
                }
                if (patch == null && requests.payment(caller.user(), own.getFirst().publicId())) {
                    // 결제는 비서의 말로 끝내지 않는다. 서버가 주문 내역으로 확인하거나 사용자가 닫는다
                    return replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
                }
            }
            if (patch != null) {
                return revise(caller, ref, right, patch);
            }
            return switch (right.run()) {
                case DIRECT -> finish(caller, ref, source(caller, right, arguments));
                case CONFIRM -> confirm(caller, ref);
                case NONE -> replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
            };
        } catch (RuntimeException ex) {
            warn(caller, ex);
            return replies.unavailable();
        }
    }


    /** 고칠 값이 틀렸으면 모델이 고쳐 다시 부르게 한다. 코드에 값을 넣지 않는다. */
    private Optional<McpToolResult> refusal(FollowUpDoneArguments arguments) {
        if (arguments.title() != null && arguments.title().strip().codePointCount(0, arguments.title().strip().length()) > FollowUpService.TITLE_MAX) {
            return Optional.of(refused("title_length", "title 은 1자부터 200자까지다."));
        }
        if (arguments.dueAt() != null && !FollowUpDoneArguments.NO_DUE.equals(arguments.dueAt().strip()) && dueAt(arguments).isEmpty()) {
            return Optional.of(refused("due_at_format", "due_at 은 2026-10-05 나 2026-10-05T18:00 형식이고, 기한을 없애면 none 이다."));
        }
        return Optional.empty();
    }


    private static McpToolResult refused(String code, String message) {
        return McpToolResult.failed(new FollowUpProposeRefusal(code, message), ToolFailureText.alternative(message, "값을 고쳐 다시 부른다"));
    }


    private Optional<Instant> dueAt(FollowUpDoneArguments arguments) {
        return Optional.ofNullable(arguments.dueAt()).map(String::strip).flatMap(text -> FollowUpDueAt.parseLenient(text, serviceTime.zone()));
    }


    /**
     * 끝내지 않고 제목이나 기한을 고친다. 끝내기와 같은 실행만 받는다. 바깥 글을 읽은 대화에서 사용자가 직접 한 말을 확인하지 못했으면 비서가 시작한 할 일만 고치고, 나머지는 바꾸지
     * 않는다. 되돌릴 수 있는 일이라 확인 카드는 만들지 않는다.
     */
    private McpToolResult revise(McpCaller caller, String ref, FollowUpRight right, FollowUpPatch patch) {
        if (right.run() == FollowUpRight.Run.NONE) {
            return replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_REVISED, List.of());
        }
        FollowUpMatch found = requests.locate(caller.user(), withoutWorkTreeKey(ref));
        return switch (found.status()) {
            case ONE -> {
                UUID id = found.matches().getFirst().publicId();
                if (right.run() == FollowUpRight.Run.CONFIRM && !requests.startedByAssistant(caller.user(), caller.originExecution().conversationId(), id)) {
                    yield replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_REVISED, List.of());
                }
                yield requests.revise(caller.user(), id, patch)
                    .map(row -> completed(caller, new FollowUpReply(FollowUpReplyStatus.REVISED, REVISED, replies.item(row), "/todo")))
                    .orElseGet(() -> replies.failed(FollowUpReplyStatus.NOT_FOUND, REVISE_CONFLICT, List.of()));
            }
            case ID_REQUIRED -> idRequired(found.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    /**
     * 사용자가 대화에서 부탁한 일이 열린 제안과 같은 일이라 그 제안을 내린다. 같은 일인지는 모델이 정하고 key 로 가리킨다. 여기서는 사람이 보낸 글로 시작한 실행인지와
     * 요청자의 열린 제안인지만 본다.
     */
    private McpToolResult startInChat(McpCaller caller, String ref) {
        if (!rights.fromPerson(caller)) {
            return notStarted(FollowUpReplyStatus.NOT_DIRECTED, NOT_STARTED);
        }
        AgentExecution origin = caller.originExecution();
        return publicId(ref)
            .flatMap(id -> chatStarts.start(caller.user(), origin.conversationId(), origin.id(), id))
            .map(row -> completed(caller, new FollowUpReply(FollowUpReplyStatus.STARTED, STARTED, replies.item(row), null)))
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


    private FollowUpFinish.Source source(McpCaller caller, FollowUpRight right, FollowUpDoneArguments arguments) {
        if (right.only() != null) {
            return FollowUpFinish.Source.STARTED_WORK_ONLY;
        }
        return questions.typedInQuestion(caller.originExecution().id(), caller.user().id(), arguments.userSaid())
            ? FollowUpFinish.Source.USER_STATEMENT : FollowUpFinish.Source.DIRECT;
    }


    private McpToolResult finish(McpCaller caller, String ref, FollowUpFinish.Source source) {
        AgentExecution run = caller.originExecution();
        FollowUpFinish finished = requests.finish(caller.user(), withoutWorkTreeKey(ref), run.id(), source);
        return switch (finished.status()) {
            case REQUESTED -> completed(caller, new FollowUpReply(FollowUpReplyStatus.DONE, "이번 답이 저장되면 할 일이 끝난다. 다시 부르지 않고 결과를 답한다.", replies.item(finished.matches().getFirst()), "/todo"));
            case DONE -> completed(caller, new FollowUpReply(FollowUpReplyStatus.DONE, FINISHED, replies.item(finished.matches().getFirst()), "/todo"));
            case CLOSED -> completed(caller, closed(replies.item(finished.matches().getFirst()), finished.payment()));
            case ID_REQUIRED -> idRequired(finished.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    /** 닫은 구매와 남은 구매를 서버가 아는 사실대로 함께 준다. 읽지 못했으면 있다거나 없다고 하지 않는다. */
    private static FollowUpReply closed(FollowUpItem item, @Nullable ClosedPayment payment) {
        if (payment == null) {
            return new FollowUpReply(FollowUpReplyStatus.CLOSED, PAYMENT_CLOSED, item, "/todo");
        }
        String message = PAYMENT_CLOSED + (payment.ended() ? PURCHASE_ENDED : PURCHASE_LEFT) + (payment.request() != null ? PURCHASE_REQUEST : "")
            + (payment.workPayments().isEmpty() ? "" : WORK_PAYMENTS) + othersFact(payment) + workFact(payment);
        return new FollowUpReply(FollowUpReplyStatus.CLOSED, message, item, "/todo",
            new FollowUpReply.ClosedPurchase(payment.product(), payment.site(), payment.request() == null ? null : payment.request().text(),
                payment.work() == null ? null : nameOr(payment.work().name(), UNNAMED_WORK), payment.ended()),
            payment.workPayments().isEmpty() ? null
                : payment.workPayments().stream().map(paid -> new FollowUpReply.WorkPayment(nameOr(paid.product(), UNNAMED_PURCHASE), paid.state())).toList(),
            payment.others().isEmpty() && !payment.nothingElseActive() ? null
                : payment.others().stream().map(other -> new FollowUpReply.OpenPurchase(nameOr(other.title(), UNNAMED_PURCHASE))).toList(),
            payment.openWorks().isEmpty() ? null : payment.openWorks().stream().map(work -> new FollowUpReply.OpenWork(nameOr(work.title(), UNNAMED_WORK))).toList());
    }


    private static String nameOr(@Nullable String name, String unnamed) {
        return name == null ? unnamed : name;
    }


    /** 닫은 구매를 맡은 일이 끝나지 않았으면 함께 부탁한 다른 상품을 이어 갈 수 있다. 구매 범위로 맡긴 일도 한 건만 한다는 보장이 없다. */
    private static String workFact(ClosedPayment payment) {
        if (payment.work() == null) {
            return "";
        }
        return WORK_OPEN + (payment.requestTells() ? REQUEST_TELLS : WORK_UNKNOWN);
    }


    /** 기록만으로 알 수 없으면 남은 구매가 없다고 하지 않는다. */
    private static String othersFact(ClosedPayment payment) {
        if (payment.nothingElseActive()) {
            return payment.work() == null ? NO_OTHER_ACTIVE : NO_ACTIVE_ELSEWHERE;
        }
        return (payment.others().isEmpty() ? "" : OTHER_PURCHASES) + (payment.openWorks().isEmpty() ? "" : OPEN_WORKS) + (payment.readAll() ? "" : OTHERS_UNKNOWN);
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
                if (requests.startedByAssistant(caller.user(), origin.conversationId(), target.publicId())
                    && !requests.payment(caller.user(), target.publicId())) {
                    // 사용자가 비서에게 맡긴 일이다. 비서가 마쳤으니 사용자에게 다 했는지 묻지 않는다
                    yield finish(caller, target.publicId().toString(), FollowUpFinish.Source.STARTED_WORK_ONLY);
                }
                yield switch (confirmCards.show(caller.user(), origin.conversationId(), origin.id(), target.publicId())) {
                    case SHOWN -> confirmed(caller, FollowUpReplyStatus.CONFIRM, CONFIRM, target);
                    case EXISTS -> confirmed(caller, FollowUpReplyStatus.CONFIRM_EXISTS, CONFIRM_EXISTS, target);
                    case TOO_MANY -> replies.failed(FollowUpReplyStatus.TOO_MANY,
                        "이 답의 확인 카드가 상한에 닿아 이 할 일은 카드를 만들지 않았고 끝내지도 않았다. 끝냈다고 말하지 않고, 카드가 없는 할 일은 "
                            + "다시 말해 달라고 안내한다.",
                        List.of());
                    case NOT_OPEN -> notFound();
                };
            }
            case ID_REQUIRED -> idRequired(found.matches());
            case NOT_ACCEPTED -> notAccepted();
            case NOT_FOUND -> notFound();
        };
    }


    private McpToolResult confirmed(McpCaller caller, FollowUpReplyStatus status, String message, FollowUpSnapshot target) {
        return completed(caller, new FollowUpReply(status, message, replies.item(target), null));
    }


    /** 실행 기록에는 서버가 정한 상태만 남긴다. 할 일 제목과 결과 원문은 기록하지 않는다. */
    private McpToolResult completed(McpCaller caller, FollowUpReply reply) {
        McpToolResult result = McpToolResult.external(reply);
        toolDetails.recordFollowUpDone(caller.executionId(), caller.context().toolCallId(), reply.status().wire());
        return result;
    }


    private McpToolResult idRequired(List<FollowUpSnapshot> candidates) {
        return replies.failed(FollowUpReplyStatus.ID_REQUIRED,
            "follow_up 이 할 일의 번호가 아니라 바꾸지 않았다. candidates 에서 사용자가 말한 할 일을 보고 골라 그 id 로 다시 부른다. state 가 proposed 인 줄은 아직 받아들이지 않은 제안이고, 사용자가 말한 것이 그 제안이면 다른 할 일 대신 그 id 를 준다. 맞는 것이 둘 이상이거나 확실하지 않으면 어느 것인지 사용자에게 되묻는다.",
            candidates);
    }


    private McpToolResult notAccepted() {
        return replies.failed(FollowUpReplyStatus.NOT_ACCEPTED,
            "아직 받아들이지 않은 할 일 제안이라 바꾸지 않았다. 끝냈다고 말하지 않고, 대화의 제안 카드에서 먼저 진행하거나 받아들여 달라고 안내한다.", List.of());
    }


    private McpToolResult notFound() {
        return replies.failed(FollowUpReplyStatus.NOT_FOUND, "챙기는 할 일 가운데 그런 것이 없다. follow_up_list 로 확인한다.", List.of());
    }


    /** 구역의 key 를 공개 번호로 바꾼다. */
    static String withoutWorkTreeKey(String ref) {
        String stripped = ref.strip();
        return stripped.startsWith(WORK_TREE_KEY) ? stripped.substring(WORK_TREE_KEY.length()) : ref;
    }


    private static void warn(McpCaller caller, RuntimeException ex) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
    }
}
