package com.bifos.assistant.memory.presentation;

import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.memory.application.port.OmittedMemories;
import com.bifos.assistant.memory.application.dto.MemorySource;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.presentation.MemoryDtos.CreateMemoryRequest;
import com.bifos.assistant.memory.presentation.MemoryDtos.ForgetByProvenanceRequest;
import com.bifos.assistant.memory.presentation.MemoryDtos.UndoForgetByProvenanceRequest;
import com.bifos.assistant.memory.presentation.MemoryDtos.UpdateMemoryRequest;
import com.bifos.assistant.shared.contract.memory.ForgetByProvenanceView;
import com.bifos.assistant.shared.contract.memory.MemoryView;
import com.bifos.assistant.shared.contract.memory.RevisionView;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/memories")
@RequiredArgsConstructor
public class MemoryController {
    private final MemoryService memories;
    private final OmittedMemories omittedMemories;
    private final MemorySources sources;
    private final CurrentUserProvider currentUser;
    private final KnowledgeDocuments knowledge;
    private final MemoryProvenanceLinks provenance;
    private final MemoryArchiving archiving;
    private final MemoryForgetting forgetting;
    private final MemoryMerges merges;
    private final MemoryExecutionReads executionReads;


    /**
     * 볼 수 있는 Memory 를 모두 돌려준다.
     *
     * <p>지금 조립하면 자리가 없어 빠질 항목에 표시를 함께 보낸다. 그 표시가 없으면 본문이 긴 항목
     * 하나가 실리지 않는 것을 쓴 사람이 알 길이 없다. 대화 화면에는 끼우지 않고 이 목록에서만 보인다.
     *
     * <p>에이전트가 남긴 항목에는 남긴 에이전트를 함께 보낸다. 사용자가 무엇을 에이전트가 기억했는지 검토하는 데 쓴다.
     * 출처 표시에는 요청자가 열 수 있는 대화의 링크를 단다.
     *
     * <p>사용자 프로필로 옮기는 중인 기억에는 가린 칸과 실행에서 통째로 빠지는지를 단다. 빠지는 기억은 조립에도 들지 않아 자리 표시가 붙지 않는다. 본문은 원문이다.
     */
    @GetMapping
    public List<MemoryView> readable() {
        CurrentUser user = currentUser.require();
        Set<Long> omitted = omittedMemories.omittedFor(user);
        List<Memory> readable = memories.readableBy(user);
        Map<Long, MemorySource> bySource = sources.of(user, readable);
        Map<Long, List<ProvenanceLink>> byProvenance = provenance.of(user, readable);
        Map<Long, UndoableMerge> byMerge = merges.undoableMergesOf(user, readable);
        Map<Long, List<String>> byReplacedKeys = merges.replacedKeysOf(user);
        Map<Long, MemoryProfileHold> byHold = executionReads.holdsOf(readable);
        return readable.stream()
            .map(memory -> MemoryViews.memory(
                memory,
                omitted.contains(memory.id()),
                bySource.get(memory.id()),
                knowledge.proposalOf(memory),
                byProvenance.get(memory.id()),
                byMerge.get(memory.id()),
                byReplacedKeys.getOrDefault(memory.id(), List.of()),
                byHold.get(memory.id())))
            .toList();
    }


    @PostMapping
    public MemoryView create(@Valid @RequestBody CreateMemoryRequest request) {
        CurrentUser user = currentUser.require();
        return MemoryViews.memory(memories.create(
            user,
            MemoryViews.scope(request.scope()),
            request.title(),
            request.content(),
            Boolean.TRUE.equals(request.alwaysInject())));
    }


    @PatchMapping("/{id}")
    public MemoryView update(@PathVariable Long id, @Valid @RequestBody UpdateMemoryRequest request) {
        return MemoryViews.memory(memories.update(
            currentUser.require(), id, request.content(), request.alwaysInject(), request.expectedRevision()));
    }


    /** 버전 기록을 오래된 것부터 낸다. 권한은 목록과 같고, 지운 버전은 값 없이 지운 때만 낸다. 작업 지식은 그 화면의 API 가 낸다. */
    @GetMapping("/{id}/revisions")
    public List<RevisionView> revisions(@PathVariable Long id) {
        return memories.revisionsOf(currentUser.require(), id).stream()
            .filter(revision -> !MemoryCollection.TASK_KNOWLEDGE.equals(revision.collection()))
            .map(MemoryViews::revision)
            .toList();
    }


    /** 주인의 개인 맥락 주제 문서를 보관한다. 제목, 요약, 본문과 출처 표시는 그대로다. */
    @PostMapping("/{id}/archive")
    public MemoryView archive(@PathVariable Long id) {
        return MemoryViews.memory(archiving.archive(currentUser.require(), id));
    }


    /** 보관한 주제 문서를 보관 전 꺼내는 방식으로 되살린다. */
    @PostMapping("/{id}/restore")
    public MemoryView restore(@PathVariable Long id) {
        return MemoryViews.memory(archiving.restore(currentUser.require(), id));
    }


    /**
     * 그 출처 표시가 있는 요청자의 주제 문서를 한꺼번에 지우기 대기로 바꾼다. 24시간 안에는 대화 메시지를 보내도 {@link #undoForgetByProvenance} 로 되돌린다
     * (docs/features/memory/memory-capture-rules/design.md 의 「출처별 한꺼번에 지우기(PR2)」).
     */
    @PostMapping("/forget-by-provenance")
    public ForgetByProvenanceView forgetByProvenance(@Valid @RequestBody ForgetByProvenanceRequest request) {
        return MemoryViews.forgotten(forgetting.forgetByProvenance(currentUser.require(), MemoryViews.kind(request.kind())));
    }


    /** 출처별 지우기로 지운 뒤 아직 되돌릴 수 있는 요청자의 줄이다. 화면을 다시 열어도 되돌리기 줄을 보이는 데 쓴다. */
    @GetMapping("/forget-by-provenance")
    public ForgetByProvenanceView undoableByProvenance() {
        return MemoryViews.forgotten(forgetting.undoableByProvenance(currentUser.require()));
    }


    @PostMapping("/forget-by-provenance/undo")
    public ForgetByProvenanceView undoForgetByProvenance(@Valid @RequestBody UndoForgetByProvenanceRequest request) {
        return MemoryViews.forgotten(forgetting.undoByProvenance(currentUser.require(), request.ids()));
    }


    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        memories.deleteFromMemoryScreen(currentUser.require(), id);
    }
}
