package com.bifos.assistant.admin.taskknowledge.presentation;

import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.FileView;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.CreateRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.DeleteRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.SiteView;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.KeepRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.SaveRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.RestoreRequest;
import com.bifos.assistant.admin.taskknowledge.presentation.TaskKnowledgeAdminDtos.ConflictView;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeCleanup;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookEditResult;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

@RestController
@RequestMapping("/api/v1/admin/task-knowledge/playbooks")
@RequiredArgsConstructor
public class TaskKnowledgeAdminController {

    private final CurrentUserProvider current;
    private final ServicePlaybooks playbooks;
    private final ServicePlaybookEdits edits;
    private final TaskKnowledgeCleanup cleanup;


    @GetMapping
    public List<SiteView> sites() {
        current.requireAdmin();
        var candidates = cleanup.publicCandidates();
        return playbooks.summaries().stream()
            .map(site -> new SiteView(site.site(), site.title(), site.common(), site.paths(),
                candidates.getOrDefault(site.site(), List.of())))
            .toList();
    }


    @GetMapping("/{site}")
    public FileView read(@PathVariable String site, @RequestParam String path) {
        current.requireAdmin();
        return FileView.of(edits.read(site, path));
    }


    @PostMapping("/{site}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void create(@PathVariable String site, @Valid @RequestBody CreateRequest request) {
        Long editor = current.requireAdmin().id();
        edits.createDirectly(editor, site, request.files());
    }


    @PatchMapping("/{site}")
    public ResponseEntity<?> save(@PathVariable String site, @RequestParam String path, @Valid @RequestBody SaveRequest request) {
        Long editor = current.requireAdmin().id();
        return response(edits.save(editor, site, path, request.expectedRevision(), request.content()));
    }


    @PostMapping("/{site}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void keep(@PathVariable String site, @RequestParam String path, @Valid @RequestBody KeepRequest request) {
        current.requireAdmin();
        cleanup.keepPublic(site, path, request.expectedRevision());
    }


    @PostMapping("/{site}/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String site, @Valid @RequestBody DeleteRequest request) {
        Long editor = current.requireAdmin().id();
        edits.delete(editor, site, request.expectedRevisions());
    }


    @PostMapping("/{site}/restore")
    public ResponseEntity<?> restore(@PathVariable String site, @RequestParam String path, @Valid @RequestBody RestoreRequest request) {
        Long editor = current.requireAdmin().id();
        return response(edits.restore(editor, site, path, request.expectedRevision(), request.restoreRevision()));
    }


    private static ResponseEntity<?> response(PlaybookEditResult result) {
        FileView file = FileView.of(result.history());
        if (!result.conflict()) {
            return ResponseEntity.ok(file);
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ConflictView(ErrorCode.MEMORY_REVISION_CONFLICT.name(), "다른 관리자가 먼저 이 파일을 저장했습니다.", file));
    }
}
