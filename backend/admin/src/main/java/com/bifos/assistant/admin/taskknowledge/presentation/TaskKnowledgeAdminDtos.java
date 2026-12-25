package com.bifos.assistant.admin.taskknowledge.presentation;

import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFileHistory;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookRevision;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookCleanupCandidate;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 공용 파일 API가 받거나 돌려주는 값이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskKnowledgeAdminDtos {
    /** {@code common} 은 사이트가 아닌 브라우저 공통 요령이고 목록 맨 앞에 온다. */
    public record SiteView(String site, String title, boolean common, List<String> paths, List<PlaybookCleanupCandidate> cleanupCandidates) {
    }

    public record FileView(Long id, String path, String content, int revision, LocalDate lastUsedOn, List<PlaybookRevision> revisions) {
        static FileView of(PlaybookFileHistory history) {
            var file = history.file();
            return new FileView(file.id(), file.path(), file.content(), file.revision(), file.lastUsedOn(), history.revisions());
        }
    }

    public record CreateRequest(@NotNull Map<String, @NotBlank @Size(max = ServicePlaybookEdits.CONTENT_MAX) String> files) {
    }

    public record SaveRequest(@NotNull @Positive Integer expectedRevision,
        @NotBlank @Size(max = ServicePlaybookEdits.CONTENT_MAX) String content) {
    }

    public record KeepRequest(@NotNull @Positive Integer expectedRevision) {
    }

    /** 확인한 모든 파일의 경로와 버전이다. */
    public record DeleteRequest(@NotEmpty Map<String, @NotNull @Positive Integer> expectedRevisions) {
    }

    public record RestoreRequest(@NotNull @Positive Integer expectedRevision, @NotNull @Positive Integer restoreRevision) {
    }

    public record ConflictView(String code, String message, FileView current) {
    }

    public record AcceptProposalRequest(@NotNull @Positive Integer expectedProposalRevision, String path,
        @Positive Integer expectedRevision, @Size(max = ServicePlaybookEdits.CONTENT_MAX) String content,
        Map<String, @NotBlank @Size(max = ServicePlaybookEdits.CONTENT_MAX) String> files) {
    }

    public record RejectProposalRequest(@NotNull @Positive Integer expectedProposalRevision, @NotBlank @Size(max = 500) String reason) {
    }
}
