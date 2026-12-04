package com.bifos.assistant.memory.application;

import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 모델이 개인 지식 문서를 쓰고 고치고 보관하는 길이다(ADR-20261203 / personal-knowledge). 계약은
 * {@code docs/features/memory/memory/README.md} 의 「지식 문서」 가 갖는다.
 *
 * <p>바로 저장 조건(부르는 쪽 판정)이고 제목과 본문이 민감해 보이지 않으면 바로 쓰고, 아니면 제안으로 남긴다. 고치기와 보관 제안은 옛 문서를 대신할 key 없는 새
 * 문서이고, 받아들이면 {@link MemoryReplacements} 가 key 를 넘긴다. 한 실행의 기록 상한은 기억과 함께 센다. {@code memory_read} 가 덧붙이는 링크 풀이도
 * 갖는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class KnowledgeDocuments {

    private static final String COLLECTION = MemoryCollection.KNOWLEDGE.key();
    /** 본문에서 찾는 링크의 모양이다. key 는 문서 API 의 key 와 같은 모양이다. */
    static final Pattern LINK = Pattern.compile("\\[\\[([a-z0-9][a-z0-9-]{0,127})]]");
    /** 한 문서에서 푸는 링크 수의 상한이다. 넘는 링크는 줄을 붙이지 않는다. */
    static final int MAX_LINKS = 20;

    private final MemoryService memoryService;
    private final MemoryTexts texts;
    private final MemoryRepository memories;
    private final MemoryCaptureRepository captures;
    private final DecisionFeedbackRecorder feedback;
    private final Clock clock;


    /** 새 문서를 만들거나 {@code memoryId} 의 문서를 고친다. */
    @Transactional
    public KnowledgeResult write(CurrentUser user, KnowledgeWriteRequest request) {
        return guarded(request.executionId(), request.captureLimit(), () -> request.memoryId() == null ? create(user, request) : revise(user, request));
    }


    /** 문서를 보관하거나 보관 제안을 남긴다. */
    @Transactional
    public KnowledgeResult archive(CurrentUser user, KnowledgeArchiveRequest request) {
        return guarded(request.executionId(), MemoryCaptureService.PER_EXECUTION_MAX, () -> {
            Optional<Memory> found = ownDocument(user, request.memoryId());
            if (found.isEmpty()) {
                return KnowledgeResult.of(Outcome.TARGET_NOT_FOUND);
            }
            Memory target = found.get();
            if (target.retrieval() == MemoryRetrieval.ARCHIVE) {
                return new KnowledgeResult(Outcome.ALREADY_ARCHIVED, target.id());
            }
            if (request.direct()) {
                int base = target.revision();
                memoryService.revise(user, target, target.content(), "", MemoryRetrieval.ARCHIVE);
                record(target.id(), user, request.conversationId(), request.executionId(), MemoryCaptureKind.ARCHIVED, base,
                    request.externalRead(), List.of());
                return new KnowledgeResult(Outcome.ARCHIVED, target.id());
            }
            return propose(user, target.title(), target.content(), null, MemoryRetrieval.ARCHIVE, "archive:" + target.id() + ":" + target.revision(),
                target, request.executionId(), request.conversationId(), request.externalRead(), Outcome.ARCHIVE_PROPOSED);
        });
    }


    /** 개인 지식 문서를 잠가 읽고 판이 같을 때 보관 상태를 바꾼다. */
    @Transactional
    public Memory placeKnowledgeDocument(CurrentUser user, Long id, int expectedRevision, boolean archived) {
        Memory memory = memoryService.lockedDocument(user, id, expectedRevision);
        if (!COLLECTION.equals(memory.collection())) {
            throw new ApiException(ErrorCode.MEMORY_NOT_FOUND, "memory not found");
        }
        MemoryRetrieval retrieval = archived ? MemoryRetrieval.ARCHIVE : MemoryRetrieval.SEARCH;
        return memory.retrieval() == retrieval ? memory : memoryService.revise(user, memory, memory.content(), "", retrieval);
    }


    /** 제안이 만들어진 때 대상이 이미 보관돼 있었다면 보관 상태를 유지하는 수정 제안이다. */
    public KnowledgeProposal proposalOf(Memory proposal) {
        if (proposal.entryType() != MemoryEntryType.DOCUMENT || proposal.status() != MemoryStatus.PROPOSED) {
            return null;
        }
        Optional<MemoryCapture> capture = captures.findFirstByMemoryIdAndKindOrderByIdDesc(proposal.id(), MemoryCaptureKind.PROPOSED)
            .filter(row -> !row.replacedMemoryIds().isEmpty());
        if (capture.isEmpty()) {
            return new KnowledgeProposal(KnowledgeProposal.Kind.NEW, null);
        }
        MemoryCapture row = capture.get();
        Long targetId = row.replacedMemoryIds().getFirst();
        boolean archive = isArchiveProposal(proposal, targetId, row.baseRevision());
        return new KnowledgeProposal(archive ? KnowledgeProposal.Kind.ARCHIVE : KnowledgeProposal.Kind.UPDATE, targetId);
    }


    private boolean isArchiveProposal(Memory proposal, Long targetId, Integer baseRevision) {
        if (proposal.retrieval() != MemoryRetrieval.ARCHIVE || baseRevision == null) {
            return false;
        }
        // 대상이 사라졌거나 버전이 바뀌면 화면에는 공통 동작인 문서 대체를 안내한다.
        return memories.findById(targetId)
            .filter(target -> Objects.equals(target.ownerUserId(), proposal.ownerUserId()))
            .filter(target -> target.supersededByMemoryId() == null && target.revision() == baseRevision)
            .filter(target -> target.retrieval() != MemoryRetrieval.ARCHIVE)
            .isPresent();
    }


    private KnowledgeResult create(CurrentUser user, KnowledgeWriteRequest request) {
        Optional<Memory> sameKey = memories.findByScopeAndOwnerUserIdAndCollectionAndDocumentKey(
            MemoryScope.USER, user.id(), COLLECTION, request.documentKey());
        if (sameKey.isPresent()) {
            return new KnowledgeResult(
                sameKey.get().status() == MemoryStatus.ACCEPTED ? Outcome.KEY_EXISTS : Outcome.ALREADY_PROPOSED, sameKey.get().id());
        }
        if (direct(request)) {
            Memory saved = texts.insert(Memory.remembered(user.id(), request.title(), request.content(), placement(MemoryRetrieval.SEARCH),
                request.executionId(), null, clock.instant()).asDocument(request.documentKey()));
            record(saved.id(), user, request.conversationId(), request.executionId(), MemoryCaptureKind.CREATED, saved.revision(),
                request.externalRead(), List.of());
            return new KnowledgeResult(Outcome.CREATED, saved.id());
        }
        return propose(user, request.title(), request.content(), request.documentKey(), MemoryRetrieval.SEARCH, "new:" + request.documentKey(),
            null, request.executionId(), request.conversationId(), request.externalRead(), Outcome.PROPOSED);
    }


    private KnowledgeResult revise(CurrentUser user, KnowledgeWriteRequest request) {
        Optional<Memory> found = ownDocument(user, request.memoryId());
        if (found.isEmpty()) {
            return KnowledgeResult.of(Outcome.TARGET_NOT_FOUND);
        }
        Memory target = found.get();
        if (request.content().equals(target.content())) {
            return new KnowledgeResult(Outcome.ALREADY_KNOWN, target.id());
        }
        if (direct(request)) {
            // 문서의 제목은 그대로 두고 본문만 고친다. 문서 API 의 고치기와 같다(ADR-057)
            int base = target.revision();
            memoryService.revise(user, target, request.content(), "", target.retrieval());
            record(target.id(), user, request.conversationId(), request.executionId(), MemoryCaptureKind.UPDATED, base,
                request.externalRead(), List.of());
            return new KnowledgeResult(Outcome.UPDATED, target.id());
        }
        // 보관한 문서를 고치는 제안은 보관한 채로 둔다. 받아들이는 순간 본문 수정이 문서를 되살리지 않게 한다
        return propose(user, request.title(), request.content(), null, target.retrieval(), "update:" + target.id() + ":" + target.revision(),
            target, request.executionId(), request.conversationId(), request.externalRead(), Outcome.UPDATE_PROPOSED);
    }


    /**
     * 새 문서 제안을 남긴다. 같은 제목과 본문, 같은 대상의 제안이 있으면 새로 만들지 않는다. 대상이 있으면 그 문서를 대신할 key 없는 제안이고 기록에 대상의 판을
     * 남긴다. 받아들일 때 그 사이 대상이 바뀌었으면 막는다({@link MemoryReplacements#requireUnchangedTarget}).
     *
     * @param marker 중복 키에 넣는 제안의 종류와 대상. 같은 글의 다른 제안과 섞이지 않게 한다
     */
    private KnowledgeResult propose(CurrentUser user, String title, String content, String documentKey, MemoryRetrieval retrieval,
        String marker, Memory target, Long executionId, Long conversationId, boolean externalRead, Outcome outcome) {
        String dedupKey = texts.proposalDedupKey(user.id(), title, content + "\u0000knowledge:" + marker);
        Optional<Memory> existing = memories.findIdByProposalDedupKey(dedupKey).flatMap(memories::findByIdForUpdate)
            .filter(memory -> dedupKey.equals(memory.proposalDedupKey()));
        if (existing.isPresent()) {
            return new KnowledgeResult(switch (existing.get().status()) {
                case PROPOSED -> Outcome.ALREADY_PROPOSED;
                case REJECTED -> Outcome.REJECTED_BEFORE;
                case ACCEPTED -> Outcome.ALREADY_KNOWN;
            }, existing.get().id());
        }
        Memory saved = texts.insert(Memory.proposed(user.id(), title, content, placement(retrieval), executionId, dedupKey, clock.instant())
            .asDocument(documentKey));
        record(saved.id(), user, conversationId, executionId, MemoryCaptureKind.PROPOSED, target == null ? null : target.revision(),
            externalRead, target == null ? List.of() : List.of(target.id()));
        feedback.record(MemoryProposalFeedback.of(user, saved, FeedbackEventType.SURFACED, FeedbackActor.AGENT, clock.instant()));
        return new KnowledgeResult(outcome, saved.id());
    }


    /**
     * 지식 문서면 본문 뒤에 붙일 「가리키는 문서」 줄을 낸다. key 마다 그 접근 범위의 {@code memory_read} 로 읽히는 요청자의 지식 문서면 번호와 제목을, 아니면
     * 「없음」 을 적는다. 지식 문서가 아니거나 링크가 없으면 빈 글이다.
     */
    public String appendixOf(CurrentUser user, MemoryAccess access, Memory document) {
        if (document.entryType() != MemoryEntryType.DOCUMENT || !COLLECTION.equals(document.collection())) {
            return "";
        }
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = LINK.matcher(document.content());
        while (matcher.find() && keys.size() < MAX_LINKS) {
            keys.add(matcher.group(1));
        }
        if (keys.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\n\n가리키는 문서:");
        for (String key : keys) {
            Optional<Memory> target = memories
                .findByScopeAndOwnerUserIdAndCollectionAndDocumentKey(MemoryScope.USER, user.id(), COLLECTION, key)
                .filter(found -> found.readable() && memoryService.readableByTool(found, access));
            text.append("\n- [[").append(key).append("]] ")
                .append(target.map(found -> "번호 " + found.id() + ": " + found.title()).orElse("없음"));
        }
        return text.toString();
    }


    /** 그 실행들이 그 사용자에게 남긴 지식 문서 제안의 수다. 처음 채우기가 끝난 뒤 알림 줄을 남길지 정한다. 실행이 없으면 0 이다. */
    public long countProposals(Long userId, Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return 0;
        }
        return captures.countByExecutionsAndCollection(userId, executionIds, MemoryCaptureKind.PROPOSED, COLLECTION);
    }


    /** 그 실행의 기록이 상한에 닿았으면 쓰지 않고, 주인 데이터 key 를 풀지 못한 거절은 결과로 바꾼다. 다른 오류는 그대로 올린다. */
    private KnowledgeResult guarded(Long executionId, int captureLimit, Supplier<KnowledgeResult> action) {
        if (captures.countByExecutionId(executionId) >= captureLimit) {
            return KnowledgeResult.of(Outcome.TOO_MANY);
        }
        try {
            return action.get();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return KnowledgeResult.of(Outcome.ENCRYPTION_UNAVAILABLE);
            }
            throw ex;
        }
    }


    /** 바로 저장 조건 6, 7. 모델이 쓴 제목과 본문이 민감해 보이면 제안이다. */
    private static boolean direct(KnowledgeWriteRequest request) {
        return request.direct() && !MemorySensitiveHints.suspected(request.title(), request.content(), null);
    }


    /** 요청자의 받아들인 지식 문서이고 대체되지 않았고 풀리는 줄을 쓰기 잠금으로 읽는다. 아니면 비어 있다. */
    private Optional<Memory> ownDocument(CurrentUser user, Long id) {
        return memories.findByIdForUpdate(id).filter(memory -> memory.scope() == MemoryScope.USER
            && Objects.equals(memory.ownerUserId(), user.id())
            && memory.entryType() == MemoryEntryType.DOCUMENT
            && COLLECTION.equals(memory.collection())
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && memory.readable());
    }


    private static MemoryPlacement placement(MemoryRetrieval retrieval) {
        return new MemoryPlacement(COLLECTION, retrieval);
    }


    private void record(Long memoryId, CurrentUser user, Long conversationId, Long executionId, MemoryCaptureKind kind, Integer base,
        boolean externalRead, List<Long> replaced) {
        captures.save(MemoryCapture.of(memoryId, user.id(), conversationId, executionId, kind, base, null, externalRead).replacing(replaced));
        log.info("knowledge captured userId={} memoryId={} executionId={} kind={}", user.id(), memoryId, executionId, kind);
    }
}
