package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.BrokenLink;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.dto.OrganizeChanges;
import com.bifos.assistant.memory.application.dto.OrganizeDocument;
import com.bifos.assistant.memory.application.dto.OrganizeProposal;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 하루 정리의 기억 쪽 일을 맡는다(ADR-20261204 / memory-job-runs). 정리할 collection 고르기의 재료, 코드 단계(비밀값 치우기, 거절 줄과 옛 대체 줄 지우기),
 * 모델 실행의 입력인 남은 제안, 성공 뒤 남은 제안 지우기, 그날 알림의 수를 낸다. 실행을 열고 알림 줄을 남기는 일은 {@code proactive} 가 한다. 규칙은
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「하루 정리(PR2)」 가 갖는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryOrganizing {
    /** 코드 단계가 비밀값을 지운 버전의 바뀐 까닭이다. */
    static final String SECRET = "organize:secret";
    /** 코드 단계가 거절 줄을 지운 버전의 바뀐 까닭이다. */
    static final String REJECTED = "organize:rejected";
    /** 코드 단계가 이 기능 전의 옛 대체 줄을 지운 버전의 바뀐 까닭이다. */
    static final String SUPERSEDED = "organize:superseded";
    /** 성공한 정리가 보고 남긴 제안을 지운 버전의 바뀐 까닭이다. */
    static final String DROPPED = "organize:dropped";
    /** 하루 정리가 남긴 버전의 바뀐 까닭의 앞부분이다. */
    private static final String PREFIX = "organize:";

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryOrganizeProposals organizeProposals;
    private final KnowledgeDocuments knowledge;
    private final MemoryExecutionReads executionReads;
    private final MemoryService memoryService;
    private final MemoryLinks links;
    private final Clock clock;


    /** 그 실행들이 기억 기록을 마지막으로 남긴 시각이다. 기록이 없는 실행은 들지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, Instant> lastCapturedAt(Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return Map.of();
        }
        return captures.findByExecutionIdIn(executionIds).stream()
            .collect(Collectors.toMap(MemoryCapture::executionId, MemoryCapture::createdAt, (left, right) -> left.isAfter(right) ? left : right));
    }


    /** 그 사용자의 개인 맥락 collection 이다. 작업 맥락 층({@code task-knowledge})은 하루 정리에 들지 않는다. */
    @Transactional(readOnly = true)
    public List<String> collectionsOf(Long userId) {
        return memories.findPersonalCollections(userId).stream()
            .filter(collection -> !MemoryCollection.TASK_KNOWLEDGE.equals(collection))
            .sorted()
            .toList();
    }


    /** 하루 정리 실행의 영역 집합이다. 그 사용자의 에이전트 실행이 받는 영역과 같아 신원까지 든다(ADR-20261214 / memory-organize-all-areas). */
    @Transactional(readOnly = true)
    public Set<String> allAreasOf(CurrentUser owner, Long primaryAgentId) {
        return memoryService.accessOf(owner, primaryAgentId).collections();
    }


    /** 그 collection 에 정리가 볼 수 있는 남은 제안이 있는가. 풀지 못한 제안은 모델에 줄 수 없어 정리를 열 까닭으로 보지 않는다. */
    @Transactional(readOnly = true)
    public boolean hasProposals(Long userId, String collection) {
        return memories.findAllById(memories.findPersonalProposalIdsIn(userId, collection)).stream().anyMatch(Memory::readable);
    }


    /** 그 collection 에 쓰는 중인 개인 맥락 주제 문서가 있는가. 날짜에 따라 끝나는 일이 있어 이런 collection 은 날마다 정리한다(설계 「자동 보관(PR3)」). 정리가 보지 못하는 습관 문서는 세지 않는다. */
    @Transactional(readOnly = true)
    public boolean hasActiveTopics(Long userId, String collection) {
        return memories.exists(MemoryQueries.activePersonalTopics(userId, Set.of(collection)).and(MemoryQueries.exceptNextStepHabits()));
    }


    /** 그 collection 에서 그 시각 뒤에 바뀐 받아들인 문서가 있는가. 정리가 보지 못하는 습관 문서는 세지 않는다. */
    @Transactional(readOnly = true)
    public boolean changedSince(Long userId, String collection, Instant since) {
        return memories.existsChangedSince(userId, collection, since);
    }


    /**
     * 그 collection 의 남은 제안을 번호 순으로 낸다. 풀지 못한 제안과 가림이 있는 줄은 뺀다. 기억 문맥은 {@code MemoryAccess.organize} 의 조립이 가림이 있는 기억을
     * 통째로 빼고 준다(user-profile 설계 「가린 글로 읽기」).
     */
    @Transactional(readOnly = true)
    public List<OrganizeProposal> proposalsOf(Long userId, String collection) {
        return executionReads.withoutHeld(memories.findAllById(memories.findPersonalIdsIn(userId, collection)).stream()
            .filter(memory -> memory.status() == MemoryStatus.PROPOSED && memory.readable())
            .toList()).stream()
            .sorted((left, right) -> Long.compare(left.id(), right.id()))
            .map(this::proposalOf)
            .toList();
    }


    /** 그 영역들에서 하루 정리가 {@code memory_read} 로 읽을 수 있는 쓰는 중 개인 문서를 번호 순으로 낸다. 습관 문서, 풀지 못한 문서, 가림이 있는 문서는 뺀다. */
    @Transactional(readOnly = true)
    public List<OrganizeDocument> documentsOf(Long userId, Set<String> collections) {
        if (collections.isEmpty()) {
            return List.of();
        }
        return executionReads.withoutHeld(memories.findAll(MemoryQueries.activePersonalTopics(userId, collections).and(MemoryQueries.exceptNextStepHabits()))
            .stream()
            .filter(Memory::readable)
            .sorted((left, right) -> Long.compare(left.id(), right.id()))
            .toList()).stream()
            .map(memory -> new OrganizeDocument(memory.id(), memory.collection(), memory.title(), memory.summary(), memory.updatedAt()))
            .toList();
    }


    /** 그 영역들의 쓰는 중 개인 주제 문서 가운데 풀리지 않는 {@code [[key]]} 가 있는 것이다. 하루 정리 입력의 재료다(설계 「깨진 연결 고치기」). */
    @Transactional(readOnly = true)
    public List<BrokenLink> brokenLinksOf(Long userId, Set<String> collections) {
        return links.brokenIn(userId, collections);
    }


    private OrganizeProposal proposalOf(Memory proposal) {
        List<Long> targets = captures.findFirstByMemoryIdAndKindOrderByIdDesc(proposal.id(), MemoryCaptureKind.PROPOSED)
            .map(MemoryCapture::replacedMemoryIds)
            .orElse(List.of());
        OrganizeProposal.Kind kind = targets.isEmpty() ? OrganizeProposal.Kind.NEW : OrganizeProposal.Kind.UPDATE;
        if (proposal.entryType() == MemoryEntryType.DOCUMENT && proposal.retrieval() == MemoryRetrieval.ARCHIVE && !targets.isEmpty()) {
            kind = Optional.ofNullable(knowledge.proposalOf(proposal))
                .filter(found -> found.kind() == KnowledgeProposal.Kind.ARCHIVE)
                .map(found -> OrganizeProposal.Kind.ARCHIVE)
                .orElse(kind);
        }
        return new OrganizeProposal(proposal.id(), kind, targets, proposal.title(), proposal.content());
    }


    /**
     * 코드 단계다. 그 collection 의 개인 줄에서 비밀값 자리를 {@link MemorySecrets#REDACTED} 로 바꾸고, 비밀값 밖에 남은 내용이 없으면 줄을 지운다. 거절 줄과
     * 옛 대체 줄도 지운다. 바꾸거나 지운 줄의 모든 버전의 값을 지운다. 다시 돌려도 결과가 같다. 바꾸거나 지운 줄 수를 낸다.
     */
    @Transactional
    public int clean(Long userId, String collection) {
        int changed = 0;
        for (Long id : memories.findPersonalIdsIn(userId, collection)) {
            Optional<Memory> found = memories.findByIdForUpdate(id);
            if (found.isEmpty() || found.get().status() == MemoryStatus.FORGOTTEN) {
                continue;
            }
            Memory row = found.get();
            Instant at = now();
            if (row.status() == MemoryStatus.REJECTED) {
                revisionWriter.erase(row, at, REJECTED);
                changed++;
            } else if (row.supersededByMemoryId() != null) {
                revisionWriter.erase(row, at, SUPERSEDED);
                changed++;
            } else if (row.readable() && MemorySecrets.present(row.title(), row.content(), row.summary())) {
                scrub(row, at);
                changed++;
            }
        }
        if (changed > 0) {
            log.info("memory organize cleaned userId={} collection={} changed={}", userId, collection, changed);
        }
        return changed;
    }


    /**
     * 비밀값 자리를 지운다. 남은 내용이 없거나, 칸을 이어야 걸리는 비밀값이라 칸마다 지울 수 없으면(제목 "비밀번호", 본문이 값만인 줄) 줄을 지운다. 남으면 지운 글로 고치고
     * 모든 버전의 값을 지운 뒤 {@code CLEANUP} 표시를 더한다.
     */
    private void scrub(Memory row, Instant at) {
        List<String> fields = MemorySecrets.redactFields(row.title(), row.content(), row.summary());
        if (fields.stream().allMatch(MemorySecrets::nothingLeft)) {
            revisionWriter.erase(row, at, SECRET);
            return;
        }
        String title = fields.get(0);
        String content = fields.get(1);
        String summary = fields.get(2);
        String summaryValue = row.scope() == MemoryScope.USER ? summary : "";
        revisionWriter.revise(null, row, title, content, summaryValue, row.retrieval(), SECRET);
        row.provenance(row.provenance().with(List.of(new Mark(Kind.CLEANUP, null, null, at))));
        memories.saveAndFlush(row);
        revisions.markErased(row.id(), at);
        revisionWriter.blankErased(row.id());
    }


    /**
     * 성공한 정리가 보고 남긴 제안을 지운다. 그 실행이 옮기지 않은 제안은 새 기준에서 버린 것이다(스펙 DECISION42). 그 실행의 영역 집합의 영역마다, 그 실행이 시작한 시각
     * 까지 생긴 제안만 지운다. 실행 중이나 뒤에 생긴 제안과, 실행 뒤 붙인 영역의 제안은 그 실행이 보지 않았다. 풀지 못해 모델에 주지 못한 제안은 남긴다. 다시 불러도 결과가
     * 같다. 지운 수를 낸다.
     */
    @Transactional
    public int deleteProposals(Long userId, Collection<String> collections, Instant startedAt) {
        int erased = 0;
        for (String collection : collections) {
            // 번호만 읽고 상태는 eraseProposals 가 잠근 뒤 본다. 엔티티를 먼저 읽으면 그 사이 받아들인 줄을 옛 상태로 보고 지운다(rule-68)
            erased += organizeProposals.eraseProposals(memories.findPersonalProposalIdsInBefore(userId, collection, startedAt), DROPPED);
        }
        return erased;
    }


    /**
     * 그날 그 사용자의 하루 정리가 바꾼 것의 수다. 하루 정리 실행의 기록(합치기, 고치기, 제안 처리, 보관)과 코드 단계와 제안 지우기의 버전 기록에 정비 작업의
     * 규칙 보관을 더한다.
     *
     * @param executionIds 그날의 하루 정리 실행 번호
     * @param ruleArchived 그날 정비 작업이 보관한 수({@code MAINTENANCE_APPLIED} 사건)
     * @param since 그날의 시작
     */
    @Transactional(readOnly = true)
    public OrganizeChanges changesOn(Long userId, Collection<Long> executionIds, long ruleArchived, Instant since) {
        List<MemoryCapture> rows = executionIds.isEmpty() ? List.of() : captures.findByExecutionIdIn(executionIds).stream()
            .filter(capture -> !capture.undone() && capture.userId().equals(userId))
            .toList();
        long archived = rows.stream().filter(capture -> capture.kind() == MemoryCaptureKind.ARCHIVED).count();
        long written = rows.size() - archived;
        long cleaned = revisions.countByOwnerUserIdAndReasonStartingWithAndChangedAtGreaterThanEqual(userId, PREFIX, since);
        return new OrganizeChanges(archived + ruleArchived, written + cleaned);
    }


    /** 버전 기록의 시각 칸(DATETIME(6))과 같은 정밀도다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
