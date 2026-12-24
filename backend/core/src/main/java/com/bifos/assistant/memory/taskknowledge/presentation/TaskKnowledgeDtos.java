package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeItem;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlayKind;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlayMode;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeReviewAction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사용자가 개인 요령을 정리하고 고치는 요청의 형태다. 응답은 계약에서 만든 record 를 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskKnowledgeDtos {
    public record ReviewRequest(@NotNull @Positive Integer expectedRevision, @NotNull TaskKnowledgeReviewAction action) {
    }

    /** overlay 면 {@code lines} 만, 주제 요령이면 {@code content} 만 온다. */
    public record ReviseRequest(@NotNull @Positive Integer expectedRevision, @Size(min = 1, max = TaskKnowledge.CONTENT_MAX) String content,
        @Size(min = 1) List<@NotNull @Valid OverlayLineRequest> lines) {
    }

    public record OverlayLineRequest(@NotNull TaskKnowledgeOverlayKind kind, @NotNull TaskKnowledgeOverlayMode mode, @NotBlank String about,
        @NotBlank String text) {
    }

    /** 응답 한 줄과 그 줄이 들어갈 사이트다. 주제 요령이면 사이트가 null 이다. */
    record SiteItem(String site, TaskKnowledgeItem item) {
    }
}
