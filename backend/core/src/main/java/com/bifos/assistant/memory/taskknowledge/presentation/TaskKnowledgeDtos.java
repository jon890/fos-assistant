package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview.Action;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskKnowledgeCleanupReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 기억 화면에 보내는 개인 요령과 사용자가 고치는 본문의 형태다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskKnowledgeDtos {
    public record GroupView(String site, String title, List<ItemView> items) {
    }

    public record ItemView(Long id, String title, String content, int revision, LocalDate lastUsedOn, UUID conversationId,
        List<ProvenanceLink> provenance, boolean archived, List<TaskKnowledgeCleanupReason> cleanupReasons) {
        static ItemView from(Memory item, UUID conversationId, List<ProvenanceLink> marks, List<TaskKnowledgeCleanupReason> reasons) {
            return new ItemView(item.id(), item.title(), item.readable() ? item.content() : "", item.revision(), item.lastUsedOn(), conversationId, marks,
                item.retrieval() == MemoryRetrieval.ARCHIVE, reasons);
        }
    }

    public record RevisionView(int revision, String content, Instant changedAt, String changedBy) {
    }

    public record ReviewRequest(@NotNull @Positive Integer expectedRevision, @NotNull Action action,
        @Positive Long targetId, @Positive Integer targetRevision, @Size(max = TaskKnowledge.CONTENT_MAX) String content) {
    }

    public record ReviseRequest(@NotNull @Positive Integer expectedRevision, @NotBlank @Size(max = TaskKnowledge.CONTENT_MAX) String content) {
    }
}
