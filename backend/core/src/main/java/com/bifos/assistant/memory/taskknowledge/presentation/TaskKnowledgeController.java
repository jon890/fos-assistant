package com.bifos.assistant.memory.taskknowledge.presentation;

import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOwnProposal;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlayMode;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlayKind;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlayLine;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeOverlay;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayView;
import com.bifos.assistant.memory.taskknowledge.application.OwnTaskProposals;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlays;
import com.bifos.assistant.memory.taskknowledge.application.PersonalLayers;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeOrigins;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.application.PersonalTaskKnowledgeReviews;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeCleanup;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviseRequest;
import com.bifos.assistant.memory.taskknowledge.presentation.TaskKnowledgeDtos.ReviewRequest;
import com.bifos.assistant.memory.presentation.MemoryViews;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeGroup;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeItem;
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
    private final PersonalLayers layers;
    private final TaskOverlays overlays;
    private final OwnTaskProposals proposals;


    @GetMapping
    public List<TaskKnowledgeGroup> list(@RequestParam(required = false) String site) {
        CurrentUser user = current.require();
        String filter = site == null ? null : layers.resolveSite(user, site).orElse("");
        List<Memory> items = knowledge.owned(user).stream()
            .filter(item -> filter == null || filter.equals(TaskKnowledge.siteOf(item))).toList();
        Map<String, List<TaskKnowledgeItem>> groups = new LinkedHashMap<>();
        views(user, items).forEach((id, view) -> groups.computeIfAbsent(view.site(), unused -> new ArrayList<>()).add(view.item()));
        Map<String, List<TaskKnowledgeOwnProposal>> pending = new LinkedHashMap<>();
        proposals.list(user).stream().filter(proposal -> filter == null || filter.equals(proposal.site())).forEach(proposal -> {
            groups.computeIfAbsent(proposal.site(), unused -> new ArrayList<>());
            pending.computeIfAbsent(proposal.site(), unused -> new ArrayList<>()).add(new TaskKnowledgeOwnProposal(proposal.id(), proposal.section(),
                proposal.sectionTitle(), proposal.content(), proposal.sectionChanged()));
        });
        Map<String, String> titles = new LinkedHashMap<>();
        if (!groups.isEmpty()) {
            playbooks.all().forEach(playbook -> titles.put(playbook.site(), playbook.title()));
        }
        return groups.entrySet().stream().map(entry -> new TaskKnowledgeGroup(entry.getKey(),
            titles.computeIfAbsent(entry.getKey(), TaskKnowledgeController::groupTitle), entry.getValue(),
            pending.getOrDefault(entry.getKey(), List.of()))).toList();
    }


    @GetMapping("/{id}/revisions")
    public List<TaskKnowledgeRevision> revisions(@PathVariable Long id) {
        return knowledge.revisions(current.require(), id).stream()
            .map(row -> new TaskKnowledgeRevision(row.id().revision(), row.content(), row.changedAt(), null)).toList();
    }


    @PatchMapping("/{id}")
    public TaskKnowledgeItem revise(@PathVariable Long id, @Valid @RequestBody ReviseRequest request) {
        CurrentUser user = current.require();
        Memory revised = TaskKnowledge.siteOf(knowledge.personal(user, id)) == null ? reviseTopic(user, id, request) : reviseOverlay(user, id, request);
        return views(user, List.of(revised)).get(id).item();
    }


    private Memory reviseTopic(CurrentUser user, Long id, ReviseRequest request) {
        if (request.content() == null || request.content().isBlank() || request.lines() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "주제 요령은 본문으로 고쳐 주세요.");
        }
        String content = request.content().strip();
        if (MemorySecrets.present(content)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "content contains a secret");
        }
        return knowledge.revise(user, id, request.expectedRevision(), content);
    }


    private Memory reviseOverlay(CurrentUser user, Long id, ReviseRequest request) {
        if (request.lines() == null || request.content() != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "사이트의 절에 덧댄 줄을 나눠 보내 주세요.");
        }
        return overlays.revise(user, id, request.expectedRevision(), request.lines().stream()
            .map(line -> new TaskOverlay.Line(OverlayKind.valueOf(line.kind().name()), OverlayMode.valueOf(line.mode().name()), line.about(), line.text()))
            .toList());
    }


    @PostMapping("/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void review(@PathVariable Long id, @Valid @RequestBody ReviewRequest request) {
        reviews.review(current.require(), id, new PersonalTaskKnowledgeReview(request.expectedRevision(),
            PersonalTaskKnowledgeReview.Action.valueOf(request.action().name())));
    }


    /** 내가 낸 열린 제안에서 나를 뺀다. 남의 제안이거나 이미 처리됐으면 없는 것과 같은 404 다. */
    @DeleteMapping("/proposals/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable Long id) {
        proposals.withdraw(current.require(), id);
    }


    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        knowledge.delete(current.require(), id);
    }


    /** 개인 요령마다 화면에 보일 모양이다. 풀지 못한 줄의 본문은 빈 글이고, 출처 표시는 기억 화면과 같은 모양으로 낸다. 화면이 같은 출처 컴포넌트로 그린다. */
    private Map<Long, TaskKnowledgeDtos.SiteItem> views(CurrentUser user, List<Memory> items) {
        Map<Long, UUID> links = origins.of(user, items);
        Map<Long, List<ProvenanceLink>> marks = provenance.of(user, items);
        Map<Long, OverlayView> overlaid = overlays.views(items);
        var candidates = cleanup.personalCandidates(items, overlays.unplaced(items));
        Map<Long, TaskKnowledgeDtos.SiteItem> views = new LinkedHashMap<>();
        for (Memory item : items) {
            views.put(item.id(), new TaskKnowledgeDtos.SiteItem(TaskKnowledge.siteOf(item), new TaskKnowledgeItem(item.id(), item.title(),
                item.readable() ? item.content() : "", item.revision(), item.lastUsedOn(), item.retrieval() == MemoryRetrieval.ARCHIVE,
                candidates.getOrDefault(item.id(), List.of()), links.get(item.id()), MemoryViews.provenance(marks.getOrDefault(item.id(), List.of())),
                overlay(overlaid.get(item.id())))));
        }
        return views;
    }


    private static TaskKnowledgeOverlay overlay(OverlayView view) {
        return view == null ? null : new TaskKnowledgeOverlay(view.section(), view.sectionTitle(), view.sectionExists(), view.lines().stream()
            .map(line -> new TaskKnowledgeOverlayLine(TaskKnowledgeOverlayKind.valueOf(line.kind().name()),
                TaskKnowledgeOverlayMode.valueOf(line.mode().name()), line.about(), line.text()))
            .toList());
    }


    private static String groupTitle(String site) {
        if (site == null) {
            return "사이트 없이 하는 일";
        }
        String domain = site.replace('-', '.');
        return PlaybookFormat.siteKey(domain, List.of()).filter(site::equals).isPresent() ? domain : site;
    }
}
