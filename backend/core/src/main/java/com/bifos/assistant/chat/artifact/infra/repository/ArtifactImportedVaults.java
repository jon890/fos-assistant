package com.bifos.assistant.chat.artifact.infra.repository;

import com.bifos.assistant.chat.artifact.infra.projection.ArtifactVaultMetaRow;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 사용자가 작업 폴더에서 가져와 대화가 없는 보관 행을 묻는 저장소다(스펙 workspace REQ21). {@code ChatArtifactRepository} 가 파일 길이
 * 상한에 닿아 따로 둔다.
 */
public interface ArtifactImportedVaults extends Repository<ChatArtifact, Long> {

    /** 그 사용자가 가져온 살아 있는 뿌리 행이다. 제목이 겹치는지 볼 때 쓴다. 본문은 읽지 않는다. */
    @Query("""
            select a.id as id, a.path as path, a.vaultOrigin as vaultOrigin, a.vaultMeta as vaultMeta,
                   a.vaultMetaKeyId as vaultMetaKeyId, a.deletedAt as deletedAt, a.createdAt as createdAt
              from ChatArtifact a
             where a.vaultUserId = :userId
               and a.conversationId is null
               and a.vaultBundleId is null
               and a.deletedAt is null
               and a.vaultMeta is not null
            """)
    List<ArtifactVaultMetaRow> findImportedVaultTitles(@Param("userId") Long userId);
}
