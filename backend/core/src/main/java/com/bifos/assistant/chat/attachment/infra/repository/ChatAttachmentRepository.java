package com.bifos.assistant.chat.attachment.infra.repository;

import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatAttachmentRepository extends JpaRepository<ChatAttachment, Long> {
    /** 엔티티 캐시와 관계없이 보낸 원본의 소유·보관 상태를 다시 확인한다. */
    @Query("""
            select count(a) > 0 from ChatAttachment a join Conversation c on c.id = a.conversationId
             where a.id = :id and a.conversationId = :conversationId and a.uploadedByUserId = :uploadedByUserId
               and c.userId = :uploadedByUserId and c.deletedAt is null and a.messageId is not null
               and a.deletedAt is null and a.deletionRequestedAt is null and a.expiresAt > :now
            """)
    boolean existsByIdAndConversationIdAndUploadedByUserIdAndMessageIdIsNotNullAndDeletedAtIsNullAndExpiresAtAfter(
        Long id, Long conversationId, Long uploadedByUserId, Instant now);


    @Query("""
            select count(a) > 0 from ChatAttachment a join Conversation c on c.id = a.conversationId
             where a.id = :id and a.conversationId = :conversationId and a.uploadedByUserId = :owner
               and c.userId = :owner and c.deletedAt is null
               and a.deletedAt is null and a.deletionRequestedAt is null
            """)
    boolean existsReadable(Long id, Long conversationId, Long owner);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ChatAttachment a where a.id = :id and a.conversationId = :conversationId")
    Optional<ChatAttachment> findForMutation(Long id, Long conversationId);


    /** 첨부는 언제나 대화 번호와 함께 찾는다. 번호만으로 찾으면 남의 대화의 첨부에 닿는다. */
    Optional<ChatAttachment> findByIdAndConversationId(Long id, Long conversationId);


    List<ChatAttachment> findByConversationIdAndIdIn(Long conversationId, Collection<Long> ids);


    List<ChatAttachment> findByConversationIdOrderByIdAsc(Long conversationId);


    List<ChatAttachment> findByConversationIdOrderByMessageIdAscPositionAsc(Long conversationId);


    /** 그 대화의 그 메시지들에 묶인 첨부를 메시지와 자리 순으로 읽는다. 지워진 것도 담는다. */
    List<ChatAttachment> findByConversationIdAndMessageIdInOrderByMessageIdAscPositionAsc(Long conversationId, Collection<Long> messageIds);


    /** 그 대화에서 그림 행 하나로 만든 원고용 사본들. 새것부터다(ADR-20261120 / generated-image-draft). */
    List<ChatAttachment> findByConversationIdAndSourceArtifactIdOrderByIdDesc(Long conversationId, Long sourceArtifactId);


    /** 그 사용자가 가진, 그 행으로 만든 아직 지우지 않은 사본들. 대화를 가리지 않는다. */
    List<ChatAttachment> findBySourceArtifactIdAndUploadedByUserIdAndDeletedAtIsNull(Long sourceArtifactId, Long uploadedByUserId);


    /**
     * 아직 메시지에 묶이지 않았고 지워지지 않은 첨부의 수. 한 번 보낼 때의 장수 상한을 이것으로 본다.
     * 원고에 넣으려고 만든 그림 사본은 보낼 사진이 아니라 세지 않는다.
     */
    @Query("select count(a) from ChatAttachment a where a.conversationId = :conversationId"
        + " and a.messageId is null and a.sourceArtifactId is null and a.deletedAt is null and a.deletionRequestedAt is null")
    long countByConversationIdAndMessageIdIsNullAndDeletedAtIsNull(Long conversationId);


    /**
     * 지울 첨부. 삭제를 요청했거나 보관 기간이 지났거나, 사용자가 올렸지만 {@code unsentBefore} 전에 올리고 보내지 않은 것이다.
     * 원고용 그림 사본은 보내지 않는 것이 정상이라 보관 기간만 따른다.
     */
    @Query("select a from ChatAttachment a where a.deletedAt is null"
        + " and (a.deletionRequestedAt is not null or a.expiresAt <= :now"
        + " or (a.messageId is null and a.sourceArtifactId is null and a.createdAt <= :unsentBefore)) order by a.id")
    List<ChatAttachment> findCleanable(Instant now, Instant unsentBefore);


    /** 아직 묶이지 않았고 지워지지 않은 첨부 하나를 지정한 자리로 묶는다. 원고용 그림 사본은 메시지에 묶지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChatAttachment a
               set a.messageId = :messageId,
                   a.position = :position
             where a.id = :attachmentId
               and a.conversationId = :conversationId
               and a.messageId is null
               and a.sourceArtifactId is null
               and a.deletedAt is null
               and a.deletionRequestedAt is null
            """)
    int attachToMessageAtPosition(
        @Param("messageId") Long messageId,
        @Param("conversationId") Long conversationId,
        @Param("attachmentId") Long attachmentId,
        @Param("position") int position);


    /**
     * 그 대화의 첨부 행을 모두 지운다. 파일은 부르는 쪽이 먼저 지운다.
     * 트랜잭션은 {@code ChatContentMutationCoordinator}가 열고 {@code ConversationPurgeWriter}는 MANDATORY로 참여한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ChatAttachment a where a.conversationId = :conversationId")
    int deleteAllOf(@Param("conversationId") Long conversationId);
}
