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
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviseRequest;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviewRequest;
import com.bifos.assistant.memory.presentation.MemoryViews;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeCleanupReason;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeGroup;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeItem;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeReviewAction;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeRevision;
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
    public List<TaskKnowledgeGroup> list(@RequestParam(required = false) String site) {
        CurrentUser user = current.require();
        String filter = site == null ? null : knowledge.resolveSite(user, playbooks, site).orElse("");
        List<Memory> items = knowledge.owned(user).stream()
            .filter(item -> filter == null || filter.equals(TaskKnowledge.siteOf(item))).toList();
        Map<Long, UUID> links = origins.of(user, items);
        Map<Long, List<ProvenanceLink>> marks = provenance.of(user, items);
        var candidates = cleanup.personalCandidates(items);
        Map<String, List<TaskKnowledgeItem>> groups = new LinkedHashMap<>();
        for (Memory item : items) {
            groups.computeIfAbsent(TaskKnowledge.siteOf(item), unused -> new ArrayList<>())
                .add(item(item, links.get(item.id()), marks.getOrDefault(item.id(), List.of()), candidates.getOrDefault(item.id(), List.of())));
        }
        Map<String, String> titles = new LinkedHashMap<>();
        if (!groups.isEmpty()) {
            playbooks.all().forEach(playbook -> titles.put(playbook.site(), playbook.title()));
        }
        return groups.entrySet().stream().map(entry -> new TaskKnowledgeGroup(entry.getKey(),
            titles.computeIfAbsent(entry.getKey(), key -> groupTitle(key, entry.getValue())), entry.getValue())).toList();
    }


    @GetMapping("/{id}/revisions")
    public List<TaskKnowledgeRevision> revisions(@PathVariable Long id) {
        return knowledge.revisions(current.require(), id).stream()
            .map(row -> new TaskKnowledgeRevision(row.id().revision(), row.content(), row.changedAt(), null)).toList();
    }


    @PatchMapping("/{id}")
    public TaskKnowledgeItem revise(@PathVariable Long id, @Valid @RequestBody ReviseRequest request) {
        CurrentUser user = current.require();
        String content = request.content().strip();
        if (MemorySecrets.present(content)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "content contains a secret");
        }
        Memory revised = knowledge.revise(user, id, request.expectedRevision(), content);
        var reasons = cleanup.personalCandidates(knowledge.owned(user)).getOrDefault(id, List.of());
        return item(revised, origins.of(user, List.of(revised)).get(id), provenance.of(user, List.of(revised)).getOrDefault(id, List.of()), reasons);
    }


    @PostMapping("/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void review(@PathVariable Long id, @Valid @RequestBody ReviewRequest request) {
        reviews.review(current.require(), id, new PersonalTaskKnowledgeReview(request.expectedRevision(), action(request.action()),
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


    private static PersonalTaskKnowledgeReview.Action action(TaskKnowledgeReviewAction action) {
        return switch (action) {
            case KEEP -> PersonalTaskKnowledgeReview.Action.KEEP;
            case ARCHIVE -> PersonalTaskKnowledgeReview.Action.ARCHIVE;
            case MERGE -> PersonalTaskKnowledgeReview.Action.MERGE;
        };
    }


    /** 개인 요령 한 줄이다. 풀지 못한 줄의 본문은 빈 글이고, 출처 표시는 기억 화면과 같은 모양으로 낸다. 화면이 같은 출처 컴포넌트로 그린다. */
    private static TaskKnowledgeItem item(Memory item, UUID conversationId, List<ProvenanceLink> marks, List<TaskKnowledgeCleanupReason> reasons) {
        return new TaskKnowledgeItem(item.id(), item.title(), item.readable() ? item.content() : "", item.revision(), item.lastUsedOn(),
            item.retrieval() == MemoryRetrieval.ARCHIVE, reasons, conversationId, MemoryViews.provenance(marks));
    }


    private String groupTitle(String site, List<TaskKnowledgeItem> items) {
        if (site == null) {
            return "사이트 없이 하는 일";
        }
        String domain = site.replace('-', '.');
        return PlaybookFormat.siteKey(domain, List.of()).filter(site::equals).isPresent() ? domain : items.getFirst().title();
    }
}
