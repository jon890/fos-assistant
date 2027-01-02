package com.bifos.assistant.memory.application;

import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.FeedbackLabeler;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryCaptureChanges;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemorySaveFit;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트가 {@code memory_remember} 로 남기는 기록을 저장하고, 대화에 그릴 기록을 내고, 사람이 되돌린다(ADR-20261204 / memory-auto-save).
 *
 * <p>출처와 상관없이 바로 저장하고, 부르는 쪽이 실행 기록으로 정한 출처 표시({@link MemoryRememberRequest#provenance()})를 더한다. 실행이 쓸 수 있는 collection 을 확인한다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemoryCaptureService {

    /** 하루 정리가 옮기거나 버린 제안을 지울 때 버전에 적는 바뀐 까닭이다. */
    static final String ORGANIZE_PROPOSAL = "organize:proposal";

    private final MemoryService memoryService;
    private final MemoryTexts texts;
    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryCaptureLimit limit;
    private final MemoryMerges merges;
    private final MemoryOrganizeProposals organizeProposals;
    private final MemoryForgetting forgetting;
    private final MemorySaveTargets targets;
    private final DecisionFeedbackRecorder feedback;
    private final MemoryHeldRevisions heldRevisions;
    private final MemoryRevisionWriter revisionWriter;
    private final Clock clock;


    /**
     * 사실 하나를 바로 저장한다.
     *
     * <p>범위는 늘 {@code USER} 이고 주인은 요청자다. 꺼내는 방식은 {@code SEARCH} 다. 값 검사는 부르는 쪽이 마쳤다.
     */
    @Transactional
    public MemoryRememberResult remember(CurrentUser user, MemoryAccess access, MemoryRememberRequest request) {
        return remember(user, access, request, null);
    }


    /** 하루 정리 트리의 저장이다. null 이면 보통 저장이다. 하루 상한을 보고 출처 없는 쓰기를 거절하며 남은 제안을 옮긴 뒤 지운다(설계 「하루 정리(PR2)」). */
    @Transactional
    public MemoryRememberResult remember(CurrentUser user, MemoryAccess access, MemoryRememberRequest request, OrganizeScope organize) {
        if (MemorySecrets.present(request.title(), request.content(), request.summary(), request.changeNote())) {
            return MemoryRememberResult.of(MemoryRememberOutcome.SECRET_REFUSED);
        }
        List<Long> proposals = List.of();
        if (organize == null) {
            limit.lockWrites(user);
        } else {
            OrganizeScope.Gate gate = limit.organizeGate(user, organize, request.memoryId(), request.replaces(), false);
            if (gate.refused()) {
                return MemoryRememberResult.of(switch (gate.refusal()) {
                    case NO_SOURCE -> MemoryRememberOutcome.NO_SOURCE;
                    case LINKED_RECORD -> MemoryRememberOutcome.LINKED_RECORD;
                    case DAILY_LIMIT -> MemoryRememberOutcome.DAILY_LIMIT;
                });
            }
            proposals = gate.proposals();
        }
        if (request.memoryId() != null) {
            return update(user, access, request, proposals, organize != null);
        }
        // 하루 정리의 새 기억은 늘 합치기라, 영역을 비우면 기본 영역으로 채우지 않고 거절한다. 채우면 옛 영역에서 말없이 옮겨진다
        String collection = request.collection() == null && organize == null ? Memory.DEFAULT_COLLECTION : request.collection();
        if (collection == null || !access.collections().contains(collection)) {
            return MemoryRememberResult.of(MemoryRememberOutcome.COLLECTION_NOT_ALLOWED);
        }
        try {
            return create(user, access, request, new MemoryPlacement(collection, MemoryRetrieval.SEARCH), proposals);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return MemoryRememberResult.of(MemoryRememberOutcome.ENCRYPTION_UNAVAILABLE);
            }
            throw ex;
        }
    }


    /**
     * 새 항목을 바로 저장한다. 같은 글이 있으면 새 줄을 만들지 않는다. 값 검사와 collection 판정은 부르는 쪽이 마쳤다.
     */
    private MemoryRememberResult create(
        CurrentUser user, MemoryAccess access, MemoryRememberRequest request, MemoryPlacement placement, List<Long> proposals) {
        Optional<Memory> same = targets.sameText(user, access, null, request.title(), request.content(), request.replaces());
        if (same.isPresent()) {
            MemorySaveFit fit = MemorySaveTargets.fit(user, access, same.get());
            if (fit != MemorySaveFit.WRITABLE) {
                return refused(fit, same.get(), request, MemoryRememberOutcome.NOT_ALLOWED);
            }
            organizeProposals.eraseProposals(proposals, ORGANIZE_PROPOSAL);
            addKinds(same.get(), request.kinds());
            return new MemoryRememberResult(MemoryRememberOutcome.ALREADY_KNOWN, same.get().id(), List.of(), notReplaced(request.replaces(), List.of()),
                same.get().kinds());
        }
        List<Memory> unsettled = targets.unsettledText(user, request.title(), request.content());
        Optional<Memory> proposal = unsettled.stream().filter(memory -> memory.status() == MemoryStatus.PROPOSED).findFirst();
        if (proposal.isPresent()) {
            Long accepted = proposal.get().id();
            MemoryRememberResult result = acceptProposal(user, proposal.get(), request);
            // 하루 정리가 같은 글의 제안을 받아들였으면 그 줄은 남기고 나머지 제안만 지운다
            organizeProposals.eraseProposals(proposals.stream().filter(id -> !id.equals(accepted)).toList(), ORGANIZE_PROPOSAL);
            return result;
        }
        settle(user, unsettled);
        Memory created = Memory.remembered(user.id(), request.title(), request.content(), placement, request.executionId(), clock.instant())
            .fillSummary(request.summary() == null ? "" : request.summary())
            .kinds(request.kinds() == null ? MemoryKinds.NONE : request.kinds());
        created.provenance(created.provenance().with(request.provenance()));
        // key 를 풀지 못하면 줄을 넣기 전에 거절된다
        Memory saved = texts.insert(created);
        // 합친 옛 기억은 지우기 대기가 되고 새 기억이 그 출처 표시를 이어받는다(스펙 DECISION27, DECISION35). 하루 정리가 옮긴 제안은 대기 없이 지운다
        List<Long> replaced = new ArrayList<>(merges.merge(user, access, saved,
            request.replaces().stream().filter(id -> !proposals.contains(id)).toList(), List.of()));
        organizeProposals.eraseProposals(proposals, ORGANIZE_PROPOSAL);
        MemoryStatus previous = replaced.isEmpty() && !proposals.isEmpty() ? MemoryStatus.PROPOSED : null;
        replaced.addAll(proposals);
        record(saved.id(), user, request, MemoryCaptureKind.CREATED, saved.revision(), previous, replaced);
        return new MemoryRememberResult(MemoryRememberOutcome.REMEMBERED, saved.id(), replaced, notReplaced(request.replaces(), replaced),
            saved.kinds());
    }


    /**
     * 새 줄을 만들기 전에 거절한 같은 글을 정리한다. 지운 기억의 값은 비교하지 않고 새 기억은 별도 줄로 남긴다.
     */
    private void settle(CurrentUser user, List<Memory> unsettled) {
        for (Memory memory : unsettled) {
            memoryService.delete(user, memory.id());
        }
        memories.flush();
    }


    /** 쓸 수 없는 줄을 가리킨 저장의 결과다. 아무것도 바꾸지 않았다. {@code hidden} 은 있다는 사실을 알리지 않을 때의 결과다. */
    private static MemoryRememberResult refused(MemorySaveFit fit, Memory memory, MemoryRememberRequest request, MemoryRememberOutcome hidden) {
        MemoryRememberOutcome outcome = switch (fit) {
            case ARCHIVED -> MemoryRememberOutcome.ARCHIVED_COPY;
            case SUPERSEDED -> MemoryRememberOutcome.SUPERSEDED_BEFORE;
            case OTHER_TOOL -> MemoryRememberOutcome.WRONG_TOOL;
            case HIDDEN -> hidden;
            case WRITABLE -> throw new IllegalStateException("a writable memory is not refused");
        };
        Long id = fit == MemorySaveFit.HIDDEN ? null : memory.id();
        return new MemoryRememberResult(outcome, id, List.of(), notReplaced(request.replaces(), List.of()));
    }


    /** 요청한 번호 가운데 대신하지 못한 것을 요청한 순서로 낸다. */
    private static List<Long> notReplaced(List<Long> requested, List<Long> replaced) {
        return requested.stream().distinct().filter(id -> !replaced.contains(id)).toList();
    }


    /** 대화의 기록 줄로 그릴 기록이다. 남은 제안의 기록은 그리지 않는다. 받아들이기와 거절이 없어졌고 하루 정리가 그 제안을 처리한다. */
    public List<CapturedMemory> capturesOf(CurrentUser user, Long conversationId) {
        return capturesOf(user, conversationId, false);
    }


    /**
     * 한 대화에서 요청자가 남긴 기록과 그 항목을 만든 순으로 낸다. 되돌린 기록과 항목이 없어진 기록은 뺀다. 합친 기록에는 대신한 옛 기억 가운데 요청자가 지금
     * 읽을 수 있는 것의 제목을 붙인다. {@code withProposals} 가 참이면 남은 제안의 기록까지 낸다. 평가 대화 정리가 그 제안도 지우려고 쓴다.
     */
    public List<CapturedMemory> capturesOf(CurrentUser user, Long conversationId, boolean withProposals) {
        List<MemoryCapture> rows = captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(user.id(), conversationId).stream()
            .filter(row -> withProposals || row.kind() != MemoryCaptureKind.PROPOSED)
            .toList();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Memory> byId = memories
            .findAllById(rows.stream()
                .map(MemoryCapture::memoryId)
                .distinct()
                .toList())
            .stream()
            .filter(memory -> memory.isReadableBy(user.id()))
            .collect(Collectors.toMap(Memory::id, Function.identity()));
        Map<Long, String> titles = merges.titlesOf(user, rows.stream()
            .flatMap(row -> row.replacedMemoryIds().stream())
            .distinct()
            .toList());
        Map<Long, String> notes = revisionWriter.changeNotesOf(rows, byId);
        Instant now = clock.instant();
        return rows.stream()
            .filter(row -> shown(row, byId.get(row.memoryId())))
            .map(row -> MemoryCaptureKind.forgetting(row.kind())
                ? new CapturedMemory(row, byId.get(row.memoryId()), List.of(), forgetUndoable(row, byId.get(row.memoryId()), now))
                : new CapturedMemory(row, byId.get(row.memoryId()), row.replacedMemoryIds()
                    .stream()
                    .filter(titles::containsKey)
                    .map(titles::get)
                    .toList(), MemoryMerges.isMerge(row) ? merges.undoable(row, byId.get(row.memoryId()), now) : captureUndoable(row, byId.get(row.memoryId())), notes.get(row.id())))
            .toList();
    }


    /** 지운 기록이 가리킨 바로 그 판과 상태에서만 화면의 되돌리기를 내고, 그 뒤 지운 기록이 앞 기록으로 새지 않게 한다. */
    private boolean forgetUndoable(MemoryCapture capture, Memory memory, Instant now) {
        return memory != null && capture.baseRevision() != null && memory.revision() == capture.baseRevision() + 1
            && memory.status() == (capture.kind() == MemoryCaptureKind.FORGOTTEN ? MemoryStatus.FORGOTTEN : MemoryStatus.ACCEPTED)
            && forgetting.undoable(capture, now);
    }


    private static boolean captureUndoable(MemoryCapture row, Memory memory) {
        if (MemoryQueries.notTaskKnowledge(memory)) {
            return true;
        }
        return switch (row.kind()) {
            case UPDATED, ARCHIVED -> canRestoreRevision(row, memory);
            default -> Objects.equals(row.baseRevision(), memory.revision());
        };
    }


    private static boolean canRestoreRevision(MemoryCapture capture, Memory memory) {
        return Objects.equals(capture.baseRevision(), memory.revision() - 1);
    }


    /** 지우기 기록은 확정되어 줄이 없어도 「지웠어요」 줄로 보인다. 그 밖의 기록은 줄이 있고 지우기 대기가 아닐 때만 보인다. 지운 글이 다시 보이지 않게 한다. */
    private static boolean shown(MemoryCapture row, Memory memory) {
        return MemoryCaptureKind.forgetting(row.kind()) || memory != null && memory.status() != MemoryStatus.FORGOTTEN;
    }


    /**
     * 고친 기록 하나의 고치기 전과 뒤의 본문을 낸다. 뒤의 본문은 그 고치기가 남긴 버전이라 그 뒤에 다시 고쳤어도 그대로다. 대화 목록에 고친 줄로 보이지 않는
     * 기록(되돌린 기록, 지우기 대기 항목, 작업 지식)은 없는 기록과 같다.
     *
     * @throws ApiException 남의 기록이거나 없거나 고친 줄로 보이지 않으면 모두 같은 MEMORY_NOT_FOUND
     */
    public MemoryCaptureChanges changesOf(CurrentUser user, Long captureId) {
        MemoryCapture capture = captures.findById(captureId)
            .filter(row -> row.userId().equals(user.id()) && !row.undone() && row.kind() == MemoryCaptureKind.UPDATED)
            .orElseThrow(MemoryCaptureService::notFound);
        Memory memory = memories.findById(capture.memoryId())
            .filter(row -> row.isReadableBy(user.id()) && shown(capture, row) && MemoryQueries.notTaskKnowledge(row))
            .orElseThrow(MemoryCaptureService::notFound);
        int base = capture.baseRevision();
        Optional<String> before = revisionContent(memory.id(), base);
        Optional<String> after = memory.revision() == base + 1
            ? Optional.of(memory).filter(Memory::readable).map(Memory::content)
            : revisionContent(memory.id(), base + 1);
        return before.isPresent() && after.isPresent()
            ? MemoryCaptureChanges.of(before.get(), after.get())
            : MemoryCaptureChanges.INCOMPARABLE;
    }


    /** 남아 있는 버전의 본문이다. 지운 때가 적힌 버전은 되돌릴 수 있는 동안에도 내지 않는다. */
    private Optional<String> revisionContent(Long memoryId, int revision) {
        return revisions.findById(new MemoryRevisionId(memoryId, revision))
            .filter(row -> row.erasedAt() == null && row.readable())
            .map(MemoryRevision::content);
    }


    /**
     * 기록 하나를 되돌린다. 새 항목은 지우고, 기존 제안의 승인은 물리고, 고친 항목은 이전 판으로 돌린다. 이미 되돌렸으면 그대로 둔다.
     *
     * @return 이번 호출이 되돌렸는가. 이미 되돌린 기록이면 거짓이다
     * @throws ApiException 남의 기록이거나 없으면 MEMORY_NOT_FOUND, 제안이면 MEMORY_REVISION_CONFLICT, 고친 뒤에 다시 바뀐
     * 항목이면 MEMORY_REVISION_CONFLICT
     */
    @Transactional
    public boolean undo(CurrentUser user, Long captureId) {
        limit.lockWrites(user);
        MemoryCapture capture = captures.findByIdForUpdate(captureId).orElseThrow(MemoryCaptureService::notFound);
        if (!capture.userId().equals(user.id())) {
            throw notFound();
        }
        if (capture.undone()) {
            return false;
        }
        // 쓰기 잠금으로 읽어 이 뒤의 되돌리기가 같은 잠긴 줄을 쓰게 한다. 잠금 없이 읽으면 동시에 커밋된 지우기를 옛 값으로 덮는다(rule-68)
        if (!MemoryCaptureKind.forgetting(capture.kind())
            && memories.findByIdForUpdate(capture.memoryId()).filter(row -> row.status() == MemoryStatus.FORGOTTEN).isPresent()) {
            throw conflict("the memory was forgotten after it was remembered");
        }
        switch (capture.kind()) {
            case PROPOSED -> throw conflict("a proposal is decided, not undone");
            case CREATED -> {
                if (MemoryMerges.isMerge(capture)) {
                    merges.undo(user, capture);
                } else {
                    removeCreated(user, capture);
                }
            }
            case UPDATED, ARCHIVED -> restore(user, capture);
            case FORGOTTEN, FORGOTTEN_PART -> forgetting.undo(user, capture);
        }
        capture.undo(clock.instant());
        captures.save(capture);
        log.info("memory capture undone userId={} captureId={} kind={}", user.id(), captureId, capture.kind());
        return true;
    }


    /**
     * 한 기억을 고친 기록 여럿을 한 번에 되돌린다. 가장 먼저 고치기 전의 판으로 돌리고 그 기록들을 모두 되돌린 것으로 적는다. 평가 전용 사용자의 평가 대화가 고친
     * 것을 비울 때 쓴다(docs/features/admin/agent-quality/design.md 의 「비우기」). 하나씩 되돌리면 앞 기록을 되돌릴 때 판이 맞지 않아 막힌다.
     *
     * @param captureIds 같은 기억을 고친({@code UPDATED}, {@code ARCHIVED}) 요청자의 기록
     * @throws ApiException 남의 기록이거나 없거나 다른 기억의 기록이면 MEMORY_NOT_FOUND, 돌아갈 판이 없거나 읽을 수 없으면 MEMORY_REVISION_CONFLICT
     */
    @Transactional
    public void undoUpdates(CurrentUser user, Long memoryId, List<Long> captureIds) {
        List<MemoryCapture> rows = captures.findAllById(captureIds).stream()
            .filter(row -> !row.undone())
            .toList();
        if (rows.isEmpty()) {
            return;
        }
        for (MemoryCapture row : rows) {
            if (!row.userId().equals(user.id()) || !row.memoryId().equals(memoryId) || !MemoryCaptureKind.revised(row.kind())) {
                throw notFound();
            }
        }
        Memory memory = memories.findByIdForUpdate(memoryId).orElseThrow(MemoryCaptureService::notFound);
        if (!Objects.equals(memory.ownerUserId(), user.id()) || memory.scope() != MemoryScope.USER) {
            throw notFound();
        }
        int first = rows.stream().mapToInt(MemoryCapture::baseRevision).min().orElseThrow();
        MemoryRevision before = revisions
            .findById(new MemoryRevisionId(memoryId, first))
            .orElseThrow(() -> conflict("the previous revision is missing"));
        if (!before.readable()) {
            throw conflict("an unreadable revision is not restored here");
        }
        // 이전 버전을 남긴 뒤 합쳐 지워진 문서의 연결은 지금 문서로 잇는다
        memoryService.revise(user, memory, merges.followMergedKeys(user.id(), before.content(), before.changedAt()), before.summary(), before.retrieval());
        for (MemoryCapture row : rows) {
            row.undo(clock.instant());
            captures.save(row);
        }
        log.info("memory updates undone userId={} memoryId={} count={}", user.id(), memoryId, rows.size());
    }


    /** 바로 저장을 되돌린다. 새 항목은 지우고 기존 제안은 복원한다. 그 뒤에 고쳤으면 막고, 이미 없으면 기록만 되돌린다. */
    private void removeCreated(CurrentUser user, MemoryCapture capture) {
        Optional<Memory> found = memories.findByIdForUpdate(capture.memoryId());
        if (found.isEmpty()) {
            return;
        }
        if (capture.previousStatus() == MemoryStatus.PROPOSED) {
            Memory memory = found.get();
            if (!Objects.equals(memory.ownerUserId(), user.id()) || memory.scope() != MemoryScope.USER) {
                throw notFound();
            }
            if (memory.status() != MemoryStatus.ACCEPTED) {
                throw conflict("the memory status has changed after it was remembered");
            }
            restoreProposalSummary(user, memory, capture.baseRevision());
            memory.restoreProposal(clock.instant());
            Memory restored = memories.save(memory);
            // 받아들임을 무른 것이다. 첫 반응은 그대로 두고, 오래 가는 선호로 읽히지 않게 사용자의 마지막 결정을 남긴다.
            feedback.record(MemoryProposalFeedback.of(
                user, restored, FeedbackEventType.DISMISSED, FeedbackActor.USER, clock.instant())
                .reason(FeedbackLabeler.MEMORY_UNDO));
        } else {
            if (capture.baseRevision() != null && found.get().revision() != capture.baseRevision()) {
                throw conflict("the memory has changed after it was remembered");
            }
            memoryService.delete(user, capture.memoryId());
        }
    }


    /**
     * 남은 제안을 받아들이며 바꾼 요약을 되돌린다. 기록의 판은 받아들이기 전의 판이다. 판이 그대로면 바꾼 것이 없다. 한 판 늘었고 그 전 판이 제안
     * 상태면 이 호출이 받아들이기 전에 요약을 바꾼 것이라 그 판의 요약으로 돌린다. 그 밖에는 받아들인 뒤 다시 바뀐 것이라 막는다.
     */
    private void restoreProposalSummary(CurrentUser user, Memory memory, Integer base) {
        if (base == null || memory.revision() == base) {
            return;
        }
        Optional<MemoryRevision> before = memory.revision() == base + 1
            ? revisions.findById(new MemoryRevisionId(memory.id(), base))
            : Optional.empty();
        if (before.isEmpty() || before.get().status() != MemoryStatus.PROPOSED || !before.get().readable()) {
            throw conflict("the memory has changed after it was remembered");
        }
        memoryService.revise(user, memory, before.get().content(), before.get().summary(), before.get().retrieval());
    }


    private void restore(CurrentUser user, MemoryCapture capture) {
        Memory memory = memories.findByIdForUpdate(capture.memoryId()).orElseThrow(MemoryCaptureService::notFound);
        if (!Objects.equals(memory.ownerUserId(), user.id()) || memory.scope() != MemoryScope.USER) {
            throw notFound();
        }
        if (!canRestoreRevision(capture, memory)) {
            throw conflict("the memory has changed after it was remembered");
        }
        MemoryRevision before = revisions
            .findById(new MemoryRevisionId(memory.id(), capture.baseRevision()))
            .orElseThrow(() -> conflict("the previous revision is missing"));
        if (!before.readable()) {
            throw conflict("an unreadable revision is not restored here");
        }
        // 이전 버전을 남긴 뒤 합쳐 지워진 문서의 연결은 지금 문서로 잇는다
        memoryService.revise(user, memory, merges.followMergedKeys(user.id(), before.content(), before.changedAt()), before.summary(), before.retrieval());
    }


    /** 그 에이전트가 고칠 수 있는 요청자의 기억 가운데 제목이 같은 것이다. 제목은 암호문이라 풀어서 비교한다. */
    List<Memory> updatableTitled(CurrentUser user, MemoryAccess access, String title) {
        return memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, user.id(), MemoryStatus.ACCEPTED).stream()
            .filter(memory -> MemorySaveTargets.fit(user, access, memory, MemoryEntryType.MEMORY) == MemorySaveFit.WRITABLE
                && title.equals(memory.title().strip()))
            .toList();
    }


    /** 고칠 항목은 요청자가 쓰는 중인 개인 MEMORY 항목이고 이 실행이 받는 collection 에 있다. 고친 항목에 이번 호출의 출처 표시를 더한다. */
    private MemoryRememberResult update(
        CurrentUser user, MemoryAccess access, MemoryRememberRequest request, List<Long> proposals, boolean organizing) {
        Optional<Memory> found = memories.findByIdForUpdate(request.memoryId());
        if (found.isEmpty()) {
            return MemoryRememberResult.of(MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        }
        Memory memory = found.get();
        MemorySaveFit fit = MemorySaveTargets.fit(user, access, memory, MemoryEntryType.MEMORY);
        // 묶음은 문서라 여기서 고쳐지지 않는다. 하루 정리에 knowledge_write 로 고치라고 안내하지 않으려고 까닭을 먼저 알린다
        if (organizing && fit != MemorySaveFit.HIDDEN && MemoryTopics.linkedRecord(memory.documentKey())) {
            return MemoryRememberResult.of(MemoryRememberOutcome.LINKED_RECORD);
        }
        if (fit != MemorySaveFit.WRITABLE) {
            return refused(fit, memory, request, MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        }
        // 요약을 주지 않았으면 지금 요약을 둔다. 빈 글이면 지운다
        String current = memory.storedSummary() == null
            ? MemorySummaryRule.summaryOf(memory, request.content(), memory.retrieval())
            : memory.summary();
        String summary = request.summary() == null ? current : request.summary();
        // 고치기는 지금 제목을 그대로 둔다. 요청의 제목이 아니라 남을 제목과 새 본문, 요약을 함께 본다
        if (MemorySecrets.present(memory.title(), request.content(), summary)) {
            return MemoryRememberResult.of(MemoryRememberOutcome.SECRET_REFUSED);
        }
        if (request.content().equals(memory.content()) && summary.equals(memory.summary())) {
            // 준 종류만 다르면 새 버전 없이 종류만 바꾼다
            boolean changed = request.kinds() != null && targets.replaceKinds(memory, request.kinds());
            return MemoryRememberResult.saved(changed ? MemoryRememberOutcome.KINDS_UPDATED : MemoryRememberOutcome.ALREADY_KNOWN, memory);
        }
        int base = memory.revision();
        boolean held;
        try {
            // 암호화는 revision 을 남기기 전에 하므로 거절돼도 줄과 revision 이 바뀌지 않는다. 가림이 있으면 칸 구절을 다시 붙인다
            held = heldRevisions.revise(memory, request.content(), request.title(), request.summary(), MemoryHeldRevisions.MEMORY_CONTENT_MAX, content -> memoryService.revise(user, memory, content, summary, memory.retrieval()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return MemoryRememberResult.of(MemoryRememberOutcome.ENCRYPTION_UNAVAILABLE);
            }
            throw ex;
        }
        memory.provenance(memory.provenance().with(request.provenance()));
        // 마이그레이션이 겹쳐 건너뛴 줄은 고칠 때 key 를 받는다
        MemoryTopicKeys.ensure(memories, memory);
        // 하루 정리가 고치기 제안을 옮긴 쓰기면 그 제안을 지우고 기록에 제안을 옮겼다고 적는다. 하루 상한에 세지 않는다
        organizeProposals.eraseProposals(proposals, ORGANIZE_PROPOSAL);
        MemoryCapture updated = record(memory.id(), user, request, MemoryCaptureKind.UPDATED, base, proposals.isEmpty() ? null : MemoryStatus.PROPOSED, proposals);
        revisionWriter.noting(updated, memory, request.changeNote());
        if (request.kinds() != null) {
            targets.replaceKinds(memory, request.kinds());
        }
        return MemoryRememberResult.saved(held ? MemoryRememberOutcome.UPDATED_HELD : MemoryRememberOutcome.UPDATED, memory);
    }


    /**
     * 본문을 받지 않고 종류만 그 목록으로 바꾼다. 비어 있으면 모두 뗀다. 기억과 문서를 가리지 않는다. 버전과 되돌리기 기록을 남기지 않는다
     * ({@code docs/features/memory/career-doc-types/design.md} 의 「종류를 붙이는 도구」).
     */
    @Transactional
    public MemoryRememberResult setKinds(CurrentUser user, MemoryAccess access, Long memoryId, MemoryKinds kinds) {
        limit.lockWrites(user);
        Optional<Memory> found = memories.findByIdForUpdate(memoryId);
        if (found.isEmpty()) {
            return MemoryRememberResult.of(MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        }
        Memory memory = found.get();
        return switch (MemorySaveTargets.fit(user, access, memory)) {
            case WRITABLE -> {
                boolean changed = targets.replaceKinds(memory, kinds);
                log.info("memory kinds set userId={} memoryId={} count={} changed={}", user.id(), memoryId, kinds.values().size(), changed);
                yield MemoryRememberResult.saved(MemoryRememberOutcome.KINDS_UPDATED, memory);
            }
            case ARCHIVED -> new MemoryRememberResult(MemoryRememberOutcome.ARCHIVED_COPY, memoryId);
            case SUPERSEDED -> new MemoryRememberResult(MemoryRememberOutcome.SUPERSEDED_BEFORE, memoryId);
            case HIDDEN, OTHER_TOOL -> MemoryRememberResult.of(MemoryRememberOutcome.UPDATE_TARGET_NOT_FOUND);
        };
    }


    /** 새로 남기려던 글이 이미 있을 때 준 종류를 그 줄에 더한다. 이때는 빼지 않는다. */
    private void addKinds(Memory locked, MemoryKinds given) {
        if (given != null) {
            targets.replaceKinds(locked, locked.kinds().with(given));
        }
    }


    /**
     * 같은 글의 승인 전 제안을 받아들인다. 요약이 달라도 받아들이고 이번 호출의 요약과 출처 표시를 둔다(설계 DECISION17). 기록의 판은 되돌리기가 요약도 돌리도록
     * 받아들이기 전의 판이다.
     */
    private MemoryRememberResult acceptProposal(CurrentUser user, Memory existing, MemoryRememberRequest request) {
        // 요약을 받아들이기 전에 고친다. 그 revision 이 제안 상태로 남아 되돌리기가 이 호출이 바꾼 요약인지 알아본다
        int base = existing.revision();
        if (request.summary() != null && !request.summary().equals(existing.summary())) {
            memoryService.revise(user, existing, existing.content(), request.summary(), existing.retrieval());
        }
        Memory memory = memoryService.accept(user, existing.id());
        memory.provenance(memory.provenance().with(request.provenance()));
        record(memory.id(), user, request, MemoryCaptureKind.CREATED, base, MemoryStatus.PROPOSED, List.of());
        // 제안을 받아들인 저장은 합치지 않는다. 이번 호출의 replaces 는 모두 대신하지 못한 번호로 알린다
        addKinds(memory, request.kinds());
        return new MemoryRememberResult(MemoryRememberOutcome.REMEMBERED, memory.id(), List.of(), notReplaced(request.replaces(), List.of()),
            memory.kinds());
    }


    private MemoryCapture record(
        Long memoryId,
        CurrentUser user,
        MemoryRememberRequest request,
        MemoryCaptureKind kind,
        Integer base,
        MemoryStatus previousStatus,
        List<Long> replaced) {
        MemoryCapture saved = captures.save(MemoryCapture.of(
            memoryId,
            user.id(),
            request.conversationId(),
            request.executionId(),
            kind,
            base,
            previousStatus,
            request.externalRead())
            .replacing(replaced));
        log.info(
            "memory captured userId={} memoryId={} executionId={} kind={} replaced={}",
            user.id(),
            memoryId,
            request.executionId(),
            kind,
            replaced);
        return saved;
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such memory capture");
    }


    private static ApiException conflict(String message) {
        return new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, message);
    }
}
