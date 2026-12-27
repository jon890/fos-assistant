package com.bifos.assistant.memory.taskknowledge.application;

import static com.bifos.assistant.memory.domain.MemoryCollection.TASK_KNOWLEDGE;

import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayView;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteResult;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteResult.Outcome;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalOverlay;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 공용 절에 덧대는 요청자의 overlay 를 검사해 저장하고, 화면에 보일 모양으로 낸다. 사용자와 절마다 하나다. */
@Service
@RequiredArgsConstructor
public class TaskOverlays {
    private final TaskKnowledge knowledge;
    private final TaskOverlayRules rules;
    private final ServicePlaybooks playbooks;
    private final MemoryRepository memories;
    private final MemoryRevisionWriter revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryCaptureLimit limit;


    /** 비서가 보낸 한 절의 줄 전체를 저장한다. 하나라도 걸리면 아무 줄도 저장하지 않는다. */
    @Transactional
    public OverlayWriteResult write(CurrentUser user, OverlayWriteRequest request) {
        String section = TaskOverlay.sectionKey(request.section());
        String key = request.site() + "--" + section;
        // 같은 절의 첫 overlay 두 개가 동시에 와도 하나만 만들고, 진 쪽은 먼저 읽으라는 안내를 받는다.
        limit.lockWrites(user);
        Memory current = memories.findUserDocumentId(user.id(), TASK_KNOWLEDGE, key).flatMap(memories::findByIdForUpdate)
            .filter(row -> row.status() != MemoryStatus.FORGOTTEN && row.retrieval() != MemoryRetrieval.ARCHIVE).orElse(null);
        if (current != null && !current.readable()) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "an unreadable overlay cannot be revised");
        }
        boolean archive = request.overlay().lines().isEmpty();
        if (archive && current == null) {
            return OverlayWriteResult.of(Outcome.UNCHANGED);
        }
        Optional<Playbook.Section> target = request.visible().flatMap(site -> site.playbook().overlaySection(section));
        if (!archive && request.visible().isPresent() && target.isEmpty()) {
            return OverlayWriteResult.of(Outcome.UNKNOWN_SECTION);
        }
        TaskOverlay overlay = TaskOverlayRules.normalize(request.overlay().lines());
        Optional<String> problem = rules.problem(overlay, target.map(Playbook.Section::body).orElse(""));
        if (problem.isPresent()) {
            return new OverlayWriteResult(Outcome.INVALID, problem.get());
        }
        String content = overlay.markdown();
        if (current != null) {
            if (current.content().equals(content)) {
                return OverlayWriteResult.of(Outcome.UNCHANGED);
            }
            PersonalOverlay saved = view(current, request.visible());
            if (request.expectedRevision() == null || request.expectedRevision() != current.revision()
                || !request.readRefs().contains(saved.ref() + "@" + saved.version())) {
                return OverlayWriteResult.of(Outcome.READ_FIRST);
            }
        } else if (request.expectedRevision() != null) {
            return OverlayWriteResult.of(Outcome.READ_FIRST);
        }
        if (archive) {
            return archive(user, request, current);
        }
        var write = new KnowledgeWriteRequest(current == null ? key : null, target.map(Playbook.Section::title).orElse(section), content,
            current == null ? null : current.id(), request.executionId(), request.conversationId(), request.externalRead(), request.provenance());
        KnowledgeResult saved = current == null ? knowledge.write(user, write) : knowledge.reviseFromExecution(user, write, current.revision());
        return switch (saved.outcome()) {
            case CREATED -> OverlayWriteResult.of(Outcome.CREATED);
            case UPDATED -> OverlayWriteResult.of(Outcome.UPDATED);
            case ALREADY_KNOWN -> OverlayWriteResult.of(Outcome.UNCHANGED);
            case KEY_FORGOTTEN -> OverlayWriteResult.of(Outcome.FORGOTTEN);
            default -> throw new IllegalStateException("unexpected overlay write outcome " + saved.outcome());
        };
    }


    private OverlayWriteResult archive(CurrentUser user, OverlayWriteRequest request, Memory current) {
        int base = current.revision();
        revisions.archiveLockedDocument(user, current);
        captures.save(MemoryCapture.of(current.id(), user.id(), request.conversationId(), request.executionId(),
            MemoryCaptureKind.ARCHIVED, base, null, request.externalRead()));
        return OverlayWriteResult.of(Outcome.ARCHIVED);
    }


    /** 주인이 화면에서 고친 줄을 비서가 쓸 때와 같은 검사로 저장한다. 붙일 절이 없어진 overlay 도 고칠 수 있다. */
    public Memory revise(CurrentUser user, Long id, int expectedRevision, List<TaskOverlay.Line> lines) {
        Memory item = knowledge.personal(user, id);
        String site = TaskKnowledge.siteOf(item);
        if (site == null || lines.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "사이트의 절에 덧댄 줄만 고칠 수 있어요.");
        }
        TaskOverlay overlay = TaskOverlayRules.normalize(lines);
        String body = playbooks.find(site).flatMap(found -> found.playbook().overlaySection(TaskKnowledge.sectionOf(item)))
            .map(Playbook.Section::body).orElse("");
        rules.problem(overlay, body).ifPresent(problem -> {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, problem);
        });
        return knowledge.revise(user, id, expectedRevision, overlay.markdown());
    }


    /** 요령마다 화면에 보일 overlay 다. 주제 요령은 담지 않는다. */
    public Map<Long, OverlayView> views(List<Memory> items) {
        Map<String, Optional<PlaybookSite>> sites = new HashMap<>();
        Map<Long, OverlayView> views = new LinkedHashMap<>();
        for (Memory item : items) {
            String site = TaskKnowledge.siteOf(item);
            if (site != null) {
                String section = TaskKnowledge.sectionOf(item);
                Optional<Playbook.Section> target = sites.computeIfAbsent(site, playbooks::find)
                    .flatMap(found -> found.playbook().overlaySection(section));
                views.put(item.id(), new OverlayView(section, target.map(Playbook.Section::title).orElse(item.title()), target.isPresent(),
                    item.readable() ? TaskOverlay.parse(item.content()).lines() : List.of()));
            }
        }
        return views;
    }


    /** 공용 원문이 있는 사이트에서 붙을 절이 없어진 overlay 의 번호다. 공용 원문이 아직 없는 사이트의 overlay 는 넣지 않는다. */
    public Set<Long> unplaced(List<Memory> items) {
        Map<String, Optional<PlaybookSite>> sites = new HashMap<>();
        return items.stream().filter(item -> TaskKnowledge.siteOf(item) != null)
            .filter(item -> sites.computeIfAbsent(TaskKnowledge.siteOf(item), playbooks::find)
                .filter(found -> found.playbook().overlaySection(TaskKnowledge.sectionOf(item)).isEmpty()).isPresent())
            .map(Memory::id).collect(Collectors.toSet());
    }


    static PersonalOverlay view(Memory item, Optional<PlaybookSite> now) {
        String section = TaskKnowledge.sectionOf(item);
        Optional<Playbook.Section> target = now.flatMap(site -> site.playbook().overlaySection(section));
        return new PersonalOverlay(item.id(), item.revision(), section, target.map(Playbook.Section::title).orElse(item.title()), item.content(),
            !item.provenance().isEmpty(), now.isEmpty() || target.isPresent());
    }
}
