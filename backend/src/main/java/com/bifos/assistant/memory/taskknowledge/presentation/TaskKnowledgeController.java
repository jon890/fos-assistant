package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.RepoPlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeOrigins;
import com.bifos.assistant.memory.taskknowledge.application.dto.RepoPlaybook;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.GroupView;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ItemView;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviseRequest;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.RevisionView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 현재 사용자가 남긴 개인 요령을 기억 화면에서 다룬다. */
@RestController
@RequestMapping("/api/v1/task-knowledge")
@RequiredArgsConstructor
public class TaskKnowledgeController {
    private final CurrentUserProvider current;
    private final TaskKnowledge knowledge;
    private final RepoPlaybooks playbooks;
    private final MemoryProvenanceLinks provenance;
    private final TaskKnowledgeOrigins origins;


    @GetMapping
    public List<GroupView> list(@RequestParam(required = false) String site) {
        CurrentUser user = current.require();
        String filter = site == null ? null : knowledge.resolveSite(user, playbooks, site).orElse("");
        List<Memory> items = knowledge.owned(user).stream()
            .filter(item -> filter == null || filter.equals(TaskKnowledge.siteOf(item))).toList();
        Map<Long, UUID> links = origins.of(user, items);
        Map<Long, List<ProvenanceLink>> marks = provenance.of(user, items);
        Map<String, List<Memory>> groups = new LinkedHashMap<>();
        for (Memory item : items) {
            groups.computeIfAbsent(TaskKnowledge.siteOf(item), unused -> new ArrayList<>()).add(item);
        }
        return groups.entrySet().stream().map(entry -> new GroupView(entry.getKey(), groupTitle(entry.getKey(), entry.getValue()),
            entry.getValue().stream().map(item -> ItemView.from(item, links.get(item.id()), marks.getOrDefault(item.id(), List.of()))).toList()))
            .toList();
    }


    @GetMapping("/{id}/revisions")
    public List<RevisionView> revisions(@PathVariable Long id) {
        return knowledge.revisions(current.require(), id).stream()
            .map(revision -> new RevisionView(revision.id().revision(), revision.content(), revision.changedAt())).toList();
    }


    @PatchMapping("/{id}")
    public ItemView revise(@PathVariable Long id, @Valid @RequestBody ReviseRequest request) {
        CurrentUser user = current.require();
        String content = request.content().strip();
        if (MemorySecrets.present(content)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "content contains a secret");
        }
        Memory revised = knowledge.revise(user, id, request.expectedRevision(), content);
        return ItemView.from(revised, origins.of(user, List.of(revised)).get(id), provenance.of(user, List.of(revised)).getOrDefault(id, List.of()));
    }


    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        knowledge.delete(current.require(), id);
    }


    private String groupTitle(String site, List<Memory> items) {
        if (site == null) {
            return "사이트 없이 하는 일";
        }
        return playbooks.find(site).map(RepoPlaybook::title).orElseGet(() -> {
            String domain = site.replace('-', '.');
            return playbooks.siteKey(domain).filter(site::equals).isPresent() ? domain : items.getFirst().title();
        });
    }


}
