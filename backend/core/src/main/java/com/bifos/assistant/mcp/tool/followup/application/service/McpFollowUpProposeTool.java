package com.bifos.assistant.mcp.tool.followup.application.service;

import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.domain.FollowUpDueAt;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpProposeArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpProposeRefusal;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 요청자의 할 일을 남기거나 제안하는 도구다(스펙 service-concepts REQ11). 바로 적어도 되는 실행인지는 {@link FollowUpRights} 가 정한다. 계약은 {@code docs/features/agent/service-concepts/design.md} 의 「PR3 할 일과 기억 도구」 가 갖는다.
 */
@Component
@RequiredArgsConstructor
public class McpFollowUpProposeTool implements McpTool<FollowUpProposeArguments> {
    private static final String FOLLOW_UP_OPENED = "할 일로 적었다. 바로 챙긴다. 답에 /todo 링크를 붙인다.";
    /** 이 도구의 결과를 보고 바로 답을 끝내느라 습관을 남기지 않는 일이 있어, 절을 받은 실행에만 붙인다. 남기라는 지시가 아니라 절에 맞는지 보라는 말이다. */
    private static final String NEXT_STEP_HABIT_CHECK = " 답을 쓰기 전에, 이 할 일이 앞 답에서 끝낸 일에 이어 시킨 것인지 공통 지침의 이어서 할 일 절에 비춰 본다. "
        + "해당하고 아직 남기지 않았으면 그 절대로 하고, 해당하지 않으면 그대로 답한다.";
    private final FollowUpRights rights;
    private final FollowUpAgentRequests requests;
    private final FollowUpService followUps;
    private final ServiceTimeProperties serviceTime;


    @Override
    public McpToolName name() {
        return McpToolName.FOLLOW_UP_PROPOSE;
    }


    @Override
    public int order() {
        return 115;
    }


    @Override
    public String lead() {
        return "Record a requested follow-up or propose an inferred follow-up.";
    }


    @Override
    public Class<FollowUpProposeArguments> arguments() {
        return FollowUpProposeArguments.class;
    }


    /**
     * 할 일을 남기고 그 결과를 한 줄 글로 돌려준다. 결과마다의 글과 {@code isError} 는 이 메서드가 갖는다.
     * <p>모델이 사용자가 시켰다고 했고({@code requested}) 실행의 출처가 맞으면 바로 챙기는 {@code OPEN} 이고, 아니면 {@code PROPOSED}
     * 제안이다(스펙 service-concepts REQ11). 출처 판정은 {@link FollowUpRights#userDirected} 가 갖는다.
     * 시킨 할 일이 제안으로 남을 때는 대화의 제안 상한과 거절한 제목의 쉬는 기간을 보지 않는다.
     * <p>주인과 대화는 origin 실행에서 정한다. 인자로 받지 않는다(ADR-032). 값이 틀린 인자는 모델이 고쳐 다시 부를 수 있게
     * {@code isError} 로 틀린 칸의 코드({@code code})와 까닭({@code message}), 다음에 할 일을 답한다.
     * @param dueAt 모델이 준 기한 글. 없으면 null
     * @param requested 모델이 사용자가 직접 시킨 할 일이라고 했는가
     * @param text 스스로 낸 제안의 카드 글과 시작 글. 사용자가 시킨 할 일이면 보지 않는다
     */
    @Override
    public McpToolResult call(McpCaller caller, FollowUpProposeArguments arguments) {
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
            return refused("title_length", "title 은 1자부터 200자까지다.", "길이에 맞게 고쳐 다시 부른다");
        }
        Optional<Instant> due = dueAt == null ? Optional.empty() : FollowUpDueAt.parseLenient(dueAt, serviceTime.zone());
        if (dueAt != null && due.isEmpty()) {
            return refused("due_at_format", "due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다.", "형식에 맞게 고쳐 다시 부른다");
        }
        boolean direct = requested && rights.userDirected(caller);
        // 사용자가 시켰지만 바로 적지 못하는 할 일은 카드 글 없이 받아들일지 묻는다. 사람이 시키지 않은 실행은 시켰다고 해도 스스로 낸 제안이다
        boolean asked = requested && rights.askedBySomeone(caller);
        Optional<ProposalText.Problem> problem = asked ? Optional.empty() : text.problem();
        if (problem.isPresent()) {
            return refused(problem.get().code(), problem.get().message() + " 스스로 낸 제안에는 reason, source, offer, start_text 가 모두 있어야 한다.",
                "빠지거나 틀린 칸을 고쳐 다시 부른다. 비서가 할 수 있는 일이 아니면 제안하지 않고 답에 적는다");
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
     * 인자를 고쳐 다시 부를 거절이다. 이 도구는 인자와 오류 글이 실행 기록에서 가려지므로, 어느 칸이 틀렸는지는 기록에 남는 코드로 알린다. 코드에 값을 넣지 않는다.
     */
    private static McpToolResult refused(String code, String message, String next) {
        return McpToolResult.failed(new FollowUpProposeRefusal(code, message), ToolFailureText.alternative(message, next));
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
}
