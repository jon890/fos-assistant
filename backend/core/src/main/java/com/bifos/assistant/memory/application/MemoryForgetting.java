package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.application.port.LaterUserMessages;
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
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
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
 * 대화의 기억 지우기를 한다. 지운 줄은 바로 지우지 않고 지우기 대기({@code FORGOTTEN})로 두었다가, 같은 대화의 다음 메시지나 24시간 뒤 확정해 줄과
 * 이력의 값을 지운다. 계약은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「바로 지우기와 되돌리기(PR1)」 가 갖는다.
 *
 * <p>대상은 요청자의 쓰는 중 주제 문서다. 받는 조건(사람이 보낸 turn, 질문 원문의 지우라는 말)은 부르는 쪽이 본다. 지우기, 되돌리기, 확정은 그 줄을
 * 쓰기 잠금으로 읽고 한 트랜잭션에서 버전 기록과 함께 바꾼다. 확정은 다시 불러도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryForgetting {
    /** 대화의 지우기 기록 종류다. */
    private static final Set<MemoryCaptureKind> KINDS = Set.of(MemoryCaptureKind.FORGOTTEN, MemoryCaptureKind.FORGOTTEN_PART);
    /** 되돌리기 시간이다. 그 안에도 같은 대화에 메시지를 보내면 끝난다(설계 DECISION6). */
    public static final Duration UNDO_WINDOW = Duration.ofHours(24);
    /** 메시지 뒤 확정이 훑는 기록의 나이다. 더 오래된 기록은 시간 정리가 이미 확정했다. */
    private static final Duration SCAN_WINDOW = UNDO_WINDOW.plusHours(1);

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryMerges merges;
    private final MemoryTexts texts;
    private final LaterUserMessages laterMessages;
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
        Optional<Memory> found = memories.findByIdForUpdate(memoryId).filter(memory -> memory.isReadableBy(user.id(), user.groupId()));
        if (found.isEmpty() || !topicDocument(found.get())) {
            return MemoryForgetOutcome.NOT_FOUND;
        }
        Memory memory = found.get();
        if (memory.scope() == MemoryScope.GROUP) {
            return MemoryForgetOutcome.GROUP;
        }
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
            .filter(row -> row.status() == MemoryStatus.ACCEPTED)
            .ifPresent(row -> toForgotten(user.id(), row, erasedAt)));
        revisions.markErased(memory.id(), erasedAt);
        captures.save(MemoryCapture.of(memory.id(), user.id(), conversationId, executionId, kind, base, null, externalRead));
        log.info("memory forgotten userId={} memoryId={} executionId={} kind={}", user.id(), memory.id(), executionId, kind);
        return kind == MemoryCaptureKind.FORGOTTEN ? MemoryForgetOutcome.FORGOTTEN
            : held ? MemoryForgetOutcome.FORGOTTEN_PART_HELD : MemoryForgetOutcome.FORGOTTEN_PART;
    }


    /**
     * 지우기 기록 하나를 되돌린다. 통째로 지운 줄은 다시 쓰는 중으로, 일부 지운 줄은 지우기 전 버전으로 돌리고 이번 지우기의 표시만 비운다. 확정 여부가 아니라
     * 메시지 시각과 24시간으로 되돌릴 수 있는지 정한다.
     *
     * @throws ApiException 되돌리기 시간이 지났거나, 그 뒤에 바뀌었거나, 이미 확정됐으면 MEMORY_REVISION_CONFLICT
     */
    @Transactional
    public void undo(CurrentUser user, MemoryCapture capture) {
        if (!undoable(capture, clock.instant())) {
            throw conflict("the forget can no longer be undone");
        }
        Memory memory = memories.findByIdForUpdate(capture.memoryId())
            .filter(row -> row.scope() == MemoryScope.USER && Objects.equals(row.ownerUserId(), user.id()))
            .orElseThrow(() -> conflict("the forgotten memory is gone for good"));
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
        older.forEach(id -> forgottenAt(id, at).ifPresent(row -> restore(user.id(), row, at)));
        log.info("memory forget undone userId={} memoryId={} kind={}", user.id(), memory.id(), capture.kind());
    }


    /** 지우기 기록을 아직 되돌릴 수 있는가. 되돌리지 않았고, 24시간 안이고, 같은 대화에 그 뒤 사용자 메시지가 없다. */
    public boolean undoable(MemoryCapture capture, Instant now) {
        if (!MemoryCaptureKind.forgetting(capture.kind()) || capture.undone() || capture.createdAt() == null) {
            return false;
        }
        if (!now.isBefore(capture.createdAt().plus(UNDO_WINDOW))) {
            return false;
        }
        return capture.conversationId() == null || !laterMessages.sentAfter(capture.userId(), capture.conversationId(), capture.createdAt());
    }


    /**
     * 그 기억의 지우기를 되돌리기 시간과 상관없이 모두 확정한다. 지우기 대기 줄이면 값 없는 마지막 버전을 남기고 줄과 함께 대기로 바꾼 옛 대체 줄을 지운다. 그
     * 밖이면 지운 때가 적힌 버전의 값만 지운다. 다시 기억하기, 평가 정리, 관리자 확정이 부른다. 다시 불러도 결과가 같고, 부르는 쪽의 트랜잭션이 있으면 그 안에서 돈다.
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
            revisions.blankErased(memoryId);
        });
    }


    /**
     * 지우기 기록 하나를 확정한다. 그 기록이 적은 지운 때까지의 버전 값만 지우고, 줄은 지금의 지우기 대기가 그 기록이 만든 것일 때만 지운다. 같은 기억에 더 뒤의
     * 지우기가 있으면 그 지우기는 되돌릴 수 있게 남는다. 다시 불러도 결과가 같다.
     */
    void settle(MemoryCapture capture) {
        transactions.executeWithoutResult(status -> {
            Long memoryId = capture.memoryId();
            boolean pendingOfCapture = capture.kind() == MemoryCaptureKind.FORGOTTEN
                && memories.findByIdForUpdate(memoryId)
                    .filter(memory -> memory.status() == MemoryStatus.FORGOTTEN && memory.revision() == capture.baseRevision() + 1)
                    .isPresent();
            if (pendingOfCapture) {
                eraseForgotten(memoryId);
                return;
            }
            Instant erasedAt = revisions.findById(new MemoryRevisionId(memoryId, capture.baseRevision()))
                .map(MemoryRevision::changedAt)
                .orElse(capture.createdAt());
            revisions.blankErasedUntil(memoryId, erasedAt);
            Instant at = now();
            merges.supersededChain(memoryId).forEach(id -> forgottenAt(id, erasedAt).ifPresent(row -> erase(row, at)));
        });
    }


    /** 그 대화에서 그 사용자의 되돌리지 않은 지우기 가운데 그 뒤 메시지가 있는 것을 확정한다. 사용자 메시지를 저장한 트랜잭션이 끝난 뒤 부른다. */
    public void settleCaptured(Long userId, Long conversationId) {
        Instant now = clock.instant();
        captures.findByUserIdAndConversationIdAndKindInAndUndoneAtIsNullAndCreatedAtAfter(userId, conversationId, KINDS, now.minus(SCAN_WINDOW))
            .stream()
            .filter(capture -> !undoable(capture, now))
            .forEach(capture -> quietly(capture.memoryId(), () -> settle(capture)));
        merges.settleCaptured(userId, conversationId);
    }


    /**
     * 한 시간마다 되돌리기 시간이 끝난 지우기를 확정한다. 24시간이 지난 대기 줄과 지운 값이 남은 버전, 그리고 그 뒤 메시지가 있는 지우기다. 메시지를 남기는 경로
     * 가운데 확정을 부르지 않는 것도 여기서 덮는다.
     */
    @Scheduled(cron = "0 17 * * * *")
    public void settleExpired() {
        Instant now = clock.instant();
        Instant before = now.minus(UNDO_WINDOW);
        Set<Long> ids = new LinkedHashSet<>();
        // 대기로 바뀐 지 24시간이 지난 줄은 그 뒤 지우기가 없으므로 통째로 확정한다
        memories.findForgottenIdsBefore(before).forEach(id -> {
            ids.add(id);
            quietly(id, () -> settle(id));
        });
        // 지운 때가 24시간 전인 버전만 비운다. 같은 기억의 더 뒤 지우기는 아직 되돌릴 수 있다
        revisions.findErasedPendingMemoryIds(before).forEach(id -> {
            ids.add(id);
            quietly(id, () -> transactions.executeWithoutResult(status -> revisions.blankErasedUntil(id, before)));
        });
        captures.findByKindInAndUndoneAtIsNullAndCreatedAtAfter(KINDS, now.minus(SCAN_WINDOW)).stream()
            .filter(capture -> !undoable(capture, now))
            .forEach(capture -> {
                ids.add(capture.memoryId());
                quietly(capture.memoryId(), () -> settle(capture));
            });
        int merged = merges.settleExpired();
        if (!ids.isEmpty() || merged > 0) {
            log.info("memory forgets settled count={} merges={}", ids.size(), merged);
        }
    }


    /** 그 사용자들의 지우기 대기와 지운 값이 남은 버전을 모두 바로 확정하고 확정한 기억 수를 낸다. 직전 이미지로 되돌리기 전에 관리자가 부른다. */
    public int settleUsers(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return 0;
        }
        Set<Long> ids = new LinkedHashSet<>(memories.findForgottenIdsOf(userIds));
        ids.addAll(revisions.findErasedPendingMemoryIdsOf(userIds));
        ids.forEach(this::settle);
        return ids.size();
    }


    /**
     * 출처별 한꺼번에 지우기다. 그 표시가 있는 요청자의 주제 문서(보관한 것과 개인 작업 지식 포함)를 지우기 대기로 바꾸고 번호를 낸다. 기록을 남기지 않으므로 대화
     * 메시지로 확정되지 않고 24시간 뒤 시간 정리가 확정한다. 같은 글을 다시 기억해도 부딪히지 않게 제안 중복 키를 비운다. 계약은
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
                row.rekeyProposalDedup(null);
                toForgotten(user.id(), row, at);
                forgotten.add(row.id());
                // 이 줄이 합쳐 대신한 옛 줄도 같은 사실을 담으므로 함께 대기로 둔다. 되돌리기와 확정이 지운 때로 함께 찾는다
                Instant erasedAt = erasedAtOf(row);
                merges.supersededChain(row.id()).forEach(older -> memories.findByIdForUpdate(older)
                    .filter(old -> old.status() == MemoryStatus.ACCEPTED)
                    .ifPresent(old -> {
                        old.rekeyProposalDedup(null);
                        toForgotten(user.id(), old, erasedAt);
                    }));
            });
        }
        log.info("memory forgotten by provenance userId={} kind={} count={}", user.id(), kind, forgotten.size());
        return forgotten;
    }


    /**
     * 출처별 지우기를 되돌린다. 받은 번호 가운데 요청자의 지우기 대기이고, 출처 표시가 있고 다른 기억에 합쳐지지 않았고, 지금의 대기를 대화의 지우기가 만들지
     * 않았고, 24시간 안인 줄만 다시 쓰는 중으로 돌리고 그 번호를 낸다. 대화에서 지운 줄은 다음 메시지 전까지만 되돌린다는 규칙을 우회하지 않게 이 길로 되돌리지 않는다.
     */
    @Transactional
    public List<Long> undoByProvenance(CurrentUser user, Collection<Long> ids) {
        Instant now = clock.instant();
        List<Long> restored = new ArrayList<>();
        List<Long> rekeyed = new ArrayList<>();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            Optional<Memory> found = memories.findByIdForUpdate(id).filter(row -> undoableByProvenance(user, row, now));
            if (found.isEmpty()) {
                continue;
            }
            Memory row = found.get();
            Instant erasedAt = erasedAtOf(row);
            restore(user.id(), row, erasedAt);
            merges.supersededChain(row.id()).forEach(older -> forgottenAt(older, erasedAt).ifPresent(old -> {
                restore(user.id(), old, erasedAt);
                rekeyed.add(old.id());
            }));
            restored.add(row.id());
            rekeyed.add(row.id());
        }
        // 비웠던 중복 키를 다시 낸다. 에이전트가 남긴 기억만 키를 가졌고, 같은 글의 다른 줄이 그 키를 가졌으면 비운 채 둔다
        rekeyed.forEach(id -> memories.findById(id)
            .filter(row -> row.entryType() == MemoryEntryType.MEMORY && row.proposedByExecutionId() != null && row.readable())
            .map(row -> texts.proposalDedupKey(row.ownerUserId(), row.title(), row.content()))
            .filter(key -> memories.findIdByProposalDedupKey(key).isEmpty())
            .ifPresent(key -> memories.restoreProposalDedupKey(id, key)));
        log.info("memory provenance forget undone userId={} count={}", user.id(), restored.size());
        return restored;
    }


    /**
     * 같은 key 로 새로 쓰려는 지우기 대기 줄을 다룬다. 대화의 지우기 대기면 먼저 확정하고 참을 낸다. 출처별 지우기의 대기면 24시간 되돌리기를 지키려고 확정하지 않고
     * 거짓을 낸다. 부르는 쪽은 거짓이면 다른 key 를 쓰라고 답한다.
     */
    public boolean settleIfCaptured(Long memoryId) {
        if (memories.findById(memoryId).filter(row -> pendingOfCapture(row) || merges.mergedInto(row).isPresent()).isEmpty()) {
            return false;
        }
        settle(memoryId);
        return true;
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
    private Optional<Memory> forgottenAt(Long memoryId, Instant erasedAt) {
        return memories.findByIdForUpdate(memoryId)
            .filter(row -> row.status() == MemoryStatus.FORGOTTEN && revisions.existsByIdMemoryIdAndErasedAt(row.id(), erasedAt));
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
        for (Long older : merges.supersededChain(memoryId)) {
            memories.findByIdForUpdate(older).filter(row -> row.status() == MemoryStatus.FORGOTTEN).ifPresent(row -> erase(row, at));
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
