package com.bifos.assistant.chat.artifact.infra.repository;

import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 결과물 행에 적은 만든 에이전트를 읽고 쓰는 저장소다(스펙 workspace REQ28). {@code ChatArtifactRepository} 가 길어 따로 둔다. */
public interface ArtifactMakerRows extends Repository<ChatArtifact, Long> {

    /** 그 대화와 경로의 가장 새 결과물 행이다. 보관 사본과 파일을 지운 행은 뺀다. */
    Optional<ChatArtifact> findFirstByConversationIdAndPathAndVaultUserIdIsNullAndDeletedAtIsNullOrderByIdDesc(
        Long conversationId, String path);


    /** 묶이지 않은 결과물 행을 다시 쓴 에이전트와 그 시각으로 바꾼다. 행이 지금 파일을 가리키는지 이 시각으로 가린다. 트랜잭션은 {@code ChatArtifactWriter} 가 연다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChatArtifact a
               set a.agentId = :agentId, a.createdAt = :writtenAt
             where a.id = :id
               and a.messageId is null
               and a.vaultUserId is null
            """)
    int changeMaker(@Param("id") Long id, @Param("agentId") Long agentId, @Param("writtenAt") Instant writtenAt);
}
