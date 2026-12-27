package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.infra.repository.ConversationSessionExecutions;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사람이 보낸 turn 의 실행에서 그 질문을 읽는다(ADR-20261204 / memory-auto-save). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TurnQuestions {
    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final ConversationRepository conversations;
    private final RoomContext rooms;
    private final ConversationSessionExecutions sessions;


    /**
     * 그 실행이 사람이 보낸 turn 이면 질문 원문을 낸다.
     *
     * <p>질문이 그 사용자가 보낸 {@code USER} 메시지가 아니면 없는 것으로 본다. 줄이 어긋나도 바로 저장으로 넘어가지 않게 한다.
     *
     * @param userId 그 실행의 사용자
     */
    public Optional<String> questionOf(Long executionId, Long userId) {
        return question(executionId, userId).map(ChatMessage::content);
    }


    /**
     * 그 질문 가운데 사용자의 말이다. 비서가 쓴 제안의 시작 글을 뺀다({@link ChatMessage#saidByUser}). 사용자가 무엇이라고 했는지를 근거로 허락하는 도구는
     * {@link #questionOf} 대신 이것을 본다. 사람이 시작한 실행인지만 보는 곳은 {@link #questionOf} 를 본다.
     */
    public Optional<String> saidByUser(Long executionId, Long userId) {
        return question(executionId, userId).flatMap(ChatMessage::saidByUser);
    }


    /**
     * 그 질문 가운데 사용자가 직접 쓴 글이다. 여럿이면 줄바꿈으로 잇는다. 단추나 서버가 대신 넣은 글만 있으면 비어 있다({@link ChatMessage#typed}). 글에서 값을 꺼내 저장하는
     * 도구가 본다. 입력창에 붙여 넣은 글은 직접 쓴 글과 가리지 못한다.
     */
    public Optional<String> typedByUser(Long executionId, Long userId) {
        return question(executionId, userId).map(message -> String.join("\n", message.typed())).filter(text -> !text.isBlank());
    }


    /**
     * 옮긴 글이 그 질문 가운데 사용자가 직접 쓴 글에 그대로 있는가. 단추나 서버가 대신 넣은 글과 답장으로 집은 글은 직접 쓴 글이 아니다({@link ChatMessage#typed}).
     * 입력창에 붙여 넣은 글은 직접 쓴 글과 따로 저장하지 않아 여기서 가리지 못한다.
     *
     * @param quote 모델이 옮긴 글. 없거나 빈 글이면 거짓이다
     */
    public boolean typedInQuestion(Long executionId, Long userId, @Nullable String quote) {
        if (quote == null || quote.isBlank()) {
            return false;
        }
        return question(executionId, userId).stream().flatMap(message -> message.typed().stream()).anyMatch(text -> text.contains(quote.strip()));
    }


    /**
     * 그 질문이 사용자가 직접 쓴 글로만 되어 있는가({@link ChatMessage#typedOnly}). 비서가 쓴 글을 단추로 받은 것까지 거르는 곳이 {@link #saidByUser} 대신 본다.
     */
    public boolean typedOnly(Long executionId, Long userId) {
        return question(executionId, userId).filter(ChatMessage::typedOnly).isPresent();
    }


    private Optional<ChatMessage> question(Long executionId, Long userId) {
        return questions
            .messageIdOf(executionId)
            .flatMap(messages::findById)
            .filter(message -> message.role() == MessageRole.USER)
            .filter(message -> Objects.equals(message.senderUserId(), userId));
    }


    /**
     * 그 대화에 기본 대화의 옮긴 줄을 답장으로 집은 사용자 메시지가 있는가. 옮긴 줄은 다른 대화에서 사람 없이 돈 실행의 답이라 그 글이
     * 이 대화의 입력에 들어갔다. 본문이 암호화될 수 있어 집은 줄을 읽은 뒤 머리를 본다.
     *
     * @param since 이 시각 뒤의 메시지만 본다. null 이면 대화 전체다
     */
    private boolean repliedToTransfer(Long conversationId, Instant since) {
        List<Long> picked = since == null
            ? messages.findReplyMessageIdsOf(conversationId)
            : messages.findReplyMessageIdsSince(conversationId, since);
        return !picked.isEmpty() && messages.findAllById(picked).stream().anyMatch(RoomLines::isTransfer);
    }


    /**
     * 도구를 부르지 않고도 바깥 글이 그 대화의 입력에 들어왔는가. 옮긴 줄에 답장했거나, 비서가 쓴 제안의 시작 글을 사용자가 눌러 보낸 때다. 제안은 다른
     * 대화에서 메일이나 웹을 읽은 실행이 쓴 글일 수 있어, 사용자가 직접 한 말로 보지 않는다.
     *
     * @param since 이 시각 뒤의 메시지만 본다. null 이면 대화 전체다
     */
    public boolean outsideTextArrived(Long conversationId, Instant since) {
        return repliedToTransfer(conversationId, since) || startedFromProposal(conversationId, since);
    }


    private boolean startedFromProposal(Long conversationId, Instant since) {
        List<ChatMessage> sent = since == null
            ? messages.findByConversationIdAndRoleAndSentPartsIsNotNull(conversationId, MessageRole.USER)
            : messages.findByConversationIdAndRoleAndSentPartsIsNotNullAndCreatedAtGreaterThanEqual(conversationId, MessageRole.USER, since);
        return sent.stream().filter(message -> message.sentParts() != null)
            .anyMatch(message -> message.sentParts().resumes().stream().anyMatch(ResumeRef::writtenByAssistant));
    }


    /**
     * 기억 판정의 바깥 글 조건(조건 4)이 볼 시작 시각이다. 기본 대화는 지금 Hermes session 의 첫 실행부터 본다. 그 밖의 대화와 첫 실행을
     * 찾지 못한 기본 대화는 비어 있어 대화 전체를 본다(single-chat-ui 스펙 REQ12, 사용자 2026-11-30).
     */
    public Optional<Instant> externalReadSince(Long conversationId) {
        return conversations.findById(conversationId).flatMap(rooms::sessionStartedAt);
    }


    /**
     * 그 session 으로 도는 실행이 볼 시작 시각이다. 맡은 일의 session 은 날이 바뀌어도 이어지므로, 그 session 이 기본 대화의 지금 session 보다 먼저
     * 시작했으면 그 session 의 첫 실행을 맡긴 때부터 본다. 어제 맡은 일이 어제 읽은 메일이 오늘 남긴 기억의 출처에서 빠지지 않게 한다.
     */
    public Optional<Instant> externalReadSince(Long conversationId, String sessionId) {
        return externalReadSince(conversationId).map(since -> {
            Instant started = sessionId == null ? null : sessions.findFirstAskedAt(conversationId, sessionId);
            return started != null && started.isBefore(since) ? started : since;
        });
    }


    /**
     * 할 일을 바로 적고 끝내는 판정의 바깥 글 조건이 볼 시작 시각이다. 기본 대화는 바로 앞 Hermes session 의 첫 실행부터 본다. 날이 바뀌면
     * 앞 session 의 요약이 새 session 의 입력에 붙어 이어지기 때문이다. 그 밖의 대화와, 지금이나 앞 session 을 찾지 못한 기본 대화는 비어
     * 있어 대화 전체를 본다(follow-up-confirm-card 스펙 DECISION16). 공용 제안의 "화면 미확인" 표시를 넘길 읽기 기록도 같은 까닭으로 이 시각부터 본다.
     */
    public Optional<Instant> followUpReadSince(Long conversationId) {
        return conversations.findById(conversationId).flatMap(rooms::previousSessionStartedAt);
    }


    /**
     * 그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행 가운데 {@code since} 뒤에 시작한 것의 번호다. 그 실행의 입력은 이력으로 같은 session 에 남는다.
     *
     * @param since {@link #externalReadSince} 의 시각. null 이면 대화 전체다
     */
    public List<Long> runsWithoutQuestion(Long conversationId, Instant since) {
        return questions.runsWithoutQuestion(conversationId, since);
    }
}
