package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.modelchoice.application.service.TurnModels;
import com.bifos.assistant.chat.reply.application.CardAnswerOrigins;
import com.bifos.assistant.chat.reply.application.dto.AskAnswerMark;
import com.bifos.assistant.chat.reply.application.dto.CardAnswer;
import com.bifos.assistant.chat.turn.application.dto.ActivitySummary;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.MentionMarks;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.RunningTurn;
import com.bifos.assistant.chat.turn.application.dto.SkillScope;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.PlanEditTargets;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.application.dto.MessageSlice;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.StoppedQuestionRef;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.skill.usage.domain.entity.ExecutionSkillUse;
import com.bifos.assistant.skill.usage.domain.type.SkillUseSource;
import com.bifos.assistant.skill.usage.infra.repository.ExecutionSkillUseRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Instant;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 메시지 하나를 Hermes 실행으로 바꾸고 비용을 기록한다.
 *
 * <p>라우팅은 여기에서만 정한다. 대화의 에이전트가 profile을 고르고, 대화가 시작된 뒤 요청 본문은
 * 그 profile을 바꾸지 못한다.
 *
 * <p>쓸 모델과 effort 는 대화가 고른 값이다. 고르지 않았거나 고른 칸이 비었으면 채운 칸이나 profile 의 실제 기본 모델로 정해
 * 적어 보낸다({@code ModelTierService}). 그 provider 의 계정이 전부 막혀도 다른 모델로 넘기지 않고 {@code PROVIDER_BLOCKED} 로, 사용 한도가 찼으면
 * {@code MODEL_QUOTA_EXHAUSTED} 로 실패한다.
 * 한 provider 안에서 계정을 돌려 쓰는 것은 Hermes 가 이미 하므로 여기서 하지 않는다.
 *
 * <p>자동 turn 은 알림 줄 저장, 전했다는 표시, 자동 turn 수 증가, 전달 묶음과 첫 시도 저장을 한 트랜잭션에 적는다. 그
 * 시도는 부모 turn 의 실행 줄을 잇고 그 turn 이 끝난 방식으로 닫힌다(ADR-075).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {
    /** 대화 목록 한 쪽의 상한이다. 웹이 더 크게 요청해도 이만큼만 읽는다. */

    /** 다시 전달할 때 남기는 알림 줄이다. 결과마다 알림 줄을 다시 남기지 않고 이 한 줄만 남긴다(ADR-075). */
    static final String RETRY_NOTICE = "맡긴 일의 결과를 다시 전해요";

    /** 읽은 대기 글이 저장 전에 취소돼 다시 읽는 횟수의 상한이다. */
    private static final int PENDING_READ_ATTEMPTS = 3;

    private final ConversationSessions sessions;
    private final ConversationAccess access;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ExecutionSkillUseRepository skillUses;
    private final AttachmentService attachments;
    private final TurnCancellation turns;
    private final Clock clock;
    private final PendingMessageStore pendingMessages;
    private final ChatTurnRunner chatTurnRunner;
    private final ChatTurnRouting chatTurnRouting;
    private final ChatTurnStopper chatTurnStopper;
    private final ChatDeliveryTurns chatDeliveryTurns;
    private final ChatConversationQueries chatConversationQueries;
    private final ChatConversationManagement chatConversationManagement;
    private final DelegationLines delegationLines;
    private final MentionLines mentionLines;
    private final PlanEditTargets planEditTargets;
    private final CardAnswerOrigins cardAnswers;
    private final FollowedModelTiers followedTiers;
    private final TurnModels turnModels;


    public ChatTurn send(CurrentUser user, Long conversationId, String text, String agentCode) {
        return send(user, conversationId, text, agentCode, List.of());
    }


    /** 받은 사용자 메시지마다 마지막 차례가 커맨드로 적용한 스킬을 찾는다. 카드를 마친 뒤 이어 간 실행도 그 질문에 이어지지만 질문을 다시 보낸 것이 아니라 뺀다. */
    public Map<Long, String> appliedSkillNames(Long conversationId, List<ChatMessage> history) {
        List<Long> questionIds = history.stream()
            .filter(message -> message.role() == MessageRole.USER && message.steerState() == null && message.content().contains("/"))
            .map(ChatMessage::id)
            .toList();
        if (questionIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> executionByQuestion = executions.findByConversationIdAndQuestionMessageIdIn(conversationId, questionIds)
            .stream()
            .filter(execution -> execution.parentExecutionId() == null && !execution.continuesEarlierTurn())
            .collect(Collectors.toMap(AgentExecution::questionMessageId, AgentExecution::id, Math::max));
        if (executionByQuestion.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> skillsByExecution = skillUses
            .findByExecutionIdInOrderByExecutionIdAscSkillNameAsc(executionByQuestion.values()).stream()
            .filter(use -> use.source() == SkillUseSource.COMMAND)
            .collect(Collectors.toMap(ExecutionSkillUse::executionId, ExecutionSkillUse::skillName, (first, second) -> first));
        return executionByQuestion.entrySet().stream()
            .filter(entry -> skillsByExecution.containsKey(entry.getValue()))
            .collect(Collectors.toMap(Map.Entry::getKey, entry -> skillsByExecution.get(entry.getValue())));
    }


    /** 첨부가 거절되면 메시지나 대화를 저장하지 않는다. */
    public ChatTurn send(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds) {
        return send(user, conversationId, text, agentCode, attachmentIds, null);
    }


    /** {@code delegateTo} 가 있으면 거절한다. {@code @} 맡기기는 없앴다(비서 중심 대화 스펙 REQ6). */
    public ChatTurn send(
        CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo) {
        return send(user, conversationId, text, agentCode, attachmentIds, delegateTo, PlanEdit.NONE);
    }


    public ChatTurn send(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo,
        PlanEdit planEdit) {
        return send(user, conversationId, text, agentCode, attachmentIds, delegateTo, planEdit, TextSource.PERSON, AskAnswerMark.NONE);
    }


    /** 흐르지 않는 보내기다. 단추와 질문 카드의 표시는 {@link #stream} 과 같게 읽는다. */
    public ChatTurn send(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo,
        PlanEdit planEdit, TextSource source, AskAnswerMark mark) {
        return answer(user, conversationId, text, agentCode, attachmentIds, delegateTo, null, planEdit, source, mark, false, false, event -> {
        });
    }


    public void stream(
        CurrentUser user, Long conversationId, String text, String agentCode, Consumer<ChatEvent> onEvent) {
        stream(user, conversationId, text, agentCode, List.of(), null, null, onEvent);
    }


    /** {@link #send(CurrentUser, Long, String, String, List, String)} 의 흐르는 경로다. {@code reply} 는 답장으로 집은 것이고 이 경로만 받는다(스펙 chat-reference). */
    public void stream(
        CurrentUser user,
        Long conversationId,
        String text,
        String agentCode,
        List<Long> attachmentIds, String delegateTo, ReplyPick reply,
        Consumer<ChatEvent> onEvent) {
        stream(user, conversationId, text, agentCode, attachmentIds, delegateTo, reply, PlanEdit.NONE, onEvent);
    }


    public void stream(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo,
        ReplyPick reply, PlanEdit planEdit, Consumer<ChatEvent> onEvent) {
        stream(user, conversationId, text, agentCode, attachmentIds, delegateTo, reply, planEdit, TextSource.PERSON, AskAnswerMark.NONE, onEvent);
    }


    /** {@code source} 가 단추면 저장하는 질문에 그 표시를 남긴다. {@code mark} 는 질문 카드의 답인지와 그 카드가 든 답이다. 실행 입력은 같다. */
    public void stream(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo,
        ReplyPick reply, PlanEdit planEdit, TextSource source, AskAnswerMark mark, Consumer<ChatEvent> onEvent) {
        answer(user, conversationId, text, agentCode, attachmentIds, delegateTo, reply, planEdit, source, mark, false, true, onEvent);
    }


    /** 품질 평가가 문항의 글을 보내는 길이다. 사람이 보낸 글과 같은 경로로 흐르고, 실행을 평가로 적어 하루 한도에서 뺀다. */
    public void streamEvaluation(
        CurrentUser user, Long conversationId, String text, List<Long> attachmentIds, ReplyPick reply, Consumer<ChatEvent> onEvent) {
        answer(user, conversationId, text, null, attachmentIds, null, reply, PlanEdit.NONE, TextSource.PERSON, AskAnswerMark.NONE, true, true, onEvent);
    }


    private ChatTurn answer(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, String delegateTo,
        ReplyPick reply, PlanEdit planEdit, TextSource source, AskAnswerMark mark, boolean evaluation, boolean streaming, Consumer<ChatEvent> onEvent) {
        Routed routed = chatTurnRouting.routeSend(user, conversationId, text, agentCode, attachmentIds, delegateTo, reply,
            SkillScope.ofSent(source, mark.answer(), text));
        planEditTargets.requirePlan(user, routed.conversation().id(), planEdit.workId());
        TurnIntent.Fresh fresh = new TurnIntent.Fresh().withPlanEdit(planEdit.section("")).withEvaluation(evaluation);
        SentParts pressed = SentParts.of(source, text, clock.instant());
        // 잠금을 닫으면 닫기 리스너가 맡긴 일의 결과로 자동 turn 을 연다. 이 turn 의 done 이나 stopped 를 보낸 뒤에
        // 닫아야 클라이언트가 이 turn 의 끝을 자동 turn 의 시작보다 먼저 받는다.
        TurnHandle handle = chatTurnRouting.openTurn(user, routed);
        try {
            List<Long> followed = followCard(handle, routed.conversation().id(), mark.askMessageId(), reply, text);
            // 열린 카드의 답으로 확인하지 못해도 카드의 답으로 보낸 글이라는 표시는 남긴다. 다시 시도할 때 스킬을 같게 찾는다
            SentParts sent = pressed == null && mark.answer() && followed.isEmpty() ? SentParts.ofCardAnswer(null, false, text, clock.instant()) : pressed;
            TurnIntent intent = (sent == null ? fresh : fresh.withParts(sent)).withFollowed(followed)
                .withAnsweredCard(followed.isEmpty() ? null : mark.askMessageId());
            ChatTurn turn = chatTurnRunner.runTurn(user, routed, text, intent, onEvent, streaming, handle);
            onEvent.accept(ChatEvent.ended(turn));
            return turn;
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 이 글이 열린 질문 카드의 답이면 그 실행을 돌려주고 도는 turn 에 적는다. 대기 줄에 넣는 쪽과 같은 대화 줄 잠금 안에서 보고 적어, 질문을 저장하기 전에 다른 창에서 온 같은 카드의
     * 답이 함께 통과하지 못하게 한다.
     */
    private List<Long> followCard(TurnHandle handle, Long conversationId, Long askMessageId, ReplyPick reply, String text) {
        if (askMessageId == null) {
            return List.of();
        }
        pendingMessages.change(conversationId, queue -> {
            handle.cardAnswer = cardAnswers.executionOf(conversationId, askMessageId, reply == null ? null : reply.messageId(), text, queue, null)
                .map(executionId -> new CardAnswer(executionId, text)).orElse(null);
            return queue;
        });
        return handle.cardAnswer == null ? List.of() : List.of(handle.cardAnswer.executionId());
    }


    /**
     * 끝난 위임과 승인 결과를 사용자 메시지 없이 전한다(ADR-040, ADR-050, ADR-075).
     * 대화 잠금은 부르는 쪽에서 잡고, 잠금 전에 본 목록은 여기서 다시 읽는다.
     * 알림 줄과 전달 표시, 자동 turn 수, 전달 묶음과 첫 시도는 한 트랜잭션에 적는다.
     * Hermes 가 실패하면 시도에 남기고 같은 결과로 다시 깨우지 않는다.
     *
     * @param onDeferred 사람이 시작한 일의 결과를 먼저 전하느라 일부러 다음 turn 으로 미룬 결과를 받는다. 미룬 것이 없으면 부르지 않는다
     */
    public Optional<ChatTurn> runDelegationResults(
        CurrentUser owner, Long conversationId, TurnHandle handle, Consumer<ChatEvent> onEvent, Consumer<Set<DeliveryItemRef>> onDeferred) {
        return chatDeliveryTurns.runDelegationResults(owner, conversationId, handle, onEvent, onDeferred);
    }


    /**
     * 저장된 결과만 다시 읽어 전달 묶음 하나를 부모에 다시 넘긴다(ADR-075). 자식 실행과 커넥터 호출은 다시 하지 않는다.
     *
     * <p>대화, 묶음, 상태, 에이전트를 잠금 전에 본다. 잠금 전에 본 상태는 빠른 거절일 뿐이다. 잠금을 연 뒤 항목의 결과를
     * 다시 읽고, 묶음을 조건부 update 로 {@code DELIVERING} 으로 바꾸는 것과 알림 줄과 새 시도를 한 트랜잭션에 적는다.
     * 활성 시도를 하나로 지키는 것은 그 update 다.
     *
     * <p>사람이 요청한 turn 이라 자동 turn 수를 0 으로 돌린다. 사건은 요청한 창에만 간다.
     *
     * @param onEvent 알림 줄, {@code started}, 답 조각, {@code done} 이나 {@code stopped} 를 받는다
     * @throws ApiException {@code CONVERSATION_NOT_FOUND}, {@code DELIVERY_NOT_FOUND}, {@code DELIVERY_NOT_RETRYABLE},
     * {@code AGENT_NOT_FOUND}, {@code AGENT_DISABLED}, {@code CONVERSATION_BUSY}, {@code USER_BUSY}. 이 예외들은 묶음을
     * 바꾸지 않는다
     */
    public void retryDelivery(CurrentUser user, Long conversationId, Long deliveryId, Consumer<ChatEvent> onEvent) {
        chatDeliveryTurns.retryDelivery(user, conversationId, deliveryId, onEvent);
    }


    /**
     * 예약 작업의 지시로 사용자의 질문 없이 turn 하나를 돌린다(ADR-076).
     *
     * <p>부르는 쪽이 그 대화의 turn 잠금을 이미 잡았다. 사람이 보낸 turn 과 같은 경로를 탄다. 그래서 커넥터 도구 판정과
     * 승인 줄, 승인 요청 알림이 사람이 보낸 turn 과 같다. 알림 줄과 지시를 사용자 메시지로 남기고 자동 turn 수를 0 으로
     * 돌리는 것은 한 트랜잭션이다. 실패는 예외로 올라간다.
     *
     * @param owner 대화 주인. 요청이 없으므로 부르는 쪽이 사용자 행으로 만든다
     * @param notice 지시 앞에 대화에 남기는 알림 줄의 글
     * @param instruction 사용자 메시지로 남기고 Hermes 에 보내는 작업의 지시
     * @param tier 작업이 고른 모델 단계. 이 turn 에만 쓰고 대화의 선택은 바꾸지 않는다. 없으면 null
     * @param onEvent 알림 줄, 사용자 메시지, {@code started}, 답 조각, {@code done} 이나 {@code stopped} 를 받는다
     */
    public ChatTurn runScheduledTurn(
        CurrentUser owner, Long conversationId, TurnHandle handle, String notice, String instruction, ModelTier tier,
        Consumer<ChatEvent> onEvent) {
        return runScheduledTurn(owner, conversationId, handle, instruction, new TurnIntent.Scheduled(notice, tier), onEvent);
    }


    /**
     * 예약 작업의 지시를 판단하거나 무엇이든 저장하기 전에 하루 한도를 판정한다. 결과를 {@link TurnIntent.Scheduled} 에 실어 {@link #runScheduledTurn} 에 넘긴다.
     *
     * @throws ApiException 다 썼고 넘길 구독이 없으면 {@code SHARED_QUOTA_EXHAUSTED}
     */
    public SharedQuotaDecision judgeScheduledQuota(CurrentUser owner, Long conversationId, ModelTier tier, boolean evaluation) {
        Routed routed = chatTurnRouting.route(owner, conversationId, "", null, List.of());
        TurnIntent.Scheduled probe = new TurnIntent.Scheduled("", tier, null, true, evaluation);
        return turnModels.judgeQuota(owner, routed.conversation(), routed.agent(),
            evaluation ? StartKind.EVALUATION : TurnIntent.startKind(probe), TurnIntent.modelSource(probe));
    }


    /** 예약 작업 종류를 turn 에 넘겨 결과 답의 표시를 정한다. */
    public ChatTurn runScheduledTurn(CurrentUser owner, Long conversationId, TurnHandle handle, String instruction,
        TurnIntent.Scheduled scheduled, Consumer<ChatEvent> onEvent) {
        Routed routed = chatTurnRouting.routeScheduled(owner, conversationId, instruction);
        ChatTurn turn = chatTurnRunner.runTurn(
            owner, routed, instruction, scheduled, onEvent, true, handle);
        onEvent.accept(ChatEvent.ended(turn));
        return turn;
    }


    /**
     * 먼저 살펴보기 turn 하나를 돌린다(ADR-080). 살펴보기만의 일은 {@code check} 가 맡는다.
     *
     * <p>부르는 쪽이 그 대화의 turn 잠금을 이미 잡았다. 입력은 한 번만 만들어 라우팅과 turn 에 같은 값을 넘긴다.
     * session 을 바꿀 차례면 turn 을 열기 전에 바꾼다.
     *
     * <p>질문 대신 시작 알림 줄을 남기고, 답 조각은 흘리지 않는다. 성공한 답은 {@code check} 가 바꾼 글로 남기고, 멈추면
     * 그때까지의 답 대신 멈춤 알림 줄만 남긴다. 추천 질문 갱신, 자동 turn 수, 제목은 건드리지 않는다. 실패는
     * 예외로 올라가고 실패 알림 줄은 부르는 쪽이 남긴다.
     *
     * @param owner 대화 주인
     * @param onEvent 알림 줄, {@code started}, 도구와 하위 에이전트 사건, {@code done} 이나 {@code stopped} 를 받는다
     */
    public void runProactiveCheck(
        CurrentUser owner, Long conversationId, TurnHandle handle, CheckTurn check, Consumer<ChatEvent> onEvent) {
        String input = check.input();
        Routed routed = chatTurnRouting.route(owner, conversationId, input, null, List.of());
        if (check.renewSession()) {
            sessions.renew(routed.conversation());
        }
        ChatTurn turn = chatTurnRunner.runTurn(
            owner, routed, input, new TurnIntent.ProactiveCheck(check), onEvent, true, handle);
        onEvent.accept(ChatEvent.ended(turn));
    }


    /**
     * 비서 turn 의 로그인이나 연결 카드를 마친 뒤 정해 둔 글로 그 대화의 맥락에서 작업을 잇는다. 사용자 메시지를 남기지 않고 {@code text} 는 Hermes 입력에만
     * 쓰며, 답은 {@code originExecutionId} 의 답을 잇는다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」). 대화 잠금은 부르는 쪽이 쥔다.
     */
    public void runContinuation(CurrentUser owner, Long conversationId, TurnHandle handle, String text, Long originExecutionId, Consumer<ChatEvent> onEvent) {
        Routed routed = chatTurnRouting.route(owner, conversationId, text, null, List.of());
        ChatTurn turn = chatTurnRunner.runTurn(owner, routed, text, new TurnIntent.LoginContinuation(originExecutionId), onEvent, true, handle);
        onEvent.accept(ChatEvent.ended(turn));
    }


    /**
     * 넘기기 카드에서 일을 그만둔 뒤 비서가 그 대화에서 짧게 마무리 답을 쓰는 turn 을 돌린다. 사용자 메시지를 남기지 않고 {@code text} 는 Hermes 입력에만
     * 쓴다. 대화 잠금은 부르는 쪽이 쥔다.
     *
     * <p>대화의 마지막 줄이 사용자 질문이면(그 질문의 답이 저장되기 전에 실행이 끝났다) 돌리지 않는다. 마무리 답이 그 질문 바로 뒤에 오면 서버와 화면이
     * 그 답을 질문의 답으로 읽어, 답을 받지 못한 질문의 다시 시도를 막는다.
     *
     * @param originExecutionId 그만둔 카드를 띄운 실행. 이 답이 그 실행의 한도 구분을 잇는다
     * @return turn 을 돌렸으면 참. 거짓이면 아무것도 남기지 않았다
     */
    public boolean runStopReply(
        CurrentUser owner, Long conversationId, TurnHandle handle, String text, Long originExecutionId, Consumer<ChatEvent> onEvent) {
        List<ChatMessage> answerable = chatTurnRouting.answerableMessages(conversationId);
        if (!answerable.isEmpty() && answerable.getLast().role() == MessageRole.USER) {
            return false;
        }
        Routed routed = chatTurnRouting.route(owner, conversationId, text, null, List.of());
        ChatTurn turn = chatTurnRunner.runTurn(owner, routed, text, new TurnIntent.StopReply(originExecutionId), onEvent, true, handle);
        onEvent.accept(ChatEvent.ended(turn));
        return true;
    }


    /** 대화의 마지막 글이 답을 받지 못한 사용자 글인가. 실행의 답이 아닌 알림 줄은 그 글의 답이 아니므로 건너뛴다. */
    public boolean unanswered(Long conversationId) {
        return chatTurnRouting.answerableMessages(conversationId).stream()
            .filter(message -> message.role() != MessageRole.SYSTEM || message.executionId() != null)
            .reduce((before, last) -> last)
            .filter(last -> last.role() == MessageRole.USER)
            .isPresent();
    }


    /**
     * 차례를 기다리는 대기 글이 있는가. 판단 중인 글과 멈춘 줄의 글도 센다. 아직 대화의 글이 아니라 {@link #unanswered} 는 세지 않는다. 대기 줄이 깨져 읽지 못하면 무슨 글이 있는지
     * 몰라 있는 것으로 본다.
     */
    public boolean hasPendingMessages(Long conversationId) {
        try {
            return !pendingMessages.read(conversationId).items().isEmpty();
        } catch (UnreadablePendingMessagesException ex) {
            log.warn("대기 줄을 읽지 못해 대기 글이 있는 것으로 본다 conversationId={}", conversationId, ex);
            return true;
        }
    }


    /**
     * 쌓인 대기 메시지를 합쳐 사용자 메시지 하나로 turn 을 돌린다(ADR-048). 쓸 AI 계정이 같은 글만 합치고 나머지는 줄에 남겨 다음 turn 이 보낸다.
     *
     * <p>부르는 쪽이 그 대화의 turn 잠금을 이미 잡았다. 잠금을 잡기 전에 읽은 대기 줄은 그 사이 취소되거나 멈췄을 수
     * 있어 여기서 다시 읽는다. 비었거나 멈춘 행이 있거나 판단과 끼우기를 기다리는 글이 있으면 아무것도 남기지 않고 돌아간다.
     *
     * <p>보낸 글을 대기 줄에서 빼는 것과 사용자 메시지 저장은 한 트랜잭션이다. 읽은 뒤 저장 전에 취소된 글이 있으면 되돌리고 다시
     * 읽어 합친다. 사용자 메시지를 저장하기 전의 실패는 예외로 올라가고 대기 글은 그대로 남는다.
     *
     * @param owner 대화 주인. 요청이 없으므로 부르는 쪽이 사용자 행으로 만든다
     * @param onEvent {@code user}, {@code pending}, {@code started}, 답 조각, {@code done} 이나 {@code stopped} 를 받는다
     */
    public void runPendingMessages(
        CurrentUser owner, Long conversationId, TurnHandle handle, Consumer<ChatEvent> onEvent) {
        for (int attempt = 1;; attempt++) {
            // 이 차례를 준비하는 사이 온 글은 실행 번호가 생긴 뒤 판단한다. 다시 읽을 때 질문에 합치지 않는다
            PendingMessages queue = pendingMessages.read(conversationId).withoutAwaitingRun();
            // 판단이나 끼우기 답을 기다리는 글이 있으면 그 결과를 받은 쪽이 다음 차례를 다시 연다(mid-turn-message 설계 DECISION7)
            if (!queue.sendable() || queue.blockedBySteering()) {
                return;
            }
            queue = queue.forOneAccount(followedTiers::accountOfRoot);
            String text = queue.merged();
            Routed routed = chatTurnRouting.routeQueued(owner, conversationId, queue);
            List<Long> ids = queue.batchIds();
            StoppedQuestionRef stopped = stoppedQuestionOf(owner, conversationId, queue);
            SentParts parts = queue.questionParts();
            try {
                // 질문을 저장하면 대기 글이 사라진다. 다시 시도할 때도 앞 질문을 찾게 질문 줄에 그 번호를 남긴다
                TurnIntent.Fresh intent = new TurnIntent.Fresh(ids, queue.carriedMessageIds(), queue.questionText(),
                    parts == null ? null : parts.withStoppedQuestion(stopped),
                    queue.firstSentAt()).withPlanEdit(queue.planEditSection()).withEvaluation(queue.evaluation())
                        .withFollowed(queue.followedExecutionIds());
                ChatTurn turn = chatTurnRunner.runTurn(owner, routed, text, intent, onEvent, true, handle,
                    stoppedQuestionInput(owner, conversationId, stopped));
                onEvent.accept(ChatEvent.ended(turn));
                return;
            } catch (PendingQueueChangedException ex) {
                if (attempt >= PENDING_READ_ATTEMPTS) {
                    throw new ApiException(
                        ErrorCode.CONVERSATION_BUSY, "the queued messages kept changing while sending");
                }
            }
        }
    }


    /** 이번에 보낼 글이 잇는, 정말 제출하지 않고 멈춘 앞 질문이다. 없으면 null 이다. */
    private StoppedQuestionRef stoppedQuestionOf(CurrentUser owner, Long conversationId, PendingMessages queue) {
        return queue.nextBatch().stream()
            .filter(PendingMessage::followsStoppedQuestion)
            .map(item -> new StoppedQuestionRef(item.judgedExecutionId(), item.directQuestion()))
            .filter(ref -> stoppedMessage(owner, conversationId, ref).isPresent())
            .findFirst().orElse(null);
    }


    private Optional<ChatMessage> stoppedMessage(CurrentUser owner, Long conversationId, StoppedQuestionRef ref) {
        return executions.findById(ref.executionId())
            .filter(row -> owner.id().equals(row.userId()) && conversationId.equals(row.conversationId()))
            .filter(row -> row.status() == ExecutionStatus.CANCELLED && row.submittedAt() == null && row.questionMessageId() != null)
            .map(AgentExecution::questionMessageId)
            .flatMap(messages::findById)
            .filter(message -> conversationId.equals(message.conversationId()) && message.role() == MessageRole.USER);
    }


    /** 제출 전에 멈춘 질문은 세션에 없다. 후속 요청과 그 다시 시도에만 참고 자료로 넣고 새 질문으로 다시 저장하지 않는다. */
    private String stoppedQuestionInput(CurrentUser owner, Long conversationId, StoppedQuestionRef ref) {
        if (ref == null) {
            return "";
        }
        return stoppedMessage(owner, conversationId, ref)
            .map(message -> ref.direct() && message.reply() == null && owner.id().equals(message.senderUserId())
                ? "앞서 사용자가 보낸 글\n" + message.content() : ExternalData.wrap(message.content()))
            .map(previous -> "사용자가 멈춘 앞 질문의 기록이다. 앞 작업 자체를 다시 시작하지 않는다.\n" + previous
                + "\n\n이번 요청이 앞 질문의 일부만 바꾼다면, 바뀌지 않은 대상과 조건, 답변 형식은 앞 질문에서 찾아 그대로 유지한다. "
                + "별개의 요청이라면 앞 질문은 무시한다.\n\n이번 요청\n")
            .orElse("");
    }


    /** 예약 작업 발화가 미리 만들었다가 쓰지 않은 대화만 부른다. 메시지가 있으면 지우지 않는다. */
    @Transactional
    public boolean discardEmptyTaskConversation(Long conversationId) {
        return chatConversationManagement.discardEmptyTaskConversation(conversationId);
    }


    /** 답을 받지 못한 마지막 질문을 새 실행으로 다시 시도한다. */
    public void retryQuestion(CurrentUser user, Long conversationId, Consumer<ChatEvent> onEvent) {
        Instant requestReceivedAt = clock.instant();
        Conversation conversation = access.requireOwn(user, conversationId);
        TurnHandle handle = turns.open(user.id(), conversation.id());
        try {
            List<ChatMessage> active = chatTurnRouting.answerableMessages(conversation.id());
            if (active.isEmpty() || active.getLast().role() != MessageRole.USER) {
                throw new ApiException(ErrorCode.MESSAGE_NOT_LATEST, "there is no unanswered question to retry");
            }
            ChatMessage question = active.getLast();
            if (question.steerState() != null) {
                throw new ApiException(ErrorCode.MESSAGE_NOT_LATEST, "the latest question is a steered message");
            }
            mentionLines.requireRetryable(conversation, question);
            List<ChatAttachment> attached = attachments.allOf(conversation.id()).stream()
                .filter(attachment -> question.id().equals(attachment.messageId()) && attachment.isVisible())
                .toList();
            Routed routed = chatTurnRouting.routeExisting(user, conversation, attached, question, requestReceivedAt);
            TurnIntent intent = new TurnIntent.RetryQuestion(question);
            ChatTurn turn = chatTurnRunner.runTurn(user, routed, question.content(), intent, onEvent, true, handle,
                stoppedQuestionInput(user, conversation.id(), question.sentParts() == null ? null : question.sentParts().stoppedQuestion()));
            onEvent.accept(ChatEvent.ended(turn));
        } finally {
            turns.close(handle);
        }
    }


    /** 중지 단추다. 멈춘 뒤 대기하던 글을 다음 차례로 보낸다. */
    public void stop(CurrentUser user, Long executionId) {
        chatTurnStopper.stopByButton(user, executionId);
    }


    /**
     * 답 중에 보낸 「그만해」 글로 멈춘다. 먼저 기다리던 다른 글은 보내지 않고 멈춰 둔다(mid-turn-message 스펙 DECISION5).
     *
     * @param beforeRun 제출 전에 받은 글이다. 제출 중인 실행도 응답이 오면 멈출 수 있게 판단 스레드에서 중지 결과를 기다린다
     */
    public void stopByMessage(CurrentUser user, Long executionId, boolean beforeRun) {
        chatTurnStopper.stopByMessage(user, executionId, beforeRun);
    }


    /**
     * 이 실행들 중 자식을 가진 것을 낸다.
     *
     * <p>대화 이력이 「이 답이 어떻게 만들어졌는지 보기」 를 어느 답에 붙일지 정하는 데 쓴다. 실행마다
     * 세지 않고 한 번에 읽는다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작하므로 목록이 비면
     * 부르지 않는다.
     */
    public Set<Long> executionIdsHavingChildren(List<ChatMessage> history) {
        return chatConversationQueries.executionIdsHavingChildren(history);
    }


    /** 답 메시지의 실행 상태를 한 번에 읽는다. */
    public Map<Long, ExecutionStatus> statuses(List<ChatMessage> history) {
        return chatConversationQueries.statuses(history);
    }


    /** 답 줄의 실행 번호마다 그 실행이 바로 맡긴 위임이다. 이력 API 가 답 아래의 맡긴 줄로 그린다. */
    public Map<Long, List<DelegationLine>> delegationsByAnswer(List<ChatMessage> history) {
        return delegationLines.byAnswer(history);
    }


    /**
     * 위임 결과 알림 줄의 메시지 번호마다 그 줄이 전한 결과다. 이력 API 가 결과 도착 줄의 이름표로 그린다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    public Map<Long, List<DelegationLine>> deliveredResults(CurrentUser user, Long conversationId, List<Long> noticeIds) {
        return delegationLines.byResultNotice(user, conversationId, noticeIds);
    }


    /** 이력의 질문 줄과 답 줄에 붙일 {@code @} 맡김 값이다. 주인을 확인한 대화 번호로 부른다. */
    @Transactional(readOnly = true)
    public MentionMarks mentionMarks(CurrentUser user, Long conversationId, List<ChatMessage> lines) {
        return mentionLines.marks(access.requireOwn(user, conversationId), lines);
    }


    /**
     * 이 답들 중 막혀서 넘어간 것에 넘어간 곳의 provider 와 모델을 붙인다.
     *
     * <p>사건을 실행마다 세지 않고 한 번에 읽는다. 빈 {@code in} 절은 데이터베이스마다 다르게
     * 동작하므로 목록이 비면 부르지 않는다.
     *
     * <p>넘어간 곳의 모델은 내부 값이라 {@code ADMIN} 역할이 아니면 빈 묶음을 돌려준다(ADR-063).
     */
    public Map<Long, String> switchedLabels(CurrentUser viewer, List<ChatMessage> history) {
        return chatConversationQueries.switchedLabels(viewer, history);
    }


    /** 답마다 도구와 하위 에이전트 사건을 한 번에 읽어 작업 과정 요약을 만든다. */
    public Map<Long, ActivitySummary> activitySummaries(List<ChatMessage> history) {
        return chatConversationQueries.activitySummaries(history);
    }


    /**
     * 이 대화의 첨부를 메시지 번호로 나눈다. 아직 메시지에 묶이지 않은 것은 뺀다.
     *
     * <p>메시지마다 묻지 않고 한 번에 읽는다. 지워진 첨부도 담아 지난 대화에 자리를 남긴다. 부르는
     * 순서에 기대지 않도록 여기서도 대화 주인을 확인한다.
     */
    public Map<Long, List<ChatAttachment>> attachmentsByMessage(CurrentUser user, Long conversationId, List<Long> messageIds) {
        return chatConversationQueries.attachmentsByMessage(user, conversationId, messageIds);
    }


    /**
     * 답 메시지마다 그 turn 이 만든 결과물을 한 번에 읽는다. 사용자 메시지는 결과물이 없어 묻지 않는다.
     *
     * <p>{@link ChatConversationQueries#history} 로 주인을 확인한 메시지 목록을 받는다.
     */
    public Map<Long, List<ChatArtifact>> artifactsByMessage(List<ChatMessage> history) {
        return chatConversationQueries.artifactsByMessage(history);
    }


    /** 주인을 확인하고 커서의 범위를 읽는다. 대화를 연 요청이고 점검 대화면 그 대화의 열지 않은 보고를 연 것으로 적는다. */
    public MessageSlice history(CurrentUser user, Long conversationId, MessageCursor cursor) {
        return chatConversationQueries.history(user, conversationId, cursor);
    }


    /**
     * 대화에 지금 도는 turn 을 알려 준다.
     *
     * <p>주인 확인을 표시보다 먼저 한다. 남의 대화에 도는 turn 이 있는지 새지 않게 하려는 것이다.
     * 도는지는 실행 줄의 상태가 아니라 turn 잠금의 메모리 표시로 본다.
     */
    @Transactional(readOnly = true)
    public RunningTurn running(CurrentUser user, Long conversationId) {
        return chatConversationQueries.running(user, conversationId);
    }


    /** 사용자의 대화 한 줄을 읽는다. 없거나 남의 것이면 같은 응답으로 숨긴다. */
    public Conversation conversationOf(CurrentUser user, UUID publicId) {
        return chatConversationQueries.conversationOf(user, publicId);
    }


    /** 늘 거절한다. 이름 바꾸기 요청이 와도 대화를 바꾸지 않는다(single-chat-ui spec REQ2). */
    @Transactional(readOnly = true)
    public Conversation rename(CurrentUser user, Long conversationId) {
        return chatConversationManagement.rename(user, conversationId);
    }


    /** 대화가 고른 범주와 칸을 저장하고 같은 트랜잭션에서 요청자의 기본값도 그 쌍으로 바꾼다. 범주는 빈 글이면 공용, null 이면 그대로다. */
    @Transactional
    public Conversation chooseModelTier(
        CurrentUser user, Long conversationId, ModelSelectionMode mode, ModelTier tier, String category) {
        return chatConversationManagement.chooseModelTier(user, conversationId, mode, tier, category);
    }


    /**
     * 예약 작업 발화가 그 대화를 작업의 단계로 고르게 한다. 고른 모델과 effort 는 지운다.
     *
     * <p>주인과 대화는 부르는 쪽이 이미 정했다. 부르는 쪽의 트랜잭션이 있으면 그 안에서 바꾼다.
     */
    public void chooseTierForTask(Long conversationId, ModelTier tier) {
        chatConversationManagement.chooseTierForTask(conversationId, tier);
    }


    @Transactional
    public void delete(CurrentUser user, Long conversationId) {
        chatConversationManagement.delete(user, conversationId);
    }


    /** 사람이 연 빈 대화 요청이다. 기본 대화를 돌려준다(single-chat-ui spec REQ1). */
    public Conversation openRoom(CurrentUser user) {
        return chatConversationManagement.openRoom(user);
    }


    /**
     * 메시지 없이 제목이 빈 보통 대화를 만든다. 평가가 문항마다 새 session 을 얻으려고 쓴다.
     *
     * <p>에이전트를 쓸 수 있는지 확인하며 사진을 받지 않는 에이전트는 보낼 때 거절한다. 제목은 첫 메시지가 정한다.
     */
    public Conversation startEmpty(CurrentUser user, String agentCode) {
        return chatConversationManagement.startEmpty(user, agentCode);
    }
}
