package com.bifos.assistant.memory.application;

import java.util.stream.Collectors;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.SealedMemoryText;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 잠가 읽은 기억의 revision 저장과 제목, 본문의 암호화, 지울 때 딸린 줄의 정리를 맡는다. 트랜잭션은 호출한 서비스가 정한다.
 *
 * <p>암호화는 {@link MemoryTexts} 가 한다(ADR-20261103 / memory-encryption).
 */
@Component
@RequiredArgsConstructor
public class MemoryRevisionWriter {

    /** 사용자 프로필로 칸 조각을 옮긴 버전의 바뀐 까닭이다. */
    public static final String PROFILE_MOVED = "profile:moved";

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryVectorCache vectorCache;
    private final MemoryTexts texts;
    private final Clock clock;


    /** 호출자가 권한과 버전을 확인하고 잠근 문서를 고친다. 기존 출처와 요약을 보존한다. */
    public void reviseLockedDocument(CurrentUser user, Memory locked, String content, MemoryRetrieval retrieval) {
        revise(user, locked, content, retrieval);
    }


    /** 호출자가 권한과 버전을 확인하고 잠근 문서를 이전 버전과 출처를 보존하며 보관한다. */
    public void archiveLockedDocument(CurrentUser user, Memory locked) {
        revise(user, locked, locked.content(), locked.summary(), MemoryRetrieval.ARCHIVE);
    }


    Memory revise(CurrentUser user, Memory memory, String content, MemoryRetrieval retrieval) {
        // 요약을 정한 적이 없는(NULL) 줄은 빈 글로 굳히지 않고 요약 규칙으로 정한다
        String summary = memory.storedSummary() == null
            ? MemorySummaryRule.summaryOf(memory, content, retrieval)
            : memory.summary();
        return revise(user, memory, content, summary, retrieval);
    }


    /**
     * 사람이 화면에서 고친다. 본문이 바뀌면 출처 표시를 비운다. 꺼내는 방식만 바꾸면 그대로 둔다(ADR-20261204 / memory-auto-save).
     *
     * @param summary 새 요약. null 이면 지금 요약을 두되, 요약 칸이 없는 화면(지식 문서)에서 본문이 바뀌면 옛 사실이 요약 구역에 남지 않게 비운다
     */
    Memory reviseOnScreen(CurrentUser user, Memory memory, String content, String summary, MemoryRetrieval retrieval) {
        boolean changed = !content.equals(memory.content());
        if (changed) {
            memory.provenance(MemoryProvenance.NONE);
        }
        String next = summary == null && changed && !memory.summary().isEmpty() ? "" : summary;
        return next == null ? revise(user, memory, content, retrieval) : revise(user, memory, content, next, retrieval);
    }


    /**
     * 본문과 요약, 꺼내는 방식을 고친다. 고치기 전의 값을 revision 으로 남긴다.
     *
     * @param summary 새 요약. 빈 글이면 요약을 지운다
     */
    Memory revise(CurrentUser user, Memory memory, String content, String summary, MemoryRetrieval retrieval) {
        return revise(user, memory, memory.readable() ? memory.title() : null, content, summary, retrieval);
    }


    /**
     * 제목과 본문, 요약, 꺼내는 방식을 고친다. 고치기 전의 값을 revision 으로 남긴다. 대화의 기억 지우기가 지울 사실이 든 제목을 바꿀 때 쓴다.
     *
     * @param title 새 제목
     * @param summary 새 요약. 빈 글이면 요약을 지운다
     */
    Memory revise(CurrentUser user, Memory memory, String title, String content, String summary, MemoryRetrieval retrieval) {
        return revise(user.id(), memory, title, content, summary, retrieval, null);
    }


    /**
     * 사용자 프로필로 옮긴 칸 조각을 기억에서 지우거나 그 기억을 보관한다. 부르는 쪽이 줄을 잠갔다(docs/features/memory/user-profile/design.md 의
     * 「확인과 고침, 지우기, 건너뛰기(PR2)」). 고치기 전 값을 남기는 버전의 바뀐 까닭은 {@code profile:moved} 다.
     */
    public Memory reviseForProfile(Long changedBy, Memory locked, String title, String content, String summary, MemoryRetrieval retrieval) {
        return revise(changedBy, locked, title, content, summary, retrieval, PROFILE_MOVED);
    }


    /**
     * 사람 없이 고친다. 합친 옛 문서의 {@code [[key]]} 를 고칠 때와 하루 정리의 코드 단계가 쓴다.
     *
     * @param changedBy 바꾼 사람. 시간 정리처럼 사람이 없으면 null 이다
     * @param reason 고치기 전 값을 남기는 버전의 바뀐 까닭. 없으면 null 이다
     */
    Memory revise(Long changedBy, Memory memory, String title, String content, String summary, MemoryRetrieval retrieval, String reason) {
        requirePlaceable(retrieval);
        if (!memory.readable()) {
            // 풀지 못한 줄은 제목도 모른다. 덮어쓰면 제목을 잃는다
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "an unreadable memory cannot be revised");
        }
        // revision 을 남기기 전에 암호화한다. key 를 풀지 못하면 여기서 거절돼 revision 도 본문도 바뀌지 않는다
        Optional<SealedMemoryText> sealed = texts.seal(memory.stored(), title, content, summary);
        saveRevision(memory, MemoryChangeType.UPDATED, changedBy, reason, clock.instant());
        // 개인 기억과 문서는 제안 중복 키를 쓰지 않는다. 남은 옛 값은 고칠 때 비운다
        memory.revise(title, content, summary, sealed.orElse(null), retrieval, null, clock.instant());
        return memories.save(memory);
    }


    /**
     * 지우기 전에 마지막 값을 버전으로 남긴다. 벡터는 항목 줄의 칸이라 줄과 함께 지워진다. 그 항목이 대신한 옛 항목은 다시 싣지 않고 부르는 쪽이 함께 지운다
     * ({@link MemoryMerges#eraseReplacedBy}).
     */
    void beforeDelete(CurrentUser user, Memory memory) {
        saveRevision(memory, MemoryChangeType.DELETED, user);
        vectorCache.evict(memory.id());
    }


    /**
     * 줄을 지우기 대기({@code FORGOTTEN})로 바꾼다. 지금 값을 그 시각의 버전으로 남기고 버전 번호를 올리며, 지금까지의 모든 버전에 지운 때를 적는다. 대화의 지우기,
     * 출처별 지우기, 합치기가 쓴다.
     *
     * @param reason 대기 버전의 바뀐 까닭. 합친 옛 문서면 {@code merged:<새 번호>} 이고 그 밖은 null 이다
     */
    void toPending(Long userId, Memory memory, Instant at, String reason) {
        saveRevision(memory, MemoryChangeType.FORGOTTEN, userId, reason, at);
        memory.changeStatus(MemoryStatus.FORGOTTEN, at);
        memories.saveAndFlush(memory);
        revisions.markErased(memory.id(), at);
    }


    /** 지우기 대기 줄을 다시 쓰는 중으로 돌리고, 그 시각에 적은 지운 때만 비운다. */
    void restorePending(Long userId, Memory memory, Instant at) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        saveRevision(memory, MemoryChangeType.UPDATED, userId, null, now);
        memory.changeStatus(MemoryStatus.ACCEPTED, now);
        memories.saveAndFlush(memory);
        revisions.unmarkErased(memory.id(), at);
    }


    /** 값 없는 마지막 버전을 남기고 줄을 지운다. 모든 버전의 값과 주제 이름을 지운다. 벡터는 줄의 칸이라 함께 지워진다. */
    void erase(Memory memory, Instant at, String reason) {
        Long id = memory.id();
        saveRevision(memory, MemoryChangeType.DELETED, null, reason, at);
        revisions.markErased(id, at);
        blankErased(id);
        revisions.clearDocumentKeys(id);
        vectorCache.evict(id);
        memories.deleteAllByIds(List.of(id));
    }


    /** 지운 때가 적힌 버전의 값과, 그 버전을 고친 기록의 "바뀐 점 한 줄" 을 함께 지운다. */
    void blankErased(Long memoryId) {
        revisions.blankErased(memoryId);
        captures.clearBlankedChangeNotes(memoryId);
    }


    /** {@link #blankErased} 와 같고, 지운 때가 {@code until} 이전인 버전만 지운다. */
    void blankErasedUntil(Long memoryId, Instant until) {
        revisions.blankErasedUntil(memoryId, until);
        captures.clearBlankedChangeNotes(memoryId);
    }


    /**
     * 지금 값을 그 까닭의 revision 으로 남기고 낸다. 대화의 기억 지우기가 지우기 대기, 되돌리기, 확정 때 쓴다.
     *
     * @param changedBy 바꾼 사람. 시간 정리처럼 사람이 없으면 null 이다
     * @param at 남길 시각. 지운 때 표시와 맞추려고 부르는 쪽이 정한다
     */
    MemoryRevision record(Long changedBy, Memory memory, MemoryChangeType changeType, Instant at) {
        return saveRevision(memory, changeType, changedBy, null, at);
    }


    private void saveRevision(Memory memory, MemoryChangeType changeType, CurrentUser user) {
        saveRevision(memory, changeType, user.id(), null, clock.instant());
    }


    /**
     * 지금 값을 revision 으로 남긴다. 지금 줄이 데이터 key 의 암호문이면 같은 AAD 라 그대로 옮긴다. 평문 줄이면 revision 은
     * 주인 데이터 key 로 암호화해 남긴다. 실행에 보낸 가린 글의 복사본({@link Memory#maskedView})은 받지 않는다. 고치기, 지우기, 보관이 모두 여기를 지나므로 가린
     * 글이 revision 이나 원문 자리에 쓰이지 않는다.
     *
     * @throws IllegalStateException 가린 글의 복사본일 때
     */
    private MemoryRevision saveRevision(Memory memory, MemoryChangeType changeType, Long changedBy, String reason, Instant at) {
        if (memory.heldView()) {
            throw new IllegalStateException("a masked memory view cannot be written");
        }
        MemoryRevision revision = MemoryRevision.of(memory, changeType, changedBy, reason, at);
        if (memory.dataKeyId() == null && memory.readable()) {
            texts.seal(revision.stored(), memory.title(), memory.content(), memory.storedSummary() == null ? null : memory.summary())
                .ifPresent(revision::seal);
        }
        return revisions.save(revision);
    }


    /**
     * 고친 기억의 기록에 설명을 적는다. 기억을 고친 뒤에 부른다.
     *
     * @param note 바뀐 점 한 줄. null 이거나 빈 글이면 적지 않는다
     */
    MemoryCapture noting(MemoryCapture capture, Memory revised, String note) {
        return note == null || note.isBlank() ? capture : capture.noting(texts.sealNote(revised, capture.baseRevision(), note));
    }


    /**
     * 기록마다의 설명이다. 설명이 없거나 풀지 못한 기록은 들지 않는다. 고치기 전 버전에 지운 때가 적혔으면 되돌릴 수 있는 동안에도 내지 않는다.
     *
     * @param byId 기록이 가리키는 기억. 지워져 없는 기억의 기록은 건너뛴다
     */
    Map<Long, String> changeNotesOf(List<MemoryCapture> captures, Map<Long, Memory> byId) {
        List<MemoryCapture> noted = captures.stream()
            .filter(row -> row.storedChangeNote() != null && byId.containsKey(row.memoryId()))
            .toList();
        if (noted.isEmpty()) {
            return Map.of();
        }
        Set<MemoryRevisionId> erased = revisions.findAllById(noted.stream().map(MemoryRevisionWriter::before).distinct().toList()).stream()
            .filter(row -> row.erasedAt() != null)
            .map(MemoryRevision::id)
            .collect(Collectors.toSet());
        Map<Long, String> notes = new HashMap<>();
        noted.stream()
            .filter(row -> !erased.contains(before(row)))
            .forEach(row -> texts.openNote(byId.get(row.memoryId()), row.baseRevision(), row.storedChangeNote())
                .ifPresent(note -> notes.put(row.id(), note)));
        return notes;
    }


    private static MemoryRevisionId before(MemoryCapture capture) {
        return new MemoryRevisionId(capture.memoryId(), capture.baseRevision());
    }


    static void requirePlaceable(MemoryRetrieval retrieval) {
        if (retrieval == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "retrieval is required");
        }
    }
}
