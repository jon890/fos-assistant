package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeOrigins;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.application.PersonalTaskKnowledgeReviews;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeCleanup;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.GroupView;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ItemView;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviseRequest;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviewRequest;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 현재 사용자의 개인 요령과 정리 후보를 기억 화면에 낸다. */
@RestController
@RequestMapping("/api/v1/task-knowledge")
@RequiredArgsConstructor
public class TaskKnowledgeController {
    private final CurrentUserProvider current;
    private final TaskKnowledge knowledge;
    private final ServicePlaybooks playbooks;
    private final TaskKnowledgeCleanup cleanup;
    private final PersonalTaskKnowledgeReviews reviews;
    private final MemoryProvenanceLinks provenance;
    private final TaskKnowledgeOrigins origins;
    private final TaskProposalWriter proposals;


    @GetMapping
    public List<GroupView> list(@RequestParam(required = false) String site) {
        CurrentUser user = current.require();
        String filter = site == null ? null : knowledge.resolveSite(user, playbooks, site).orElse("");
        List<Memory> items = knowledge.owned(user).stream()
            .filter(item -> filter == null || filter.equals(TaskKnowledge.siteOf(item))).toList();
        Map<Long, UUID> links = origins.of(user, items);
        Map<Long, List<ProvenanceLink>> marks = provenance.of(user, items);
        var candidates = cleanup.personalCandidates(items);
        Map<String, List<ItemView>> groups = new LinkedHashMap<>();
        for (Memory item : items) {
            groups.computeIfAbsent(TaskKnowledge.siteOf(item), unused -> new ArrayList<>())
                .add(ItemView.from(item, links.get(item.id()), marks.getOrDefault(item.id(), List.of()), candidates.getOrDefault(item.id(), List.of())));
        }
        Map<String, String> titles = new LinkedHashMap<>();
        if (!groups.isEmpty()) {
            playbooks.all().forEach(playbook -> titles.put(playbook.site(), playbook.title()));
        }
        return groups.entrySet().stream().map(entry -> new GroupView(entry.getKey(),
            titles.computeIfAbsent(entry.getKey(), key -> groupTitle(key, entry.getValue())), entry.getValue())).toList();
    }


    @GetMapping("/{id}/revisions")
    public List<RevisionView> revisions(@PathVariable Long id) {
        return knowledge.revisions(current.require(), id).stream()
            .map(row -> new RevisionView(row.id().revision(), row.content(), row.changedAt(), null)).toList();
    }


    @PatchMapping("/{id}")
    public ItemView revise(@PathVariable Long id, @Valid @RequestBody ReviseRequest request) {
        CurrentUser user = current.require();
        String content = request.content().strip();
        if (MemorySecrets.present(content)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "content contains a secret");
        }
        Memory revised = knowledge.revise(user, id, request.expectedRevision(), content);
        var reasons = cleanup.personalCandidates(knowledge.owned(user)).getOrDefault(id, List.of());
        return ItemView.from(revised, origins.of(user, List.of(revised)).get(id), provenance.of(user, List.of(revised)).getOrDefault(id, List.of()), reasons);
    }


    @PostMapping("/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void review(@PathVariable Long id, @Valid @RequestBody ReviewRequest request) {
        reviews.review(current.require(), id, new PersonalTaskKnowledgeReview(request.expectedRevision(), request.action(),
            request.targetId(), request.targetRevision(), request.content()));
    }


    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        knowledge.delete(current.require(), id);
    }


    @PostMapping("/{id}/propose")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void propose(@PathVariable Long id) {
        proposals.submitPersonal(current.require(), id);
    }


    private String groupTitle(String site, List<ItemView> items) {
        if (site == null) {
            return "사이트 없이 하는 일";
        }
        String domain = site.replace('-', '.');
        return PlaybookFormat.siteKey(domain, List.of()).filter(site::equals).isPresent() ? domain : items.getFirst().title();
    }
}
