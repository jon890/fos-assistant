package com.bifos.assistant.mcp.tool.followup.application;

import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.DeliveredStarts;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.chat.turn.application.dto.FinishableStarts;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpRight;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 이 실행이 요청자의 할 일을 바로 바꾸거나 시작 글을 정해도 되는지 정한다. 기준은 {@code docs/features/agent/service-concepts/design.md} 가 갖는다. */
@Component
@RequiredArgsConstructor
public class FollowUpRights {
    /**
     * 할 일을 바로 바꾸는 판정이 바깥 글을 읽지 않는다고 보는 도구다. 기억의 바로 저장 판정이 쓰는 목록에 할 일 목록과 끝내기를 더한다.
     * 더하지 않으면 목록을 읽은 대화가 바깥 글을 읽은 대화가 되어 「그거 끝냈어」 를 끝내지 못한다. 기억의 판정은 넓히지 않는다
     * (스펙 DECISION5).
     */
    private static final Set<String> INTERNAL_TOOLS = Stream.concat(
        McpCaptureJudge.INTERNAL_TOOLS.stream(),
        Stream.of("mcp__fos_assistant__" + McpFollowUpTools.LIST, "mcp__fos_assistant__" + McpFollowUpTools.DONE)).collect(Collectors.toUnmodifiableSet());
    private final TurnQuestions turnQuestions;
    private final McpCaptureJudge captureJudge;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final ProactiveCheckGuard checkGuard;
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
        FollowUpRight right = rightOf(caller, null);
        return right.run() == FollowUpRight.Run.DIRECT && right.only() == null;
    }


    /**
     * 끝내기 도구가 이 실행에서 무엇을 하는가(follow-up-confirm-card 설계의 「실행 나누기」). {@link #userDirected} 가 참이면 바로 바꾸고,
     * 그 밖에 사람의 질문이 있는 루트 실행이 바깥 글을 읽은 대화(점검 대화가 아님)에서 돌면, 옮긴 말이 그 질문에 있을 때만 바로 바꾸고 아니면 할 일을 바꾸지 않고 확인 카드를 만든다(스펙 DECISION17). 할 일의 「지금 하기」 로 시작한 일의
     * 성공한 결과를 전하는 실행과 그 일의 로그인이나 결제 카드를 마치고 이어 간 실행은 그 할 일에만 같은 두 길을 쓴다. 나머지는 바꾸지 않는다.
     *
     * @param userSaid 모델이 사용자가 끝냈다고 한 부분이라며 옮긴 글. 이번 질문에 그대로 있는지만 보고, 무슨 뜻인지는 모델이 판단한다
     */
    FollowUpRight rightOf(McpCaller caller, @Nullable String userSaid) {
        AgentExecution origin = caller.originExecution();
        if (!conversationRoot(origin)) {
            return FollowUpRight.NOTHING;
        }
        Long conversationId = origin.conversationId();
        if (asked(caller)) {
            if (!externalRead(conversationId)) {
                return new FollowUpRight(FollowUpRight.Run.DIRECT, null);
            }
            if (!outsideCheck(conversationId)) {
                return FollowUpRight.NOTHING;
            }
            boolean said = turnQuestions.typedInQuestion(origin.id(), caller.user().id(), userSaid);
            return new FollowUpRight(said ? FollowUpRight.Run.DIRECT : FollowUpRight.Run.CONFIRM, null);
        }
        if (!outsideCheck(conversationId)) {
            return FollowUpRight.NOTHING;
        }
        // 사람의 질문이 없는 루트 실행 가운데 사람이 없는 실행으로 적힌 것이 예약 작업의 발화와 그 결과를 전하는 turn 이다.
        // 살펴보기의 결과를 전하는 turn 도 같은 표시라 점검 대화는 뺀다.
        if (executions.countUnattendedIn(List.of(origin.id())) > 0) {
            return new FollowUpRight(FollowUpRight.Run.DIRECT, null);
        }
        FinishableStarts started = deliveredStarts.finishableBy(caller.user().id(), conversationId, origin.id());
        if (started.followUps().isEmpty()) {
            return FollowUpRight.NOTHING;
        }
        return new FollowUpRight(externalReadSince(conversationId, started.since()) ? FollowUpRight.Run.CONFIRM : FollowUpRight.Run.DIRECT, started.followUps());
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
     * 이 실행이 적는 예약 작업의 지시를 사용자가 정한 것으로 보아도 되는가. 그런 지시가 시킨 바깥 쓰기는 묻지 않고 하므로 {@link #fromPerson} 보다 좁다
     * (docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」).
     *
     * <p>사용자가 직접 쓴 글로만 시작한 실행이어야 한다. 추천의 「시작하기」 처럼 단추가 넣은 글이 하나라도 섞이면 거짓이다. Hermes 내장 위임의 자식은 부모 실행으로
     * 풀리므로 session 을 견주어 뺀다.
     */
    public boolean instructedByPerson(McpCaller caller) {
        return fromPerson(caller) && caller.context().sessionId().equals(caller.context().rootSessionId())
            && turnQuestions.typedOnly(caller.originExecution().id(), caller.user().id());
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
}
