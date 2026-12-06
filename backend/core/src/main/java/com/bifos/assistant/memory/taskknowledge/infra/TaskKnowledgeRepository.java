package com.bifos.assistant.memory.taskknowledge.infra;

import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TaskKnowledgeRepository extends Repository<Memory, Long> {
    String PERSONAL = "m.collection = '" + MemoryCollection.TASK_KNOWLEDGE + "'"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.ownerUserId = :userId"
        + " and m.entryType = com.bifos.assistant.memory.domain.type.MemoryEntryType.DOCUMENT"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.supersededByMemoryId is null";


    @Query("select m from Memory m where " + PERSONAL + " order by m.documentKey")
    List<Memory> owned(@Param("userId") Long userId);


    /** 같은 버전을 읽은 결과만 기록한다. 본문, 수정 시각, 버전 이력은 그대로다. */
    @Modifying
    @Query("update Memory m set m.lastUsedOn = case when :followed = true then :today else m.lastUsedOn end,"
        + " m.failureCount = case when :followed = true then 0 else m.failureCount + 1 end"
        + " where " + PERSONAL + " and m.id = :id and m.revision = :revision"
        + " and m.retrieval <> com.bifos.assistant.memory.domain.type.MemoryRetrieval.ARCHIVE")
    int record(@Param("userId") Long userId, @Param("id") Long id, @Param("revision") int revision,
        @Param("followed") boolean followed, @Param("today") LocalDate today);
}
