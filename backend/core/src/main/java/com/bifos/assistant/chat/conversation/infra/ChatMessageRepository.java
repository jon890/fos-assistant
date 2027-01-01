package com.bifos.assistant.chat.conversation.infra;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.UserLastMessage;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long>, ChatMessageWrites<ChatMessage> {

    List<ChatMessage> findByConversationIdOrderByIdAsc(Long conversationId);


    /**
     * 그 번호보다 앞선 단위를 최근 것부터 읽는다. 단위는 같은 대화의 다른 줄이 {@code replaces_message_id} 로 가리키지 않는 줄이다(chat-paging 설계
     * DECISION1). 개수는 {@code pageable} 이 정한다.
     */
    @Query("""
            select m from ChatMessage m
            where m.conversationId = :conversationId and m.id < :before
                and not exists (select r.id from ChatMessage r where r.replacesMessageId = m.id)
            order by m.id desc
            """)
    List<ChatMessage> findUnitsBefore(
        @Param("conversationId") Long conversationId, @Param("before") Long before, Pageable pageable);


    /** 그 번호보다 뒤의 단위를 오래된 것부터 읽는다. 단위의 뜻은 {@link #findUnitsBefore} 와 같다. */
    @Query("""
            select m from ChatMessage m
            where m.conversationId = :conversationId and m.id > :after
                and not exists (select r.id from ChatMessage r where r.replacesMessageId = m.id)
            order by m.id asc
            """)
    List<ChatMessage> findUnitsAfter(
        @Param("conversationId") Long conversationId, @Param("after") Long after, Pageable pageable);


    /**
     * 그 사용자의 지난 대화에서 찾을 줄의 번호를 최근 것부터 읽는다. 주인, 지운 대화, 숨긴 대화 종류, 알림 줄, 비서에게 보내지 않은 글, 대신한 이전 답을
     * 여기서 거른다(docs/features/chat/conversation-search/design.md 의 「권한 경계」). 본문은 {@link #findSearchable} 로 나눠 읽는다.
     */
    @Query("""
            select m.id from ChatMessage m join Conversation c on c.id = m.conversationId
            where c.userId = :owner and c.deletedAt is null and c.purpose not in :hidden
                and m.notificationId is null
                and (m.steerState is null or m.steerState not in :unsent)
                and not exists (select r.id from ChatMessage r where r.replacesMessageId = m.id)
                and m.role in :roles and m.id < :before and m.createdAt >= :from and m.createdAt < :until
            order by m.id desc
            """)
    List<Long> findSearchableIds(
        @Param("owner") Long owner, @Param("hidden") Collection<ConversationPurpose> hidden, @Param("unsent") Collection<SteerState> unsent,
        @Param("roles") Collection<MessageRole> roles, @Param("before") Long before, @Param("from") Instant from, @Param("until") Instant until,
        Pageable pageable);


    /** 그 번호 가운데 {@link #findSearchableIds} 의 조건을 지금도 지키는 줄을 최근 것부터 읽는다. 남의 것, 지운 것, 없는 번호는 똑같이 빠진다. */
    @Query("""
            select m from ChatMessage m join Conversation c on c.id = m.conversationId
            where c.userId = :owner and c.deletedAt is null and c.purpose not in :hidden
                and m.notificationId is null
                and (m.steerState is null or m.steerState not in :unsent)
                and not exists (select r.id from ChatMessage r where r.replacesMessageId = m.id)
                and m.id in :ids
            order by m.id desc
            """)
    List<ChatMessage> findSearchable(
        @Param("owner") Long owner, @Param("hidden") Collection<ConversationPurpose> hidden, @Param("unsent") Collection<SteerState> unsent,
        @Param("ids") Collection<Long> ids);


    /** 그 시각까지 그 대화에 남은 마지막 질문이다. 끼워 넣은 글은 빼고 본다. */
    Optional<ChatMessage> findFirstByConversationIdAndRoleAndSteerStateIsNullAndCreatedAtLessThanEqualOrderByIdDesc(
        Long conversationId, MessageRole role, Instant at);


    /** 그 대화의 그 번호 줄들이다. 다른 대화의 번호는 빠진다. */
    List<ChatMessage> findByConversationIdAndIdIn(Long conversationId, Collection<Long> ids);


    /** 그 대화들의 그 번호 줄들이다. 다른 대화의 번호는 빠진다. */
    List<ChatMessage> findByConversationIdInAndIdIn(Collection<Long> conversationIds, Collection<Long> ids);


    /** 그 대화에서 그 줄을 대신한 다음 버전이다. */
    Optional<ChatMessage> findFirstByConversationIdAndReplacesMessageId(Long conversationId, Long replacesMessageId);


    /** 그 대화에서 그 실행들이 남긴 그 역할의 줄이다. 번호 순이다. */
    List<ChatMessage> findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(
        Long conversationId, Collection<Long> executionIds, MessageRole role);


    /** 그 대화들에서 그 실행들이 남긴 그 역할의 줄이다. 번호 순이다. */
    List<ChatMessage> findByConversationIdInAndExecutionIdInAndRoleOrderByIdAsc(
        Collection<Long> conversationIds, Collection<Long> executionIds, MessageRole role);


    /** 그 대화의 그 번호부터 끝까지의 줄이다. 번호 순이다. */
    List<ChatMessage> findByConversationIdAndIdGreaterThanEqualOrderByIdAsc(Long conversationId, Long fromId);


    /** 그 번호 앞에서 turn 을 여는 가장 가까운 줄(steer 가 아닌 내 글이나 알림 줄)이다. */
    Optional<ChatMessage> findFirstByConversationIdAndIdLessThanAndRoleInAndSteerStateIsNullOrderByIdDesc(
        Long conversationId, Long beforeId, Collection<MessageRole> roles);


    /** 그 대화에서 그 실행이 남긴 그 역할의 가장 최근 줄이다. */
    Optional<ChatMessage> findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(
        Long conversationId, Long executionId, MessageRole role);


    /** 그 turn 에 끼워 넣은 말풍선 가운데 그 상태인 것을 받은 순서로 읽는다(ADR-20261116 / run-steer). */
    List<ChatMessage> findBySteerExecutionIdAndSteerStateOrderByIdAsc(Long steerExecutionId, SteerState steerState);


    /** 그 turn 들에 끼워 넣은 말풍선 가운데 그 상태인 것이다. 실행 번호가 비어 있으면 부르지 않는다. */
    List<ChatMessage> findBySteerExecutionIdInAndSteerState(Collection<Long> steerExecutionIds, SteerState steerState);


    /**
     * 대화의 답 메시지가 가리키는 실행 번호를 번호 순으로 읽는다. 메시지 본문은 읽지 않는다.
     *
     * <p>실행이 없는 답 줄은 뺀다. 같은 실행의 답이 여럿이어도 한 번씩만 낸다.
     */
    @Query("""
            select distinct m.executionId from ChatMessage m
            where m.conversationId = :conversationId
                and m.role = com.bifos.assistant.chat.conversation.domain.type.MessageRole.ASSISTANT
                and m.executionId is not null
            order by m.executionId
            """)
    List<Long> findAssistantExecutionIds(@Param("conversationId") Long conversationId);


    /** {@link #findAssistantExecutionIds} 를 그 실행 번호들로 좁힌다. 나눠 받은 이력이 받은 답의 실행만 묻는다. 목록은 비어 있지 않다. */
    @Query("""
            select distinct m.executionId from ChatMessage m
            where m.conversationId = :conversationId
                and m.role = com.bifos.assistant.chat.conversation.domain.type.MessageRole.ASSISTANT
                and m.executionId in :executionIds
            order by m.executionId
            """)
    List<Long> findAssistantExecutionIdsAmong(
        @Param("conversationId") Long conversationId, @Param("executionIds") Collection<Long> executionIds);


    /** 실패한 일 카드에서 결과 답으로 이동할 수 있는 같은 사용자의 같은 대화 실행만 읽는다. */
    @Query("""
            select distinct m.executionId from ChatMessage m
            where m.conversationId = :conversationId
                and m.role = com.bifos.assistant.chat.conversation.domain.type.MessageRole.ASSISTANT
                and m.executionId in :executionIds
                and exists (select 1 from AgentExecution e where e.id = m.executionId
                    and e.userId = :userId and e.conversationId = :conversationId)
            """)
    List<Long> findOwnedAssistantExecutionIdsAmong(
        @Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("executionIds") Collection<Long> executionIds);


    /** 대화에서 그 역할이 처음 남긴 메시지를 읽는다. */
    Optional<ChatMessage> findFirstByConversationIdAndRoleOrderByIdAsc(Long conversationId, MessageRole role);


    /**
     * 대화에서 그 시각 앞에 저장된 가장 늦은 줄이다. 긴 대화에서 최근 줄만 읽으려고 번호 하한을 정한다. {@code (conversation_id, id)} 색인을 끝에서부터 읽다가
     * 처음 맞는 줄에서 멈춘다.
     */
    Optional<ChatMessage> findFirstByConversationIdAndCreatedAtLessThanOrderByIdDesc(Long conversationId, Instant before);


    /**
     * 대화에서 그 번호 뒤에, 그 시각 이후에 저장된 그 역할의 메시지를 번호 순으로 읽는다. 작업 보드가 최근 24시간 답의 선택 카드를 고른다. 번호 하한이 색인
     * 범위를 좁혀 대화 전체를 훑지 않는다.
     */
    List<ChatMessage> findByConversationIdAndIdGreaterThanAndRoleAndCreatedAtGreaterThanEqualOrderByIdAsc(
        Long conversationId, Long afterId, MessageRole role, Instant since);


    /** 대화에서 그 시각까지 저장된 마지막 메시지다. 사람 차례가 된 일 카드를 옮겨 그릴 메시지를 고른다. */
    Optional<ChatMessage> findFirstByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(Long conversationId, Instant at);


    /** 대화에서 그 번호 뒤의 그 역할 메시지를 번호 순으로 읽는다. 개수는 {@code pageable} 이 정한다. */
    List<ChatMessage> findByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(Long conversationId, Long afterId, MessageRole role,
        Pageable pageable);


    /** 대화에서 그 번호 뒤에 대기 줄을 거쳐 보낸 글이다. 번호의 역순이다. 할 일의 시작 글을 보낸 메시지를 찾는다. */
    List<ChatMessage> findByConversationIdAndIdGreaterThanAndRoleAndSentPartsIsNotNullOrderByIdDesc(
        Long conversationId, Long afterId, MessageRole role);


    /** 대화의 마지막 메시지다. */
    Optional<ChatMessage> findFirstByConversationIdOrderByIdDesc(Long conversationId);


    /** 대화에서 그 번호 뒤에 그 역할이 처음 남긴 메시지를 읽는다. 결과 도착 알림 줄 뒤의 첫 답을 찾는다. */
    Optional<ChatMessage> findFirstByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(Long conversationId, Long afterId, MessageRole role);


    /** 그 대화의 그 역할 줄을 최근 것부터 읽는다. 개수는 {@code pageable} 이 정한다. 대화방이 최근 알림 줄에서 요약을 찾는다. */
    List<ChatMessage> findByConversationIdAndRoleOrderByIdDesc(Long conversationId, MessageRole role, Pageable pageable);


    /** 대화에서 대기 줄을 거쳐 보낸 글이다. 바깥 글 판정이 제안의 시작 글을 찾는다. */
    List<ChatMessage> findByConversationIdAndRoleAndSentPartsIsNotNull(Long conversationId, MessageRole role);


    /** 대화에서 그 시각부터 대기 줄을 거쳐 보낸 글이다. 바깥 글 판정이 제안의 시작 글을 찾는다. */
    List<ChatMessage> findByConversationIdAndRoleAndSentPartsIsNotNullAndCreatedAtGreaterThanEqual(
        Long conversationId, MessageRole role, Instant since);


    /** 그 대화에서 사용자가 답장으로 집은 메시지 번호들이다. 기억 판정이 옮긴 줄을 집었는지 본다. */
    @Query("select m.replyMessageId from ChatMessage m where m.conversationId = :conversationId and m.replyMessageId is not null")
    List<Long> findReplyMessageIdsOf(@Param("conversationId") Long conversationId);


    /** 그 시각 뒤에 그 대화에서 사용자가 답장으로 집은 메시지 번호들이다. 기본 대화의 기억 판정이 지금 session 만 본다. */
    @Query("""
            select m.replyMessageId from ChatMessage m
             where m.conversationId = :conversationId and m.replyMessageId is not null and m.createdAt >= :since
            """)
    List<Long> findReplyMessageIdsSince(@Param("conversationId") Long conversationId, @Param("since") Instant since);


    /** 대화에서 그 역할이 그 시각 뒤에 남긴 메시지 수. 먼저 살펴보기가 지난 살펴보기 뒤 사용자가 보낸 메시지를 센다. */
    long countByConversationIdAndRoleAndCreatedAtAfter(Long conversationId, MessageRole role, Instant after);


    /** 그 사람이 그 시각 뒤에 그 대화에 보낸 그 역할의 메시지 수다. 멈춘 구매를 사람이 답했는지 본다. */
    long countByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(Long conversationId, MessageRole role, Long senderUserId,
        Instant after);


    /**
     * 그 사람이 그 시각부터 보내 비서의 답을 연 메시지를 최근 것부터 읽는다. 개수는 {@code pageable} 이 정한다. 답을 다시 받아 실행이 여럿이어도 한 번이다.
     *
     * <p>예약 작업의 지시도 본인의 메시지로 남고, 그것을 다시 시도하거나 스킬로 맡긴 실행은 {@code question_message_id} 까지 갖는다. 그래서 사람이 시작한 일로 적힌
     * 실행만 본다. 그 칸이 빈 옛 실행은 세지 않는다. 지운 대화의 본문은 나중에 지워지므로 대화의 지운 시각도 본다.
     */
    @Query("""
            select m from ChatMessage m
            where m.senderUserId = :userId
                and m.role = com.bifos.assistant.chat.conversation.domain.type.MessageRole.USER
                and m.createdAt >= :since
                and exists (select c.id from Conversation c
                    where c.id = m.conversationId and c.userId = :userId and c.deletedAt is null)
                and m.id in (select e.questionMessageId from AgentExecution e
                    where e.userId = :userId and e.startedAt >= :since and e.questionMessageId is not null
                        and e.fromUnattendedWork = false)
            order by m.createdAt desc, m.id desc
            """)
    List<ChatMessage> findAsksSince(@Param("userId") Long userId, @Param("since") Instant since, Pageable pageable);


    /** 그 실행이 남긴 메시지가 이미 있는지 본다. */
    boolean existsByExecutionId(Long executionId);


    boolean existsByConversationId(Long conversationId);


    /** 그 줄 뒤에 그 역할이 아닌 줄이 있는가. */
    boolean existsByConversationIdAndIdGreaterThanAndRoleNot(Long conversationId, Long id, MessageRole role);


    /** 그 대화에 그 사람이 보낸 그 역할의 메시지가 {@code after} 보다 뒤에 있는가. 기억 지우기의 되돌리기 시간이 쓴다. */
    boolean existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(
        Long conversationId, MessageRole role, Long senderUserId, Instant after);


    /** 그 사람이 그 시각부터 그 대화에 남긴 그 역할의 메시지다. 최근 것부터이고 개수는 {@code pageable} 이 정한다. */
    List<ChatMessage> findByConversationIdAndRoleAndSenderUserIdAndCreatedAtGreaterThanEqualOrderByIdDesc(
        Long conversationId, MessageRole role, Long senderUserId, Instant since, Pageable pageable);


    /**
     * 그 대화의 메시지가 앞선 판을 가리키는 칸을 비운다. 같은 대화의 메시지를 지우기 전에 부른다.
     *
     * <p>{@code replaces_message_id} 의 외래 키가 지우는 순서에 따라 한 문장 삭제를 막을 수 있어서다. 트랜잭션은
     * {@code ConversationPurgeWriter} 가 연다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChatMessage m set m.replacesMessageId = null where m.conversationId = :conversationId")
    int clearReplacesOf(@Param("conversationId") Long conversationId);


    /** 그 대화의 메시지를 모두 지운다. 트랜잭션은 {@code ConversationPurgeWriter} 가 연다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ChatMessage m where m.conversationId = :conversationId")
    int deleteAllOf(@Param("conversationId") Long conversationId);


    /** 평문으로 남은 메시지의 번호를 번호 순으로 읽는다. 빈 본문은 암호화할 것이 없어 뺀다(ADR-20261008 / data-encryption). */
    @Query("""
            select m.id from ChatMessage m
            where m.contentKeyId is null and length(m.storedContent) > 0 and m.id > :after
            order by m.id
            """)
    List<Long> findPlainIds(@Param("after") Long after, Pageable pageable);


    /** 암호문으로 저장된 메시지의 번호를 번호 순으로 읽는다. 풀기 배치가 쓴다. */
    @Query("select m.id from ChatMessage m where m.contentKeyId is not null and m.id > :after order by m.id")
    List<Long> findSealedIds(@Param("after") Long after, Pageable pageable);


    @Query("select count(m) from ChatMessage m where m.contentKeyId is null and length(m.storedContent) > 0")
    long countPlain();


    @Query("select count(m) from ChatMessage m where m.contentKeyId is not null")
    long countSealed();


    /**
     * 메시지 줄을 쓰기 잠금으로 읽는다. 대화 줄을 먼저 잡은 트랜잭션이 쓴다. 잠금 읽기는 가장 최근 커밋을 읽으므로, 이 트랜잭션 앞쪽의 일반 읽기가
     * 잡은 MySQL 스냅샷의 옛 값을 보지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ChatMessage m where m.id = :id")
    Optional<ChatMessage> findByIdForUpdate(@Param("id") Long id);


    /** 메시지 줄을 잠그기 전에 어느 대화 줄을 먼저 잠글지 알아낸다. 본문은 읽지 않는다. */
    @Query("select m.conversationId from ChatMessage m where m.id = :id")
    Optional<Long> findConversationId(@Param("id") Long id);


    @Query("""
            select new com.bifos.assistant.chat.conversation.domain.UserLastMessage(message.senderUserId, max(message.createdAt))
            from ChatMessage message
            where message.role = com.bifos.assistant.chat.conversation.domain.type.MessageRole.USER
                and message.senderUserId in :userIds
            group by message.senderUserId
            """)
    List<UserLastMessage> findLastUserMessages(@Param("userIds") Collection<Long> userIds);
}
