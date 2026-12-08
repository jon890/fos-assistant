package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview.Action;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사용자가 개인 요령을 정리하고 고치는 요청의 형태다. 응답은 계약에서 만든 record 를 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskKnowledgeDtos {
    public record ReviewRequest(@NotNull @Positive Integer expectedRevision, @NotNull Action action,
        @Positive Long targetId, @Positive Integer targetRevision, @Size(max = TaskKnowledge.CONTENT_MAX) String content) {
    }

    public record ReviseRequest(@NotNull @Positive Integer expectedRevision, @NotBlank @Size(max = TaskKnowledge.CONTENT_MAX) String content) {
    }
}
