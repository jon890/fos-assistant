package com.bifos.assistant.mcp.tool.followup.application.service;

import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpMatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpDoneArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpFailure;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReply;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReplyStatus;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpRight;
import com.bifos.assistant.mcp.tool.followup.application.support.FollowUpReplies;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 요청자의 할 일을 끝내거나, 열린 제안을 대화에서 시작한 것으로 내리는 도구다(스펙 service-concepts REQ12). 바로 바꿔도 되는 실행인지는 {@link FollowUpRights} 가 정한다. 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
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
    private final FollowUpRights rights;
    private final FollowUpAgentRequests requests;
    private final FollowUpConfirmCards confirmCards;
    private final BrowserToolSites toolDetails;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpReplies replies;


    @Override
    public McpToolName name() {
        return McpToolName.FOLLOW_UP_DONE;
    }


    @Override
    public int order() {
        return 370;
    }


    @Override
    public String lead() {
        return "Mark follow-up done/started (user_said: user's own 'done'/'finish', not pasted).";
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
            FollowUpRight right = rights.rightOf(caller, arguments.userSaid());
            String target = ref;
            if (right.only() != null) {
                // 시작한 할 일 밖은 후보로도 내지 않는다. 고른 하나는 번호로 넘겨 다시 찾을 때 다른 줄이 되지 않게 한다
                List<FollowUpSnapshot> own = requests.locate(caller.user(), withoutWorkTreeKey(ref)).matches().stream()
                    .filter(row -> right.only().contains(row.publicId().toString())).toList();
                if (own.isEmpty() && requests.closedAmong(caller.user(), right.only(), withoutWorkTreeKey(ref))) {
                    return replies.failed(FollowUpReplyStatus.ALREADY_CLOSED, ALREADY_CLOSED, List.of());
                }
                if (own.isEmpty()) {
                    return replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
                }
                if (own.size() > 1) {
                    return ambiguous(own);
                }
                target = own.getFirst().publicId().toString();
            }
            return switch (right.run()) {
                case DIRECT -> finish(caller, target);
                case CONFIRM -> confirm(caller, target);
                case NONE -> replies.failed(FollowUpReplyStatus.NOT_DIRECTED, NOT_DIRECTED, List.of());
            };
        } catch (RuntimeException ex) {
            warn(caller, ex);
            return replies.unavailable();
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


    private McpToolResult finish(McpCaller caller, String ref) {
        FollowUpFinish finished = requests.finish(caller.user(), withoutWorkTreeKey(ref));
        return switch (finished.status()) {
            case DONE -> completed(caller, new FollowUpReply(FollowUpReplyStatus.DONE, FINISHED, replies.item(finished.matches().getFirst()), "/todo"));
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
                    case TOO_MANY -> replies.failed(FollowUpReplyStatus.TOO_MANY,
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
        return completed(caller, new FollowUpReply(status, message, replies.item(target), null));
    }


    /** 실행 기록에는 서버가 정한 상태만 남긴다. 할 일 제목과 결과 원문은 기록하지 않는다. */
    private McpToolResult completed(McpCaller caller, FollowUpReply reply) {
        McpToolResult result = McpToolResult.external(reply);
        toolDetails.recordFollowUpDone(caller.executionId(), caller.context().toolCallId(), reply.status().wire());
        return result;
    }


    private McpToolResult ambiguous(List<FollowUpSnapshot> candidates) {
        return replies.failed(FollowUpReplyStatus.AMBIGUOUS, "맞는 할 일이 여럿이라 바꾸지 않았다. 어느 것인지 사용자에게 되묻고 그 id 로 다시 부른다.", candidates);
    }


    private McpToolResult notAccepted() {
        return replies.failed(FollowUpReplyStatus.NOT_ACCEPTED,
            "아직 받아들이지 않은 할 일 제안이라 바꾸지 않았다. 끝냈다고 말하지 않고, 대화의 제안 카드에서 먼저 진행하거나 받아들여 달라고 안내한다.", List.of());
    }


    private McpToolResult notFound() {
        return replies.failed(FollowUpReplyStatus.NOT_FOUND, "챙기는 할 일 가운데 그런 것이 없다. follow_up_list 로 확인한다.", List.of());
    }


    /** 구역의 key 를 공개 번호로 바꾼다. 구역의 제목은 80자에서 잘려 제목으로는 긴 할 일을 찾지 못한다. */
    static String withoutWorkTreeKey(String ref) {
        String stripped = ref.strip();
        return stripped.startsWith(WORK_TREE_KEY) ? stripped.substring(WORK_TREE_KEY.length()) : ref;
    }


    private static void warn(McpCaller caller, RuntimeException ex) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
    }
}
