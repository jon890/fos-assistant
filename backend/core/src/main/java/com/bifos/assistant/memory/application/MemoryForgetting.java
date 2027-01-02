package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRevisions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화의 기억 지우기를 한다. 지운 줄은 바로 지우지 않고 지우기 대기({@code FORGOTTEN})로 두었다가, 24시간 뒤 확정해 줄과
 * 이력의 값을 지운다. 계약은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「바로 지우기와 되돌리기(PR1)」 가 갖는다.
 *
 * <p>대상은 요청자의 쓰는 중 주제 문서다. 받는 조건(사람이 보낸 turn, 모델이 옮긴 사용자의 말)은 부르는 쪽이 본다. 지우기, 되돌리기, 확정은 그 줄을
 * 쓰기 잠금으로 읽고 한 트랜잭션에서 버전 기록과 함께 바꾼다. 확정은 다시 불러도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryForgetting {
    /** 되돌리기 시간이다. 논리적 만료는 시간 정리와 무관하다. */
    public static final Duration UNDO_WINDOW = Duration.ofHours(24);

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryMerges merges;
    private final MemoryCaptureLimit limit;
    private final MemoryHeldRevisions heldRevisions;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 요청자의 주제 문서 하나를 지운다. 남길 본문이 없으면 통째로 지우기 대기로 바꾸고, 있으면 그 제목과 본문, 요약으로 고친다. 두 경우 모두 그 문서의 지금까지
     * 모든 버전에 지운 때를 적고, 그 문서가 대신한 옛 줄(지운 사실이 든 옛 본문)을 함께 대기로 두고, 지우기 기록을 남긴다.
     *
     * @param access 그 실행이 받는 collection. 받지 않는 문서는 지우지 않는다
     * @param remaining 일부만 지울 때 남길 값. 통째로 지우면 null 이다
     */
    @Transactional
    public MemoryForgetOutcome forget(
        CurrentUser user,
        MemoryAccess access,
        Long memoryId,
        MemoryRemainder remaining,
        Long executionId,
        Long conversationId,
        boolean externalRead) {
        Optional<Memory> found = memories.findByIdForUpdate(memoryId).filter(memory -> memory.isReadableBy(user.id()));
        if (found.isEmpty() || !topicDocument(found.get())) {
            return MemoryForgetOutcome.NOT_FOUND;
        }
        Memory memory = found.get();
        if (!access.allows(memory)) {
            return MemoryForgetOutcome.NOT_READABLE;
        }
        int base = memory.revision();
        Instant at = now();
        List<Long> older = merges.supersededChain(memory.id());
        MemoryCaptureKind kind;
        boolean held = false;
        if (remaining == null) {
            toForgotten(user.id(), memory, at);
            kind = MemoryCaptureKind.FORGOTTEN;
        } else {
            if (!memory.readable()) {
                return MemoryForgetOutcome.ENCRYPTION_UNAVAILABLE;
            }
            String title = remaining.title() == null ? memory.title() : remaining.title();
            String content = remaining.content();
            String summary = memory.entryType() == MemoryEntryType.MEMORY && remaining.summary() != null ? remaining.summary() : "";
            if (MemorySecrets.present(title, content, summary)) {
                return MemoryForgetOutcome.SECRET_REFUSED;
            }
            if (title.equals(memory.title()) && content.equals(memory.content()) && summary.equals(memory.summary()) && older.isEmpty()) {
                return MemoryForgetOutcome.UNCHANGED;
            }
            try {
                // 가림이 있으면 남길 본문 뒤에 칸 구절을 다시 붙인다. 통째로 지우기는 가림과 상관없이 받는다
                held = heldRevisions.revise(memory, content, remaining.title(), summary, MemoryHeldRevisions.MEMORY_CONTENT_MAX,
                    stored -> revisionWriter.revise(user, memory, title, stored, summary, memory.retrieval()));
            } catch (ApiException ex) {
                if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                    return MemoryForgetOutcome.ENCRYPTION_UNAVAILABLE;
                }
                throw ex;
            }
            kind = MemoryCaptureKind.FORGOTTEN_PART;
        }
        // 합친 문서를 지우면 그 합치기의 옛 문서도 함께 없어진다. 옛 내용이 되돌리기로 되살아나지 않게 확정한다(스펙 DECISION27)
        merges.settleOf(memory.id());
        // 고친 버전의 changed_at 과 같은 시각을 지운 때로 적는다. 되돌리기와 확정이 이 시각으로 이번 지우기의 버전과 옛 줄을 찾는다
        Instant erasedAt = revisions.findById(new MemoryRevisionId(memory.id(), base)).map(MemoryRevision::changedAt).orElse(at);
        older.forEach(id -> memories.findByIdForUpdate(id)
            .filter(row -> row.isReadableBy(user.id()) && row.status() == MemoryStatus.ACCEPTED)
            .ifPresent(row -> toForgotten(user.id(), row, erasedAt)));
        revisions.markErased(memory.id(), erasedAt);
        captures.save(MemoryCapture.of(memory.id(), user.id(), conversationId, executionId, kind, base, null, externalRead));
        log.info("memory forgotten userId={} memoryId={} executionId={} kind={}", user.id(), memory.id(), executionId, kind);
        return kind == MemoryCaptureKind.FORGOTTEN ? MemoryForgetOutcome.FORGOTTEN
            : held ? MemoryForgetOutcome.FORGOTTEN_PART_HELD : MemoryForgetOutcome.FORGOTTEN_PART;
    }


    /**
     * 지우기 기록 하나를 되돌린다. 통째로 지운 줄은 다시 쓰는 중으로, 일부 지운 줄은 지우기 전 버전으로 돌리고 이번 지우기의 표시만 비운다. 확정 여부가 아니라
     * 지운 때부터 24시간으로 되돌릴 수 있는지 정한다.
     *
     * @throws ApiException 되돌리기 시간이 지났거나, 그 뒤에 바뀌었거나, 이미 확정됐으면 MEMORY_REVISION_CONFLICT
     */
    @Transactional
    public void undo(CurrentUser user, MemoryCapture capture) {
        if (!Objects.equals(capture.userId(), user.id())) {
            throw conflict("the forget does not belong to the user");
        }
        limit.lockWrites(user);
        Memory memory = memories.findByIdForUpdate(capture.memoryId())
            .filter(row -> row.scope() == MemoryScope.USER && Objects.equals(row.ownerUserId(), user.id()))
            .orElseThrow(() -> conflict("the forgotten memory is gone for good"));
        // 잠금을 기다리는 동안 24시간이 지났을 수도 있다. 잠긴 현재 줄로 다시 판정한다.
        if (!undoable(capture, clock.instant())) {
            throw conflict("the forget can no longer be undone");
        }
        int base = capture.baseRevision();
        MemoryRevision before = revisions.findById(new MemoryRevisionId(memory.id(), base))
            .orElseThrow(() -> conflict("the previous revision is missing"));
        if (memory.revision() != base + 1) {
            throw conflict(memory.status() == MemoryStatus.FORGOTTEN ? "the forgotten memory has changed" : "the memory has changed after it was forgotten");
        }
        Instant at = before.changedAt();
        List<Long> older = merges.supersededChain(memory.id());
        if (capture.kind() == MemoryCaptureKind.FORGOTTEN) {
            if (memory.status() != MemoryStatus.FORGOTTEN) {
                throw conflict("the memory is not waiting to be forgotten");
            }
            restore(user.id(), memory, at);
        } else {
            if (before.blanked() || !before.readable()) {
                throw conflict("the previous revision cannot be restored");
            }
            revisionWriter.revise(user, memory, before.title(), merges.followMergedKeys(user.id(), before.content(), at), before.summary(),
                before.retrieval());
            revisions.unmarkErased(memory.id(), at);
        }
        // 이번 지우기가 함께 대기로 둔 옛 줄만 되돌린다. 앞선 다른 지우기가 둔 줄은 그대로 둔다
        older.forEach(id -> forgottenAt(user.id(), id, at).ifPresent(row -> restore(user.id(), row, at)));
        log.info("memory forget undone userId={} memoryId={} kind={}", user.id(), memory.id(), capture.kind());
    }


    /** 아직 값이 남아 있고, 지운 때에서 24시간이 지나지 않은 기록인가. 같은 대화의 다음 메시지는 관계 없다. */
    public boolean undoable(MemoryCapture capture, Instant now) {
        return MemoryCaptureKind.forgetting(capture.kind()) && !capture.undone() && withinWindow(capture.createdAt(), now)
            && prior(capture).filter(row -> row.erasedAt() != null && !row.blanked() && withinWindow(row.changedAt(), now)).isPresent();
    }


    /** 지우기의 변경 시각과 기록 시각 중 먼저인 때로부터 24시간이다. 기록 저장 지연으로 시간을 늘리지 않는다. */
    public boolean expired(MemoryCapture capture, Instant now) {
        return !withinWindow(capture.createdAt(), now) || prior(capture).map(row -> !withinWindow(row.changedAt(), now)).orElse(false);
    }


    private static boolean withinWindow(Instant at, Instant now) {
        return at != null && now.isBefore(at.plus(UNDO_WINDOW));
    }


    private Optional<MemoryRevision> prior(MemoryCapture capture) {
        return capture.baseRevision() == null ? Optional.empty()
            : revisions.findById(new MemoryRevisionId(capture.memoryId(), capture.baseRevision()));
    }


    /**
     * 그 기억의 지우기를 되돌리기 시간과 상관없이 모두 확정한다. 지우기 대기 줄이면 값 없는 마지막 버전을 남기고 줄과 함께 대기로 바꾼 옛 대체 줄을 지운다. 그
     * 밖이면 지운 때가 적힌 버전의 값만 지운다. 평가 계정의 명시적 정리가 부른다. 다시 불러도 결과가 같고, 부르는 쪽의 트랜잭션이 있으면 그 안에서 돈다.
     */
    public void settle(Long memoryId) {
        transactions.executeWithoutResult(status -> {
            Optional<Memory> found = memories.findByIdForUpdate(memoryId);
            if (found.isPresent() && merges.mergedInto(found.get()).isPresent()) {
                merges.eraseMerged(found.get());
                return;
            }
            if (found.isPresent() && found.get().status() == MemoryStatus.FORGOTTEN) {
                eraseForgotten(memoryId);
                return;
            }
            revisionWriter.blankErased(memoryId);
        });
    }


    /** 한 시간마다 24시간이 지난 지우기를 확정한다. 후보는 나이에 상한을 두지 않아 실패하거나 놓친 작업도 다시 처리한다. */
    @Scheduled(cron = "0 17 * * * *")
    public void settleExpired() {
        Instant before = clock.instant().minus(UNDO_WINDOW);
        Set<Long> ids = new LinkedHashSet<>();
        memories.findForgottenIdsBefore(before).forEach(id -> {
            ids.add(id);
            quietly(id, () -> transactions.executeWithoutResult(status -> {
                // 후보를 읽은 뒤 되돌리고 다시 지운 줄을 지우지 않는다.
                memories.findByIdForUpdate(id)
                    .filter(row -> row.status() == MemoryStatus.FORGOTTEN && !row.updatedAt().isAfter(before))
                    .ifPresent(row -> {
                        if (merges.mergedInto(row).isPresent()) {
                            merges.eraseMerged(row);
                        } else {
                            eraseForgotten(id);
                        }
                    });
            }));
        });
        revisions.findErasedPendingMemoryIds(before).forEach(id -> {
            ids.add(id);
            quietly(id, () -> transactions.executeWithoutResult(status -> {
                // 되돌리기와 같은 줄을 잠근 뒤 현재 erased_at 만 비운다. 이미 지워진 줄의 이력도 정리한다.
                memories.findByIdForUpdate(id);
                revisionWriter.blankErasedUntil(id, before);
            }));
        });
        int merged = merges.settleExpired();
        if (!ids.isEmpty() || merged > 0) {
            log.info("memory forgets settled count={} merges={}", ids.size(), merged);
        }
    }


    /**
     * 출처별 한꺼번에 지우기다. 그 표시가 있는 요청자의 주제 문서(보관한 것과 개인 작업 지식 포함)를 지우기 대기로 바꾸고 번호를 낸다. 기록을 남기지 않으므로 대화
     * 메시지로 확정되지 않고 24시간 뒤 시간 정리가 확정한다. 계약은
     * {@code docs/features/memory/memory-capture-rules/design.md} 의 「출처별 한꺼번에 지우기(PR2)」 가 갖는다.
     */
    @Transactional
    public List<Long> forgetByProvenance(CurrentUser user, MemoryProvenance.Kind kind) {
        Instant at = now();
        List<Long> forgotten = new ArrayList<>();
        // 출처 표시는 JSON 칸이라 데이터베이스가 아니라 여기서 고른다. 번호만 먼저 읽고 줄은 처음 읽을 때 쓰기 잠금을 잡아 판정한다(rule-68)
        List<Long> candidates = memories.findIdsByOwnerAndScope(user.id(), MemoryScope.USER).stream().sorted().toList();
        for (Long id : candidates) {
            memories.findByIdForUpdate(id).filter(row -> provenanceTopic(row, kind)).ifPresent(row -> {
                toForgotten(user.id(), row, at);
                forgotten.add(row.id());
                // 이 줄이 합쳐 대신한 옛 줄도 같은 사실을 담으므로 함께 대기로 둔다. 되돌리기와 확정이 지운 때로 함께 찾는다
                Instant erasedAt = erasedAtOf(row);
                merges.supersededChain(row.id()).forEach(older -> memories.findByIdForUpdate(older)
                    .filter(old -> old.isReadableBy(user.id()) && old.status() == MemoryStatus.ACCEPTED)
                    .ifPresent(old -> {
                        toForgotten(user.id(), old, erasedAt);
                    }));
            });
        }
        log.info("memory forgotten by provenance userId={} kind={} count={}", user.id(), kind, forgotten.size());
        return forgotten;
    }


    /**
     * 출처별 지우기를 되돌린다. 받은 번호 가운데 요청자의 지우기 대기이고, 출처 표시가 있고 다른 기억에 합쳐지지 않았고, 지금의 대기를 대화의 지우기가 만들지
     * 않았고, 24시간 안인 줄만 다시 쓰는 중으로 돌리고 그 번호를 낸다. 대화에서 지운 줄은 그 지우기 기록을 통해서만 되돌린다.
     */
    @Transactional
    public List<Long> undoByProvenance(CurrentUser user, Collection<Long> ids) {
        limit.lockWrites(user);
        List<Long> restored = new ArrayList<>();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            Optional<Memory> found = memories.findByIdForUpdate(id).filter(row -> undoableByProvenance(user, row, clock.instant()));
            if (found.isEmpty()) {
                continue;
            }
            Memory row = found.get();
            Instant erasedAt = erasedAtOf(row);
            restore(user.id(), row, erasedAt);
            merges.supersededChain(row.id()).forEach(older -> forgottenAt(user.id(), older, erasedAt).ifPresent(old -> {
                restore(user.id(), old, erasedAt);
            }));
            restored.add(row.id());
        }
        log.info("memory provenance forget undone userId={} count={}", user.id(), restored.size());
        return restored;
    }


    /** 같은 key 로 쓰려면 대화에서 지운 현재 줄의 24시간이 지났을 때만 먼저 확정한다. */
    public boolean settleIfExpired(Long memoryId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            Optional<Memory> found = memories.findByIdForUpdate(memoryId)
                .filter(row -> pendingOfCapture(row) && !clock.instant().isBefore(row.updatedAt().plus(UNDO_WINDOW)));
            if (found.isEmpty()) {
                return false;
            }
            eraseForgotten(memoryId);
            return true;
        }));
    }


    /**
     * 출처별 지우기로 되돌릴 수 있는 요청자의 줄 번호를 낸다. 화면을 다시 열어도 24시간 안이면 「n개를 지웠어요 [되돌리기]」 를 다시 보이려는 것이다. 판정은
     * {@link #undoByProvenance} 와 같다.
     */
    @Transactional(readOnly = true)
    public List<Long> undoableByProvenance(CurrentUser user) {
        Instant now = clock.instant();
        // 요청자의 지우기 대기 줄만 데이터베이스에서 고르고, 나머지 판정은 되돌리기와 같은 메서드로 한다
        return memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, user.id(), MemoryStatus.FORGOTTEN).stream()
            .filter(row -> undoableByProvenance(user, row, now))
            .map(Memory::id)
            .toList();
    }


    /** 요청자의 지우기 대기이고, 출처 표시가 있고 다른 기억에 합쳐지지 않았고, 대화의 지우기가 만든 대기가 아니고, 24시간 안인 줄인가. */
    private boolean undoableByProvenance(CurrentUser user, Memory row, Instant now) {
        return row.scope() == MemoryScope.USER && Objects.equals(row.ownerUserId(), user.id())
            && row.status() == MemoryStatus.FORGOTTEN && row.updatedAt().plus(UNDO_WINDOW).isAfter(now)
            && row.supersededByMemoryId() == null && !row.provenance().marks().isEmpty()
            && !pendingOfCapture(row) && merges.mergedInto(row).isEmpty();
    }


    /**
     * 지금의 지우기 대기를 대화의 통째 지우기가 만들었는가. 그 기록의 기준 버전 다음이 줄의 지금 버전이어야 한다. 예전에 일부 지운 기록이 남아 있어도 그 뒤 출처별로
     * 지운 대기는 여기에 들지 않는다.
     */
    private boolean pendingOfCapture(Memory memory) {
        return memory.status() == MemoryStatus.FORGOTTEN
            && captures.findByMemoryIdAndKindAndUndoneAtIsNull(memory.id(), MemoryCaptureKind.FORGOTTEN).stream()
                .anyMatch(capture -> memory.revision() == capture.baseRevision() + 1);
    }


    /** 지우기 대기로 바꾼 때다. 대기로 바꾸며 남긴 버전의 시각이고, 함께 대기로 둔 옛 줄을 이 시각으로 찾는다. */
    private Instant erasedAtOf(Memory pending) {
        return revisions.findById(new MemoryRevisionId(pending.id(), pending.revision() - 1))
            .map(MemoryRevision::changedAt)
            .orElse(pending.updatedAt());
    }


    /** 출처별 지우기의 대상이다. 쓰는 중이거나 보관한 요청자의 주제 문서(기억, 개인 문서, 개인 작업 지식)이고 그 표시가 있다. */
    private static boolean provenanceTopic(Memory memory, MemoryProvenance.Kind kind) {
        boolean document = memory.entryType() == MemoryEntryType.DOCUMENT;
        return memory.scope() == MemoryScope.USER
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && (memory.entryType() == MemoryEntryType.MEMORY || document)
            && memory.provenance().marks().stream().anyMatch(mark -> mark.kind() == kind);
    }


    /** 그 시각의 지우기가 대기로 둔 줄이면 쓰기 잠금으로 읽어 낸다. 그 지우기는 그 줄의 버전 하나에 같은 시각을 지운 때로 적었다. */
    private Optional<Memory> forgottenAt(Long userId, Long memoryId, Instant erasedAt) {
        return memories.findByIdForUpdate(memoryId)
            .filter(row -> row.isReadableBy(userId) && row.status() == MemoryStatus.FORGOTTEN && erasedAtOf(row).equals(erasedAt) && revisions.existsByIdMemoryIdAndErasedAt(row.id(), erasedAt));
    }


    /** 쓰는 중 주제 문서인가. 기억 항목이거나 문서이고, 받아들였고, 대체되지 않았다. 출처 원문과 제안, 거절, 대기 줄은 아니다. */
    private static boolean topicDocument(Memory memory) {
        return memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && (memory.entryType() == MemoryEntryType.MEMORY || memory.entryType() == MemoryEntryType.DOCUMENT);
    }


    private void toForgotten(Long userId, Memory memory, Instant at) {
        revisionWriter.toPending(userId, memory, at, null);
    }


    /** 지우기 대기 줄을 다시 쓰는 중으로 돌린다. 대기 중에 합쳐 지워진 문서의 연결이 본문에 있으면 버전을 하나 더 남기고 지금 문서로 잇는다. {@code at} 은 대기로 바꾼 때다. */
    private void restore(Long userId, Memory memory, Instant at) {
        if (memory.documentKey() != null && MemoryTopics.topicEntry(memory.entryType(), memory.collection())
            && memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, userId, memory.documentKey()).stream()
                .anyMatch(other -> !other.id().equals(memory.id()) && MemoryTopics.personal(other))) {
            throw conflict("the restored memory key is already in use");
        }
        revisionWriter.restorePending(userId, memory, at);
        // 버전 쿼리가 영속성 컨텍스트를 비워 줄이 떨어져 나간다. 새로 읽어 고친다
        memories.findByIdForUpdate(memory.id()).filter(row -> MemoryTopics.personal(row) && row.readable()).ifPresent(row -> {
            String content = merges.followMergedKeys(userId, row.content(), at);
            if (!content.equals(row.content())) {
                revisionWriter.revise(userId, row, row.title(), content, row.summary(), row.retrieval(), null);
            }
        });
    }


    /** 지우기 대기 줄과 그 줄과 함께 대기로 바꾼 옛 대체 줄을 지운다. 부르는 쪽의 트랜잭션 안에서 돈다. */
    private void eraseForgotten(Long memoryId) {
        Instant at = now();
        Memory pending = memories.findByIdForUpdate(memoryId).orElseThrow();
        Instant erasedAt = erasedAtOf(pending);
        for (Long older : merges.supersededChain(memoryId)) {
            forgottenAt(pending.ownerUserId(), older, erasedAt).ifPresent(row -> erase(row, at));
        }
        erase(memories.findByIdForUpdate(memoryId).orElseThrow(), at);
    }


    private void erase(Memory memory, Instant at) {
        revisionWriter.erase(memory, at, null);
    }


    private void quietly(Long memoryId, Runnable settle) {
        try {
            settle.run();
        } catch (RuntimeException ex) {
            log.warn("memory forget settle failed memoryId={} kind={}", memoryId, ex.getClass().getSimpleName());
        }
    }


    /** 버전 기록의 시각 칸(DATETIME(6))과 같은 정밀도다. 지운 때 표시를 시각으로 다시 찾으므로 저장 전후 값이 같아야 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }


    private static ApiException conflict(String message) {
        return new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, message);
    }
}
