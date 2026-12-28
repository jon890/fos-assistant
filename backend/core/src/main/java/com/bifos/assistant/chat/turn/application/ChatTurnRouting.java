package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.reply.application.ReplyTargets;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.chat.turn.application.dto.SkillScope;
import com.bifos.assistant.chat.turn.application.port.TurnSteerLedger;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 대화와 에이전트를 고르고 turn 의 질문을 저장한다. */
@Component
@Slf4j
@RequiredArgsConstructor
class ChatTurnRouting {
    private static final int TITLE_LIMIT = 60;

    private final ConversationRepository conversations;
    private final ConversationWriter conversationWriter;
    private final ConversationAccess access;
    private final ChatMessageRepository messages;
    private final AgentService agents;
    private final AttachmentService attachments;
    private final TurnCancellation turns;
    private final TransactionTemplate transactions;
    private final SkillCommandCatalog skillCommands;
    private final Clock clock;
    private final PendingMessageStore pendingMessages;
    private final UserExecutionLimiter limiter;
    private final ChatConversationQueries chatConversationQueries;
    private final TurnSteerLedger steerLedger;
    private final ReplyTargets replyTargets;
    private final ConversationEntry entry;
    private final RoomConversations rooms;
    private final MemoryForgetting forgetting;
    private final ExecutionQuestions executionQuestions;


    /**
     * 대화와 에이전트를 정하고 어느 경로로 갈지 고른다.
     *
     * <p>첨부 판정을 메시지를 저장하기 전에 모두 끝낸다. 첨부는 대화에 올리므로 첨부가 있으면 대화
     * 번호도 있어야 하고, 그것을 대화를 만들기 전에 본다. 거절은 모두 {@code VALIDATION_FAILED} 다.
     *
     * <p>에이전트를 새 대화를 저장하기 전에 정한다. 새 대화는 요청자의 기본 비서({@link ConversationEntry}), 이어 쓰는 대화는
     * 그 대화의 에이전트다.
     *
     * <p>이 경로는 스킬을 찾지 않고 목록도 읽지 않는다. 서버가 만든 글로 여는 turn 이 쓴다. 사람이 쓴 글이 있는 경로는 {@link SkillScope} 를
     * 넘긴다(ADR-035).
     *
     * <p>새 대화를 저장하기 전에 사용자 자리가 남았는지 본다(ADR-069). 없으면 {@code USER_BUSY} 로 거절하고 아무것도
     * 저장하지 않는다. 그대로 저장하면 거절된 요청마다 그 글을 제목으로 한 빈 대화가 목록에 남는다.
     */
    Routed route(CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds) {
        return route(user, conversationId, text, agentCode, attachmentIds, null, SkillScope.none());
    }


    /** 대기 줄에서 꺼낸 글을 보낸다. 사람이 쓴 글의 자리에서만 스킬을 찾는다. */
    Routed routeQueued(CurrentUser user, Long conversationId, PendingMessages queue) {
        return route(user, conversationId, queue.merged(), null, List.of(), null, SkillScope.ofQueue(queue));
    }


    /** 예약 작업의 지시는 맨 앞의 {@code /이름} 만 본다. 켜진 스킬이 아니면 {@code SKILL_COMMAND_UNKNOWN} 으로 거절한다. */
    Routed routeScheduled(CurrentUser user, Long conversationId, String instruction) {
        return route(user, conversationId, instruction, null, List.of(), null, new SkillScope.ScheduledInstruction());
    }


    /** 답장으로 집은 것({@code reply})도 대화를 저장하기 전에 검사한다(스펙 chat-reference REQ9, REQ14). */
    private Routed route(
        CurrentUser user, Long conversationId, String text, String agentCode, List<Long> attachmentIds, ReplyPick reply,
        SkillScope skills) {
        Instant requestReceivedAt = clock.instant();
        boolean withAttachments = attachmentIds != null && !attachmentIds.isEmpty();
        if (withAttachments && conversationId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "attachments need an existing conversation");
        }
        Conversation existing = conversationId == null ? null : access.requireOwn(user, conversationId);
        Agent agent = existing == null ? entry.startAgent(user, agentCode) : agents.requireById(existing.agentId());
        // 지운 에이전트의 대화는 읽기만 된다. 꺼진 것보다 먼저 봐야 없는 에이전트로 알린다.
        if (agent.isDeleted()) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
        }
        if (!agent.enabled()) {
            throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
        }
        if (withAttachments && !agent.acceptsAttachments()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this agent does not accept attachments");
        }
        requireAttachmentOwner(user, agent, withAttachments);
        SkillCommand command = commandOf(agent, text, skills);
        ReplyRef replyRef = reply == null || existing == null ? null : replyTargets.resolve(existing, reply);
        if (existing == null && !limiter.hasTurnRoom(user.id())) {
            throw new ApiException(ErrorCode.USER_BUSY, "this user has reached the concurrent execution limit");
        }
        Conversation conversation = existing != null
            ? existing
            : conversations.save(Conversation.startedBy(user.id(), titleFrom(text), agent.id(), clock.instant()));
        List<ChatAttachment> attached = attachments.requireAttachable(user.id(), conversation.id(), attachmentIds);
        return new Routed(conversation, agent, attached, command, requestReceivedAt, existing == null, replyRef);
    }


    /**
     * 보내기 요청의 대화와 에이전트다.
     *
     * <p>{@code @} 로 다른 에이전트에게 바로 맡기는 길은 없앴다(비서 중심 대화 스펙 REQ6). 맡길 에이전트가 오면 아무것도 저장하기
     * 전에 {@code VALIDATION_FAILED} 로 거절한다. 답장은 이어 쓰는 대화에서만 받는다. 기본 대화가 아닌 대화(읽기 전용)도
     * {@code VALIDATION_FAILED} 다. 대화 번호가 없으면 기본 대화다.
     *
     * @param skills 이 글에서 스킬을 찾을 자리. 사람이 쓴 글에서만 찾는다
     */
    Routed routeSend(
        CurrentUser user,
        Long conversationId,
        String text,
        String agentCode,
        List<Long> attachmentIds,
        String delegateTo,
        ReplyPick reply,
        SkillScope skills) {
        if (delegateTo != null && !delegateTo.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "delegating with @ is no longer supported");
        }
        if (reply != null && conversationId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "a reply needs an existing conversation");
        }
        if (attachmentIds != null && !attachmentIds.isEmpty() && conversationId == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "attachments need an existing conversation");
        }
        // 대화 없이 온 사람의 보내기는 새 대화를 만들지 않고 기본 대화로 돌린다(single-chat-ui spec REQ1). 기본 비서가 없으면
        // AGENT_NOT_FOUND 다.
        Long target = conversationId != null ? conversationId : rooms.findOrCreate(user).id();
        requireWritable(user, access.requireOwn(user, target));
        return route(user, target, text, agentCode, attachmentIds, reply, skills);
    }


    /**
     * 기본 대화가 아닌 대화는 읽기 전용이다(single-chat-ui spec REQ2). {@link #route} 는 자동 turn 과 예약 turn 도 쓰므로 사람의 보내기만 여기서 막는다.
     *
     * <p>주인과 지움을 확인한 바로 뒤, 에이전트 판정과 스킬 목록 조회보다 먼저 본다. 그래야 글이 평문이든 {@code /이름} 이든 같은
     * {@code VALIDATION_FAILED} 로 거절하고 Hermes 를 부르지 않는다. 지운 에이전트의 대화는 지금처럼 {@link #route} 가
     * {@code AGENT_NOT_FOUND} 로 거절하게 건너뛴다.
     */
    private void requireWritable(CurrentUser user, Conversation conversation) {
        if (!entry.writable(user, conversation) && !agents.requireById(conversation.agentId()).isDeleted()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this conversation is read-only");
        }
    }


    /**
     * 그 대화의 turn 잠금과 사용자 자리를 얻는다.
     *
     * <p>{@link #route} 가 새 대화를 저장하기 전에 자리를 보았지만, 그 사이 다른 요청이 자리를 채우면 여기서
     * {@code USER_BUSY} 가 난다. 그때 방금 만든 빈 대화를 지우고 다시 던진다. 지우다 실패하면 경고 로그만 남기고 원래
     * 예외를 던진다.
     */
    TurnHandle openTurn(CurrentUser user, Routed routed) {
        try {
            return turns.open(user.id(), routed.conversation().id());
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY && routed.created()) {
                deleteCreatedConversation(routed.conversation().id());
            }
            throw ex;
        }
    }


    void deleteCreatedConversation(Long conversationId) {
        try {
            conversations.deleteById(conversationId);
        } catch (RuntimeException ex) {
            log.warn("사용자 실행 한도로 거절한 요청의 빈 대화를 지우지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 적용할 스킬 하나를 고른다. 없으면 {@code null} 이다. 사람이 쓴 글에서는 {@code /이름} 가운데 켜진 스킬과 처음으로 정확히 일치하는 하나이고, 켜지지 않은 이름은
     * 보통 글로 둔다. 질문 카드의 답은 맨 앞만 본다. 서버가 만든 글과 바깥에서 온 글에서는 찾지 않는다.
     *
     * <p>켜진 스킬 목록을 읽다 Hermes 가 실패하면 그 예외가 그대로 올라간다. 그 에이전트를 쓸 수 있는지는 부르기 전에 이미
     * 판정했으므로 목록을 읽을 때 다시 보지 않는다.
     */
    private SkillCommand commandOf(Agent agent, String text, SkillScope skills) {
        return switch (skills) {
            case SkillScope.None ignored -> null;
            case SkillScope.ScheduledInstruction ignored -> scheduledCommandOf(agent, text);
            case SkillScope.Typed typed -> SkillCommand.findEnabled(text, typed, name -> skillCommands.enabledNames(agent).contains(name)).orElse(null);
        };
    }


    /** 예약 작업은 지시의 맨 앞에 적은 스킬이 꺼지면 발화를 실패로 닫는다. */
    private SkillCommand scheduledCommandOf(Agent agent, String text) {
        SkillCommand command = SkillCommand.parse(text).orElse(null);
        if (command == null) {
            return null;
        }
        if (!skillCommands.enabledNames(agent).contains(command.name())) {
            throw new ApiException(ErrorCode.SKILL_COMMAND_UNKNOWN, "this agent has no enabled skill with that name");
        }
        return command;
    }


    /**
     * 빈 대화를 먼저 만든 경우 첫 메시지로 제목을 채운다.
     *
     * <p>{@link #route} 에서 채우지 않는다. 그 뒤 첨부 묶기가 실패해 메시지가 되돌려져도 제목만 남기
     * 때문이다. 첨부를 받는 경로는 메시지 저장과 같은 트랜잭션에서 부른다.
     */
    void fillBlankTitle(Conversation conversation, String text) {
        if (conversation.title().isBlank()) {
            conversationWriter.fillTitleIfBlank(conversation, titleFrom(text));
        }
    }


    /**
     * 다시 시도할 대화의 에이전트를 정한다. 저장된 질문의 스킬은 처음 보낼 때와 같게 판별한다.
     *
     * @throws ApiException 예약 작업의 지시 맨 앞에 적은 스킬이 켜져 있지 않으면 {@code SKILL_COMMAND_UNKNOWN}
     */
    Routed routeExisting(
        CurrentUser user,
        Conversation conversation,
        List<ChatAttachment> attached,
        ChatMessage question,
        Instant requestReceivedAt) {
        Agent agent = agents.requireById(conversation.agentId());
        if (agent.isDeleted()) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
        }
        if (!agent.enabled()) {
            throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
        }
        requireAttachmentOwner(user, agent, !attached.isEmpty());
        SkillCommand command = commandOf(agent, question.content(), SkillScope.ofQuestion(question.content(), question.sentParts()));
        return new Routed(conversation, agent, attached, command, requestReceivedAt, false, question.reply());
    }


    static void requireAttachmentOwner(CurrentUser user, Agent agent, boolean withAttachments) {
        if (!withAttachments) {
            return;
        }
        if (!agent.acceptsAttachmentsFrom(user.id())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this agent does not accept attachments");
        }
    }


    /**
     * 확인한 카드의 답이면 그 카드가 든 답을 글의 경계에 남긴다. 카드와 이 글 사이에 다른 글이 먼저 저장됐으면 카드를 가리킨 글로도 남긴다. 그대로 두면 카드가 열린 채 남아 같은 카드의 답이 한 번 더 이어 하기로 지난다. 카드 바로 다음에 놓이는
     * 답은 그대로도 카드를 닫으므로 화면에 답장으로 보이지 않게 둔다.
     */
    private SentParts answeringCard(Conversation conversation, ReplyRef reply, TurnIntent.Fresh fresh, String text) {
        if (fresh.answeredCardId() == null || fresh.parts() != null) {
            return fresh.parts();
        }
        boolean pointed = reply == null
            && messages.existsByConversationIdAndIdGreaterThanAndRoleNot(conversation.id(), fresh.answeredCardId(), MessageRole.SYSTEM);
        return SentParts.ofCardAnswer(fresh.answeredCardId(), pointed, text, clock.instant());
    }


    /**
     * 이 turn 의 질문을 남기고, 사람이 보낸 질문이면 그 메시지 번호를 돌려준다.
     *
     * @param reply 답장으로 집은 것. 새 질문 줄에 적는다. 답장이 아니면 null
     * @return 새 질문이면 방금 저장한 메시지, 다시 시도면 이미 있는 질문의 번호. 사람 없이 열린 turn 이면 null 이다
     */
    Long saveQuestion(
        CurrentUser user,
        Conversation conversation,
        String text,
        List<Long> attachmentIds,
        ReplyRef reply,
        TurnIntent intent,
        Consumer<ChatEvent> onEvent) {
        if (intent instanceof TurnIntent.ProactiveCheck proactive) {
            if (!proactive.check().notifyStart()) {
                return null;
            }
            // 질문 대신 시작 알림 줄 하나를 남긴다. 제목, 자동 turn 수, 대기 줄은 건드리지 않는다.
            ChatMessage notice = transactions.execute(status -> messages.save(
                ChatMessage.fromSystem(conversation.id(), proactive.check().startNotice(), clock.instant())));
            onEvent.accept(ChatEvent.system(conversation.publicId(), notice.id(), notice.content()));
            return null;
        }
        // 다시 시도는 질문을 이미 저장했다. 자동 turn 의 알림 줄은 이 turn 을 열기 전에 저장했다.
        if (intent instanceof TurnIntent.Scheduled scheduled) {
            // 알림 줄, 지시, 자동 turn 수 초기화가 함께 남거나 함께 빠진다. 사람이 질문한 것과 같게 자동 turn 수를 새로 센다.
            List<ChatMessage> saved = transactions.execute(status -> {
                Instant savedAt = clock.instant();
                ChatMessage line = messages.save(ChatMessage.fromSystem(conversation.id(), scheduled.notice(), savedAt));
                fillBlankTitle(conversation, text);
                ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), text, savedAt)
                    .withSentParts(SentParts.ofSchedule(text, savedAt)));
                conversationWriter.resetAutoTurns(conversation.id());
                return List.of(line, question);
            });
            ChatMessage line = saved.get(0);
            ChatMessage question = saved.get(1);
            onEvent.accept(ChatEvent.system(conversation.publicId(), line.id(), line.content()));
            onEvent.accept(ChatEvent.user(conversation.publicId(), question.id(), text));
            return null;
        }
        if (intent instanceof TurnIntent.RetryQuestion retry) {
            return retry.question() == null ? null : retry.question().id();
        }
        if (intent instanceof TurnIntent.LoginContinuation continuation) {
            // 사람이 마친 카드에서 이어지는 turn 이라 카드를 띄운 turn 의 질문을 잇는다. 질문 없는 실행(출처 `UNATTENDED`)으로 세지 않는다(ADR-20261204 / memory-auto-save)
            return continuation.originExecutionId() == null ? null : executionQuestions.messageIdOf(continuation.originExecutionId()).orElse(null);
        }
        if (!(intent instanceof TurnIntent.Fresh fresh)) {
            return null;
        }
        if (fresh.savedQuestionId() != null) {
            conversationWriter.resetAutoTurns(conversation.id());
            conversationWriter.showInList(conversation.id());
            settleForgets(user, conversation);
            return fresh.savedQuestionId();
        }
        List<Long> pendingIds = fresh.pendingIds();
        // 이미 대화에 보인 steer 말풍선은 새 메시지로 다시 남기지 않고 그 한 줄만 바꾼다(ADR-20261116 / run-steer, mid-turn-message 설계).
        List<Long> carriedIds = fresh.carriedMessageIds();
        String questionText = fresh.questionText() != null ? fresh.questionText() : text;
        boolean newQuestion = !questionText.isEmpty();
        ChatMessage question = transactions.execute(status -> {
            ChatMessage saved = null;
            if (newQuestion) {
                fillBlankTitle(conversation, questionText);
                saved = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), questionText, clock.instant())
                    .replyTo(reply)
                    .withSentParts(answeringCard(conversation, reply, fresh, questionText)));
                attachments.attach(saved.id(), conversation.id(), attachmentIds);
            }
            if (!carriedIds.isEmpty()) {
                steerLedger.carryForward(conversation.id(), carriedIds);
            }
            // 사람이 질문했으니 사용자의 질문 없이 연 turn 의 수를 새로 센다.
            conversationWriter.resetAutoTurns(conversation.id());
            // 사람이 질문했으니 「보고할 것 없음」 으로 숨긴 대화를 다시 목록에 보인다.
            conversationWriter.showInList(conversation.id());
            // 대기 줄에서 보낸 글을 빼는 것과 그 글을 사용자 메시지로 남기는 것은 함께 남거나 함께 빠진다.
            // 읽은 글 가운데 하나라도 줄에 없으면 읽은 뒤 취소됐다. 취소한 글을 보내지 않게 되돌린다.
            if (!pendingIds.isEmpty()) {
                pendingMessages.change(conversation.id(), queue -> {
                    // 읽은 뒤 판단, 끼우기, 멈춤을 기다리는 글이 생겼으면 그 결과를 기다려야 한다. 판단 중인 글을 보내지 않게 되돌린다(rule-68)
                    if (!queue.containsAll(pendingIds) || queue.items().stream()
                        .anyMatch(item -> item.holdsTurn() && (pendingIds.contains(item.id()) || !item.awaitsRun()))) {
                        throw new PendingQueueChangedException();
                    }
                    return queue.without(pendingIds);
                });
            }
            return saved;
        });
        if (question != null) {
            settleForgets(user, conversation);
        }
        if (!carriedIds.isEmpty()) {
            steerLedger.announce(conversation, carriedIds);
        }
        if (!pendingIds.isEmpty()) {
            if (question != null) {
                onEvent.accept(ChatEvent.user(conversation.publicId(), question.id(), questionText, fresh.parts()));
            }
            onEvent.accept(ChatEvent.pending(conversation.publicId()));
        } else {
            // 대기 줄에서 꺼낸 질문은 앞 turn 이 끝난 뒤에 저장된다. 그 사이 만든 보고를 사용자가 본 것으로 적지 않는다.
            chatConversationQueries.markCheckReportsRead(user, conversation);
        }
        // 새 메시지 없이 말풍선만 보낸 turn 은 첫 말풍선이 질문이다.
        return question != null ? question.id() : carriedIds.getFirst();
    }


    /** 다음 메시지를 저장했으니 이 대화에서 지운 기억을 확정한다. 확정이 실패해도 turn 을 막지 않고, 한 시간마다 도는 확정이 다시 본다. */
    private void settleForgets(CurrentUser user, Conversation conversation) {
        try {
            forgetting.settleCaptured(user.id(), conversation.id());
        } catch (RuntimeException ex) {
            log.warn("memory forget settle failed conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
        }
    }


    List<ChatMessage> activeMessages(Long conversationId) {
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversationId);
        Set<Long> replaced = history.stream()
            .map(ChatMessage::replacesMessageId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        return history.stream()
            .filter(message -> !replaced.contains(message.id()))
            .toList();
    }


    /**
     * 다시 시도가 마지막 질문을 찾을 메시지다. 기본 대화에 turn 잠금 없이 끼어든 옮긴 줄과 알림 줄, 비서에게 보내지 않은 답 중 글을 뺀다. 그 줄이 답 뒤나
     * 질문과 답 사이에 끼어도 다시 시도가 막히지 않게 한다(single-chat-ui 설계 DECISION29).
     */
    List<ChatMessage> answerableMessages(Long conversationId) {
        return activeMessages(conversationId).stream().filter(message -> !RoomLines.skippedForAnswer(message)).toList();
    }


    static String titleFrom(String text) {
        String single = text.strip().replaceAll("\\s+", " ");
        return single.length() <= TITLE_LIMIT ? single : single.substring(0, TITLE_LIMIT);
    }
}
