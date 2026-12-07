package com.bifos.assistant.admin.taskknowledge.presentation;

import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.ConflictView;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.FileView;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.AcceptProposalRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.RejectProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalReviews;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalAcceptance;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/task-knowledge/proposals")
@RequiredArgsConstructor
public class TaskProposalAdminController {
    private final CurrentUserProvider current;
    private final TaskProposalReviews reviews;


    @GetMapping
    public List<TaskProposalView> list(@RequestParam(required = false) String site) {
        current.requireAdmin();
        return reviews.list(site);
    }


    @PostMapping("/{id}/accept")
    public ResponseEntity<ConflictView> accept(@PathVariable Long id, @Valid @RequestBody AcceptProposalRequest request) {
        Long editor = current.requireAdmin().id();
        var conflict = reviews.accept(editor, id, new TaskProposalAcceptance(request.expectedProposalRevision(),
            request.path(), request.expectedRevision(), request.content(), request.files()));
        return conflict.map(latest -> ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ConflictView(ErrorCode.MEMORY_REVISION_CONFLICT.name(), "현재 파일을 다시 확인해 주세요.", FileView.of(latest))))
            .orElseGet(() -> ResponseEntity.noContent().build());
    }


    @PostMapping("/{id}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@PathVariable Long id, @Valid @RequestBody RejectProposalRequest request) {
        current.requireAdmin();
        reviews.reject(id, request.expectedProposalRevision(), request.reason());
    }

}
