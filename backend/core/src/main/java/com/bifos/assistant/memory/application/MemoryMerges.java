package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 합치기에서 새 문서가 옛 문서를 대신하게 한다. 옛 문서는 대체 표시로 남기지 않고 지우기 대기({@code FORGOTTEN})로 두었다가 되돌리기 시간이 끝나면 지운다.
 * 계약은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「합치기(PR2)」 가 갖는다(ADR-20261204 / memory-topic-document).
 *
 * <p>옛 문서가 어느 합치기의 대기인지는 그 대기 버전의 바뀐 까닭 {@code merged:<새 번호>} 로 안다. 새 문서가 옛 문서의 key 를 넘겨받았으면 까닭 끝에
 * {@code :key} 를 붙여 되돌릴 때 돌려준다. 이 기능 전에 대체 칸({@code superseded_by_memory_id})으로 합친 옛 줄은 {@link #supersededChain} 이 찾는다.
 *
 * <p>대신할 수 있는 옛 문서는 요청자의 쓰는 중 주제 문서이고 그 실행이 받는 collection 에 있고 새 문서 자신이 아니다. 새 문서와 collection 이 달라도 된다
 * (영역을 넘는 합치기, {@code docs/features/memory/memory-topic-thread/design.md} 의 「영역을 넘는 합치기(PR2)」). 그 밖의 번호는 까닭을 가리지 않고 건너뛴다.
 * 볼 수 없는 문서와 없는 문서를 같은 응답으로 답한다.
 *
 * <p>옛 key 는 합친 옛 문서의 key 다. 그 사용자의 다른 주제 문서가 아직 그 key 를 쓰면(배포 전부터 겹친 key) 옛 key 로 다루지 않는다. 그 판정은 칸에 남기지 않고
 * 풀이, 확정, 목록 응답마다 그 시점의 문서로 다시 계산한다.
 *
 * <p>확정해 지운 옛 문서의 마지막 버전에는 까닭 {@code merged:<새 번호>:was:<옛 key 의 지문>} 을 남긴다. 되돌리기가 이전 본문을 복원할 때
 * {@link #followMergedKeys} 가 이 기록으로 지워진 문서의 연결을 지금 문서로 잇는다. 옛 key 의 원문은 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryMerges {
    /** 합친 옛 문서의 대기 버전에 적는 바뀐 까닭의 앞부분이다. */
    static final String REASON_PREFIX = "merged:";
    /** 새 문서가 그 옛 문서의 key 를 넘겨받았다는 까닭의 끝이다. */
    private static final String KEY_SUFFIX = ":key";
    /** 확정해 지운 옛 문서의 마지막 버전 까닭에서 옛 key 의 지문 앞에 붙는 글이다. */
    private static final String OLD_KEY_INFIX = ":was:";
    /** 되돌리기 시간이다. 대화의 지우기와 달리 그 뒤에 보낸 메시지로 끝나지 않는다(스펙 DECISION56). */
    static final Duration UNDO_WINDOW = Duration.ofHours(24);
    /** 시간 정리가 훑는 기록의 나이다. 더 오래된 기록은 앞선 정리가 이미 확정했다. */
    private static final Duration SCAN_WINDOW = UNDO_WINDOW.plusHours(1);

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryCaptureRepository captures;
    private final MemoryRevisionWriter revisionWriter;
    private final MemoryTexts texts;
    private final TransactionTemplate transactions;
    private final MemoryExecutionReads executionReads;
    private final Clock clock;


    /**
     * 그 줄을 새 문서가 대신할 수 있는가. 가림이 있는 기억은 대신하지 못한다(user-profile 설계 「합치기」). 예매와 딸린 기록의 묶음은 묶음만 대신한다. 일반 문서나
     * 기억이 대신하면 묶음으로 받던 보호를 잃는다(linked-change 설계 「묶음의 비교와 합치기」).
     *
     * @param newId 새 문서의 번호. 넣기 전이면 null 이다
     * @param newKey 새 문서의 key. 기억처럼 key 를 받지 않는 새 글이거나 새 글을 정하기 전이면 null 이고, 그때 묶음은 대신하지 못한다
     */
    public boolean replaceable(CurrentUser user, MemoryAccess access, Memory memory, Long newId, String newKey) {
        return memory.scope() == MemoryScope.USER
            && Objects.equals(memory.ownerUserId(), user.id())
            && (memory.entryType() == MemoryEntryType.MEMORY || memory.entryType() == MemoryEntryType.DOCUMENT)
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && memory.readable()
            && MemoryTopics.personal(memory)
            && (!MemoryTopics.linkedRecord(memory.documentKey()) || MemoryTopics.linkedRecord(newKey))
            && access.allows(memory)
            && !memory.id().equals(newId) && !executionReads.held(memory);
    }


    /**
     * 새 문서가 쓸 key 를 가진 옛 문서가 대신할 수 있는 번호 안에 있으면 그 key 를 비우고 번호를 번호 순으로 낸다. 옛 문서는 어느 collection 에 있어도 된다. 새 문서를 넣기
     * 전에 부른다. 같은 collection 이면 비우지 않을 때 key 의 유일 제약에 걸리고, 다른 collection 이면 {@code [[key]]} 가 옛 문서로 풀린다.
     */
    List<Long> releaseKey(CurrentUser user, MemoryAccess access, Collection<Long> ids, String key) {
        if (key == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> released = new ArrayList<>();
        for (Long id : memories.findUserDocumentIdsByKey(user.id(), key)) {
            if (!ids.contains(id)) {
                continue;
            }
            memories.findByIdForUpdate(id).filter(memory -> replaceable(user, access, memory, null, key)).ifPresent(memory -> {
                memory.assignTopicKey(null);
                memories.saveAndFlush(memory);
                released.add(memory.id());
            });
        }
        return released.stream().sorted().toList();
    }


    /** 그 key 를 넘겨받을 수 있는 대신할 옛 문서가 번호 안에 있는가. key 를 비우지 않고 본다. 새 문서의 key 를 정하기 전에 부른다. */
    boolean holdsKey(CurrentUser user, MemoryAccess access, Collection<Long> ids, String key) {
        if (key == null || ids.isEmpty()) {
            return false;
        }
        return memories.findUserDocumentIdsByKey(user.id(), key).stream()
            .filter(ids::contains)
            .map(memories::findByIdForUpdate)
            .flatMap(Optional::stream)
            .anyMatch(memory -> replaceable(user, access, memory, null, key));
    }


    /**
     * 옛 문서들을 지우기 대기로 바꾸고 그 출처 표시와 종류를 새 문서가 이어받게 한다. 새 문서를 넣은 같은 트랜잭션에서 부른다. 실제로 대기로 바꾼 번호를 번호 순으로 낸다.
     *
     * @param keyHolders {@link #releaseKey} 로 key 를 넘겨준 옛 문서. 없으면 빈 목록이다
     */
    List<Long> merge(CurrentUser user, MemoryAccess access, Memory created, Collection<Long> ids, Collection<Long> keyHolders) {
        Instant at = now();
        List<Long> merged = new ArrayList<>();
        List<Mark> inherited = new ArrayList<>();
        MemoryKinds kinds = created.kinds();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            Optional<Memory> found = memories.findByIdForUpdate(id)
                .filter(memory -> replaceable(user, access, memory, created.id(), created.documentKey()));
            if (found.isEmpty()) {
                continue;
            }
            Memory old = found.get();
            inherited.addAll(old.provenance().marks());
            kinds = kinds.with(old.kinds());
            String reason = REASON_PREFIX + created.id() + (keyHolders.contains(id) ? KEY_SUFFIX : "");
            revisionWriter.toPending(user.id(), old, at, reason);
            merged.add(id);
        }
        // 출처 표시가 없는 문서끼리 합쳐도 종류를 이어받는다. 새 문서에 준 종류가 옛 종류를 빼지 않는다
        if (!kinds.equals(created.kinds())) {
            memories.updateKinds(created.id(), kinds);
            created.kinds(kinds);
        }
        // 대기로 바꿀 때 버전 쿼리가 영속성 컨텍스트를 비워 created 가 떨어져 나간다. 이어받은 표시는 새로 읽은 줄에 한 번에 저장한다
        if (!inherited.isEmpty()) {
            memories.findById(created.id()).ifPresent(row -> {
                row.provenance(row.provenance().with(inherited));
                memories.saveAndFlush(row);
            });
        }
        return merged;
    }


    /** 그 기록이 이 기능의 합치기인가. 옛 문서를 대신한 {@code CREATED} 이고 제안을 받아들인 기록이 아니다. */
    public static boolean isMerge(MemoryCapture capture) {
        return capture.kind() == MemoryCaptureKind.CREATED && !capture.replacedMemoryIds().isEmpty()
            && capture.previousStatus() != MemoryStatus.PROPOSED;
    }


    /** 합치기 기록을 아직 되돌릴 수 있는가. 되돌리지 않았고 24시간 안이다. */
    public boolean undoable(MemoryCapture capture, Instant now) {
        return isMerge(capture) && !capture.undone() && capture.createdAt() != null && now.isBefore(capture.createdAt().plus(UNDO_WINDOW));
    }


    /** 합치기 기록을 아직 되돌릴 수 있고 합쳐 만든 문서도 그대로인가. 답 아래 되돌리기 단추가 쓴다. */
    boolean undoable(MemoryCapture capture, Memory created, Instant now) {
        return undoable(capture, now) && unchanged(capture, created);
    }


    /** 합쳐 만든 문서가 합칠 때 그대로인가. 고친 문서의 합치기를 되돌리면 고친 값이 사라진다. */
    private static boolean unchanged(MemoryCapture capture, Memory created) {
        return created.status() == MemoryStatus.ACCEPTED && (capture.baseRevision() == null || created.revision() == capture.baseRevision());
    }


    /**
     * 그 문서가 또 합쳐졌을 때, 마지막 합치기부터 차례로 되돌리면 이 합치기까지 되돌릴 수 있는가. 가운데 문서를 하나라도 고쳤으면 그 문서의 합치기에서 막히므로 거짓이다.
     * 고쳤는지는 {@link #keepEarlierMerge} 와 같은 기준으로 본다.
     */
    public boolean undoableAfterLater(MemoryCapture capture, Memory created) {
        Instant now = clock.instant();
        MemoryCapture current = capture;
        Memory document = created;
        Set<Long> seen = new HashSet<>();
        while (undoable(current, now) && seen.add(document.id())) {
            Optional<Long> newer = mergedInto(document);
            if (newer.isEmpty()) {
                return !document.id().equals(created.id()) && unchanged(current, document);
            }
            Long olderId = document.id();
            Optional<Memory> next = memories.findById(newer.get());
            Optional<MemoryCapture> later = captures.findByMemoryIdAndKindAndUndoneAtIsNull(newer.get(), MemoryCaptureKind.CREATED).stream()
                .filter(row -> isMerge(row) && row.replacedMemoryIds().contains(olderId))
                .findFirst();
            boolean edited = current.baseRevision() != null && document.revision() - 1 != current.baseRevision();
            if (edited || next.isEmpty() || later.isEmpty()) {
                return false;
            }
            document = next.get();
            current = later.get();
        }
        return false;
    }


    /**
     * 그 항목들 가운데 지금 되돌릴 수 있는 합치기로 만든 새 문서마다 그 합치기 기록과, 되돌리면 돌아올 옛 문서 수다. 하루 정리가 함께 옮긴 제안은 되돌려도 돌아오지 않아
     * 세지 않고, 돌아올 옛 문서가 없으면 내지 않는다. {@code GET /api/v1/memories} 의 {@code merge} 칸이 쓴다.
     */
    public Map<Long, UndoableMerge> undoableMergesOf(CurrentUser user, Collection<Memory> rows) {
        return undoableMergesOf(user, MemoryAccess.owner(), rows.stream().map(Memory::id).toList());
    }


    /** 번호로 찾는 {@link #undoableMergesOf(CurrentUser, Collection)} 다. 돌아올 옛 문서 가운데 그 실행이 받지 않는 것이 있으면 내지 않는다. */
    public Map<Long, UndoableMerge> undoableMergesOf(CurrentUser user, MemoryAccess access, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Instant now = clock.instant();
        Map<Long, MemoryCapture> latest = new HashMap<>();
        captures.findByMemoryIdInAndUserIdAndKindAndUndoneAtIsNull(ids, user.id(), MemoryCaptureKind.CREATED)
            .stream()
            .filter(capture -> undoable(capture, now))
            .forEach(capture -> latest.merge(capture.memoryId(), capture, (left, right) -> left.id() > right.id() ? left : right));
        Map<Long, UndoableMerge> found = new HashMap<>();
        latest.forEach((memoryId, capture) -> {
            List<Memory> olds = memories.findById(memoryId).filter(created -> unchanged(capture, created)).isPresent() ? pendingOf(capture) : List.of();
            if (!olds.isEmpty() && olds.stream().allMatch(access::allows)) {
                found.put(memoryId, new UndoableMerge(capture.id(), olds.size(), capture.createdAt().plus(UNDO_WINDOW)));
            }
        });
        return found;
    }


    /**
     * 그 사용자의 합치기 대기 문서의 key 를 지금 그 key 로 풀리는 문서마다 모아 낸다. 합친 문서를 고쳐 되돌릴 수 없어도 확정할 때까지 낸다. 풀이는
     * {@link #resolveOldKey} 와 같다. {@code GET /api/v1/memories} 의 {@code replacedKeys} 칸이 쓴다.
     */
    public Map<Long, List<String>> replacedKeysOf(CurrentUser user) {
        Map<Long, List<String>> found = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (Memory old : memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, user.id(), MemoryStatus.FORGOTTEN)) {
            String key = old.documentKey();
            if (key == null || seen.contains(key) || keyInUse(user.id(), key)) {
                continue;
            }
            liveTargetOf(old).ifPresent(target -> {
                seen.add(key);
                found.computeIfAbsent(target.id(), id -> new ArrayList<>()).add(key);
            });
        }
        found.values().forEach(keys -> keys.sort(null));
        return found;
    }


    /** 그 합치기가 대기로 둔 옛 문서 가운데 아직 그 합치기의 대기인 것이다. 되돌리면 이 문서들이 돌아온다. */
    public List<Memory> pendingOf(MemoryCapture capture) {
        return memories.findAllById(capture.replacedMemoryIds()).stream()
            .filter(old -> mergedInto(old).filter(capture.memoryId()::equals).isPresent())
            .toList();
    }


    /**
     * 합치기 기록을 되돌린다. 옛 문서를 다시 쓰는 중으로 돌리고 넘겨받은 key 를 돌려준 뒤 새 문서를 값 없는 버전으로 지운다. 부르는 쪽의 트랜잭션 안에서 돈다.
     *
     * @throws ApiException 되돌리기 시간이 지났거나 새 문서가 그 뒤 바뀌었으면 MEMORY_REVISION_CONFLICT
     */
    void undo(CurrentUser user, MemoryCapture capture) {
        if (!undoable(capture, clock.instant())) {
            throw conflict("the merge can no longer be undone");
        }
        Optional<Memory> found = memories.findByIdForUpdate(capture.memoryId());
        if (found.isEmpty()) {
            return;
        }
        Memory created = found.get();
        if (!Objects.equals(created.ownerUserId(), user.id()) || created.scope() != MemoryScope.USER) {
            throw new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such memory capture");
        }
        if (!unchanged(capture, created)) {
            throw conflict("the merged memory has changed after the merge");
        }
        String key = created.documentKey();
        Instant at = now();
        revisionWriter.erase(created, at, null);
        memories.flush();
        for (Long id : capture.replacedMemoryIds()) {
            Optional<Memory> old = memories.findByIdForUpdate(id).filter(row -> mergedInto(row).filter(created.id()::equals).isPresent());
            if (old.isEmpty()) {
                continue;
            }
            boolean keyHolder = reasonOf(old.get()).filter(reason -> reason.endsWith(KEY_SUFFIX)).isPresent();
            int mergedAt = old.get().revision() - 1;
            revisionWriter.restorePending(user.id(), old.get(), erasedAtOf(old.get()));
            keepEarlierMerge(id, mergedAt);
            if (keyHolder && key != null) {
                memories.assignDocumentKey(id, key);
            }
        }
        // 이 기능 전의 대체 칸으로 합친 기록이면 옛 줄을 다시 쓰이게 풀고 넘겨받았던 key 를 돌려준다
        if (key != null) {
            memories.restoreDocumentKey(created.id(), key);
        }
        memories.clearSupersededBy(created.id());
        log.info("memory merge undone userId={} memoryId={} replaced={}", user.id(), created.id(), capture.replacedMemoryIds());
    }


    /**
     * 되돌려 돌아온 문서가 그 자신도 합쳐 만든 문서면, 그 합치기를 이어서 되돌릴 수 있게 기준 버전을 지금 버전으로 옮긴다. 대기로 바꾸고 돌리는 동안 버전만 오르고 내용은
     * 그대로다.
     *
     * @param before 대기로 바꾸기 전의 버전. 합친 뒤 고친 문서면 기록의 기준 버전과 달라 옮기지 않는다
     */
    private void keepEarlierMerge(Long memoryId, int before) {
        int current = memories.findById(memoryId).orElseThrow().revision();
        captures.findByMemoryIdAndKindAndUndoneAtIsNull(memoryId, MemoryCaptureKind.CREATED).stream()
            .filter(capture -> isMerge(capture) && Objects.equals(capture.baseRevision(), before))
            .forEach(capture -> {
                capture.baseRevision(current);
                captures.save(capture);
            });
    }


    /** 그 줄이 합치기 대기면 그 합치기의 새 문서 번호를 낸다. */
    public Optional<Long> mergedInto(Memory memory) {
        if (memory.status() != MemoryStatus.FORGOTTEN) {
            return Optional.empty();
        }
        return pendingRevisionOf(memory).flatMap(MemoryMerges::targetIdOf);
    }


    /** 버전의 바뀐 까닭 {@code merged:<새 번호>[:...]} 에서 새 문서의 번호를 낸다. 합치기의 까닭이 아니면 비어 있다. */
    private static Optional<Long> targetIdOf(MemoryRevision revision) {
        return Optional.ofNullable(revision.reason())
            .filter(reason -> reason.startsWith(REASON_PREFIX))
            .map(reason -> Long.valueOf(reason.split(":")[1]));
    }


    /**
     * 그 문서가 합쳐 대신한 옛 문서의 대기를 모두 확정한다. 합친 문서를 지우거나 대화에서 지울 때 옛 내용이 되살아나거나 남지 않게 한다. A 를 B 로, B 를 C 로 합쳤으면
     * C 의 옛 문서는 B 와 A 다. 중간 문서가 먼저 확정돼 줄이 없어도 그 앞의 옛 문서까지 따라간다.
     */
    void settleOf(Long newId) {
        Set<Long> seen = new HashSet<>(Set.of(newId));
        Deque<Long> next = new ArrayDeque<>(List.of(newId));
        while (!next.isEmpty()) {
            Long newer = next.poll();
            for (MemoryCapture capture : captures.findByMemoryIdAndKindAndUndoneAtIsNull(newer, MemoryCaptureKind.CREATED)) {
                if (!isMerge(capture)) {
                    continue;
                }
                erasePending(capture);
                capture.replacedMemoryIds().stream()
                    .filter(id -> settledInto(id).filter(newer::equals).isPresent() && seen.add(id))
                    .forEach(next::add);
            }
        }
    }


    /** 그 문서가 대신한 옛 줄을 모두 지운다. 이 기능의 합치기 대기와 이 기능 전의 대체 줄 모두다. 화면에서 합친 문서를 지울 때 부른다. 부르는 쪽의 트랜잭션 안에서 돈다. */
    void eraseReplacedBy(Memory memory) {
        settleOf(memory.id());
        Instant at = now();
        for (Long older : supersededChain(memory.id())) {
            memories.findByIdForUpdate(older).ifPresent(row -> revisionWriter.erase(row, at, null));
        }
    }


    /** 되돌리기 시간이 끝난 합치기를 모두 확정한다. 한 시간마다 도는 지우기 확정이 부른다. */
    int settleExpired() {
        Instant now = clock.instant();
        Set<Long> settled = new LinkedHashSet<>();
        captures.findByKindInAndUndoneAtIsNullAndCreatedAtAfter(Set.of(MemoryCaptureKind.CREATED), now.minus(SCAN_WINDOW)).stream()
            .filter(MemoryMerges::isMerge)
            .filter(capture -> !undoable(capture, now))
            .forEach(capture -> {
                settled.add(capture.memoryId());
                settleQuietly(capture);
            });
        return settled.size();
    }


    /**
     * 합치기 대기인 옛 줄 하나를 지운다. 옛 key 가 남아 있으면 같은 사용자의 다른 주제 문서 본문의 {@code [[옛 key]]} 를 새 문서의 key 로 고친다. 이 줄에 합쳐
     * 대기 중인 더 옛 줄(A 를 B 로, B 를 C 로 합쳤을 때 B 를 지우면 A)의 key 도 C 로 고친다. 부르는 쪽의 트랜잭션 안에서 돈다.
     */
    void eraseMerged(Memory old) {
        Optional<String> newKey = relinkTargetOf(old).map(Memory::documentKey);
        List<String> oldKeys = new ArrayList<>();
        Optional.ofNullable(old.documentKey()).ifPresent(oldKeys::add);
        // 이 줄로 이어지는 아직 대기 중인 더 옛 줄들의 key 도 여러 단계를 거슬러 함께 넘긴다. 이 줄이 먼저 지워지면 그 줄들의 확정이 이어 갈 새 문서를 찾지 못한다
        Set<Long> seen = new HashSet<>(Set.of(old.id()));
        Deque<Long> next = new ArrayDeque<>(List.of(old.id()));
        while (!next.isEmpty()) {
            Long newer = next.poll();
            for (MemoryCapture capture : captures.findByMemoryIdAndKindAndUndoneAtIsNull(newer, MemoryCaptureKind.CREATED)) {
                if (!isMerge(capture)) {
                    continue;
                }
                memories.findAllById(capture.replacedMemoryIds()).stream()
                    .filter(row -> mergedInto(row).filter(newer::equals).isPresent() && seen.add(row.id()))
                    .forEach(row -> {
                        Optional.ofNullable(row.documentKey()).ifPresent(oldKeys::add);
                        next.add(row.id());
                    });
            }
        }
        revisionWriter.erase(old, now(), settledReasonOf(old));
        if (newKey.isEmpty()) {
            return;
        }
        // 다른 주제 문서가 아직 쓰는 key 는 옛 key 가 아니다. 그 연결은 남은 문서로 풀리고, 서버가 뜻을 짐작해 바꾸지 않는다
        oldKeys.stream().distinct().filter(key -> !key.equals(newKey.get()) && !keyInUse(old.ownerUserId(), key))
            .forEach(key -> relink(old.ownerUserId(), "[[" + key + "]]", "[[" + newKey.get() + "]]"));
    }


    /**
     * 그 key 의 옛 문서가 되돌릴 수 있는 합치기 대기면 합친 문서를 낸다. 그 key 를 쓰는 주제 문서가 있으면 비어 있다. 그 문서가 먼저 풀린다. {@code [[key]]} 풀이가 쓰는 중
     * 문서를 찾지 못했을 때 부른다.
     */
    public Optional<Memory> resolveOldKey(Long userId, String key) {
        if (keyInUse(userId, key)) {
            return Optional.empty();
        }
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, userId, key).stream()
            .filter(row -> mergedInto(row).isPresent())
            .map(this::liveTargetOf)
            .flatMap(Optional::stream)
            .findFirst();
    }


    /**
     * 대기 줄이 합쳐 들어간 문서를 지금 쓰는 중인 문서까지 따라간다. A 를 B 로, B 를 다른 key 의 C 로 합쳤으면 key 가 남은 B 에서 멈추지 않고 C 를 낸다.
     * 확정 때 본문을 고치는 {@link #relinkTargetOf} 는 B 의 key 로 옮겨 B 의 확정이 다시 옮기게 두지만, 풀이는 지금 읽을 문서가 필요하다.
     */
    public Optional<Memory> liveTargetOf(Memory pending) {
        Set<Long> seen = new HashSet<>(Set.of(pending.id()));
        Optional<Memory> target = mergedInto(pending).flatMap(memories::findById);
        while (target.isPresent() && !MemoryTopics.personal(target.get()) && mergedInto(target.get()).isPresent() && seen.add(target.get().id())) {
            target = mergedInto(target.get()).flatMap(memories::findById);
        }
        return target.filter(MemoryTopics::personal);
    }


    /** 그 사용자의 다른 collection 에 그 key 를 가진 지우기 대기 주제 문서가 있는가. 되돌렸을 때 두 문서가 같은 key 를 갖지 않게 한다. */
    boolean heldElsewhere(Long userId, String collection, String key) {
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyAndCollectionNotOrderByIdAsc(MemoryScope.USER, userId, key, collection).stream()
            .anyMatch(row -> mergedInto(row).isPresent() || row.status() == MemoryStatus.FORGOTTEN && MemoryTopics.topicEntry(row.entryType(), row.collection()));
    }


    /** 그 사용자의 주제 문서 가운데 그 key 를 지금 쓰는 것이 있는가. 보관한 문서도 {@code [[key]]} 로 풀리므로 쓰는 것으로 본다. */
    private boolean keyInUse(Long userId, String key) {
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, userId, key).stream()
            .anyMatch(MemoryTopics::personal);
    }


    /** 대기 줄의 링크를 옮길 문서다. */
    private Optional<Memory> relinkTargetOf(Memory pending) {
        return mergedInto(pending).flatMap(this::keyedDocumentFrom);
    }


    /**
     * 그 번호의 문서에서 시작해 key 를 가진 문서까지 합치기를 따라간다. 문서가 key 를 다음 합치기에 넘겨 비었으면 그 합치기의 새 문서로, 이미 확정돼 지워졌으면 마지막
     * 버전에 남긴 새 문서로 간다. key 가 남은 대기 문서에서는 멈춘다. 그 합치기를 되돌리면 그 문서가 key 와 함께 돌아온다.
     */
    private Optional<Memory> keyedDocumentFrom(Long memoryId) {
        Set<Long> seen = new HashSet<>();
        Optional<Long> next = Optional.of(memoryId);
        while (next.isPresent() && seen.add(next.get())) {
            Optional<Memory> row = memories.findById(next.get());
            if (row.isPresent() && row.get().documentKey() != null) {
                return row;
            }
            next = row.isPresent() ? mergedInto(row.get()) : settledInto(next.get());
        }
        return Optional.empty();
    }


    /** 확정해 지운 옛 문서가 합쳐 들어간 새 문서의 번호다. 합치기로 지운 문서가 아니면 비어 있다. */
    private Optional<Long> settledInto(Long erasedId) {
        List<MemoryRevision> history = revisions.findByIdMemoryIdOrderByIdRevisionAsc(erasedId);
        return history.isEmpty()
            ? Optional.empty()
            : Optional.of(history.getLast()).filter(last -> last.changeType() == MemoryChangeType.DELETED).flatMap(MemoryMerges::targetIdOf);
    }


    /**
     * 확정해 지우는 옛 문서의 마지막 버전에 적을 까닭이다. 옛 key 를 다른 주제 문서가 아직 쓰면 옛 key 로 다루지 않으므로 지문을 빼고 새 문서의 번호만 적는다. 합치기 대기가
     * 아니면 null 이다.
     */
    private String settledReasonOf(Memory old) {
        String fingerprint = Optional.ofNullable(old.documentKey())
            .filter(key -> !keyInUse(old.ownerUserId(), key))
            .flatMap(key -> texts.mergedKeyFingerprint(old.ownerUserId(), key))
            .map(OLD_KEY_INFIX::concat)
            .orElse("");
        return mergedInto(old).map(newId -> REASON_PREFIX + newId + fingerprint).orElse(null);
    }


    /**
     * 되돌리기가 복원할 본문의 {@code [[key]]} 가운데 합쳐 지워진 문서를 가리키는 것을 지금 문서의 key 로 바꿔 낸다. 지금 풀리는 key 와 이을 문서를 찾지 못한 key 는 그대로
     * 둔다. 버전 기록의 본문은 고치지 않는다.
     *
     * @param retiredAt 그 본문이 쓰이지 않게 된 때. 이보다 앞서 확정된 합치기는 따라가지 않는다. 확정할 때 쓰던 본문의 연결은 {@link #relink} 가 이미 고쳤으므로, 그
     * 뒤에도 남은 옛 key 는 같은 key 를 다시 쓴 다른 문서를 가리킨다
     */
    String followMergedKeys(Long userId, String content, Instant retiredAt) {
        return KnowledgeDocuments.LINK.matcher(content).replaceAll(link -> Matcher.quoteReplacement(
            settledKeyOf(userId, link.group(1), retiredAt).map(key -> "[[" + key + "]]").orElse(link.group())));
    }


    /**
     * 그 옛 key 의 문서가 그 시각 뒤에 합쳐 지워졌으면 이어지는 문서의 key 를 낸다. 같은 key 의 문서가 여러 번 합쳐 지워졌으면 그 시각 바로 다음 것이 본문이 가리키던
     * 문서다. 그 key 를 쓰는 문서나 되돌릴 수 있는 합치기 대기가 있으면 비어 있다.
     */
    private Optional<String> settledKeyOf(Long userId, String oldKey, Instant retiredAt) {
        boolean resolvable = memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, userId, oldKey).stream()
            .anyMatch(row -> MemoryTopics.personal(row) || mergedInto(row).isPresent());
        if (resolvable) {
            return Optional.empty();
        }
        return texts.mergedKeyFingerprint(userId, oldKey)
            .flatMap(fingerprint -> revisions.findFirstByOwnerUserIdAndChangeTypeAndReasonEndingWithAndChangedAtAfterOrderByChangedAtAscIdMemoryIdAsc(
                userId, MemoryChangeType.DELETED, OLD_KEY_INFIX + fingerprint, retiredAt))
            .flatMap(MemoryMerges::targetIdOf)
            .flatMap(this::keyedDocumentFrom)
            .map(Memory::documentKey);
    }


    /** 이 기억이 대체 칸으로 대신한 옛 줄을 여러 단계로 따라가 모두 낸다. 여러 번 합쳐 A 를 B 가, B 를 C 가 대신했으면 C 의 옛 줄은 B 와 A 다. */
    List<Long> supersededChain(Long memoryId) {
        List<Long> found = new ArrayList<>();
        Set<Long> seen = new HashSet<>(Set.of(memoryId));
        Deque<Long> next = new ArrayDeque<>(List.of(memoryId));
        while (!next.isEmpty()) {
            for (Long older : memories.findIdsSupersededByMemory(next.poll())) {
                if (seen.add(older)) {
                    found.add(older);
                    next.add(older);
                }
            }
        }
        return found;
    }


    /** 번호들 가운데 요청자의 그 collection 들에 남은 제안(개인 범위의 {@code PROPOSED} 줄) 번호를 번호 순으로 낸다. 하루 정리 트리만 제안을 {@code replaces} 로 받는다. */
    public List<Long> proposalsAmong(CurrentUser user, Set<String> collections, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return memories.findAllById(ids).stream()
            .filter(memory -> MemoryTopics.proposal(memory, user.id(), collections))
            .map(Memory::id)
            .sorted()
            .toList();
    }


    /** 그 제안들을 만든 기록이다. 하루 정리가 제안을 옮길 때 그 제안의 출처(바깥 글, 사람이 묻지 않은 실행)를 이어받으려고 읽는다. 기록이 없는 제안은 빠진다. */
    public List<MemoryCapture> proposalCapturesOf(Collection<Long> proposalIds) {
        return proposalIds.stream()
            .flatMap(id -> captures.findFirstByMemoryIdAndKindOrderByIdDesc(id, MemoryCaptureKind.PROPOSED).stream())
            .toList();
    }


    /** 번호들 가운데 요청자가 지금 읽을 수 있고 풀리는 기억의 지금 제목을 번호 순으로 낸다. 대화의 「합쳤어요」 줄이 쓴다. */
    public Map<Long, String> titlesOf(CurrentUser user, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return memories.findAllById(ids).stream()
            .filter(memory -> memory.isReadableBy(user.id()) && memory.readable())
            .collect(Collectors.toMap(Memory::id, Memory::title, (left, right) -> left, TreeMap::new));
    }


    private void settleQuietly(MemoryCapture capture) {
        try {
            transactions.executeWithoutResult(status -> erasePending(capture));
        } catch (RuntimeException ex) {
            log.warn("memory merge settle failed memoryId={} kind={}", capture.memoryId(), ex.getClass().getSimpleName());
        }
    }


    /** 그 합치기 기록이 대기로 둔 옛 줄 가운데 아직 그 합치기의 대기인 것을 지운다. 다시 불러도 결과가 같다. */
    private void erasePending(MemoryCapture capture) {
        for (Long id : capture.replacedMemoryIds()) {
            memories.findByIdForUpdate(id)
                .filter(row -> mergedInto(row).filter(capture.memoryId()::equals).isPresent())
                .ifPresent(this::eraseMerged);
        }
    }


    /** 그 사용자의 쓰는 중 개인 주제 문서 본문에서 옛 연결을 새 연결로 고친다. 버전을 남기고 출처 표시는 그대로 둔다. */
    /** 쓰는 중 문서와, 되돌리면 돌아올 합치기 대기 문서의 링크를 고친다. 대기 문서는 합치기 까닭과 대기로 바꾼 때의 지운 표시를 새 버전에도 둔다. */
    private void relink(Long userId, String from, String to) {
        for (Long id : memories.findIdsByOwnerAndScope(userId, MemoryScope.USER)) {
            Optional<Memory> found = memories.findByIdForUpdate(id).filter(row -> row.readable() && row.content().contains(from));
            if (found.isEmpty()) {
                continue;
            }
            Memory row = found.get();
            // 합치기 대기 줄은 합칠 때 개인 주제 문서였던 것만 된다
            Optional<String> merge = reasonOf(row).filter(reason -> row.status() == MemoryStatus.FORGOTTEN);
            if (!MemoryTopics.personal(row) && merge.isEmpty()) {
                continue;
            }
            Instant pendingAt = merge.isPresent() ? erasedAtOf(row) : null;
            revisionWriter.revise(null, row, row.title(), row.content().replace(from, to), row.summary(), row.retrieval(), merge.orElse(null));
            if (pendingAt != null) {
                revisions.markErased(id, pendingAt);
            }
        }
    }


    private Optional<String> reasonOf(Memory memory) {
        return pendingRevisionOf(memory)
            .map(MemoryRevision::reason)
            .filter(reason -> reason != null && reason.startsWith(REASON_PREFIX));
    }


    /** 줄의 바로 앞 버전이다. 대기 줄이면 대기로 바꾸거나 대기 중에 링크를 고치며 남긴 버전이다. */
    private Optional<MemoryRevision> pendingRevisionOf(Memory memory) {
        return revisions.findById(new MemoryRevisionId(memory.id(), memory.revision() - 1));
    }


    /** 대기로 바꾼 때다. 대기로 바꾸며 남긴 버전에 적은 지운 때이고, 없으면 그 버전의 시각이다. 대기 중 링크를 고친 버전에도 같은 지운 때를 적는다. */
    private Instant erasedAtOf(Memory pending) {
        return revisions.findById(new MemoryRevisionId(pending.id(), pending.revision() - 1))
            .map(revision -> revision.erasedAt() != null ? revision.erasedAt() : revision.changedAt())
            .orElse(pending.updatedAt());
    }


    /** 버전 기록의 시각 칸(DATETIME(6))과 같은 정밀도다. 지운 때 표시를 시각으로 다시 찾으므로 저장 전후 값이 같아야 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }


    private static ApiException conflict(String message) {
        return new ApiException(ErrorCode.MEMORY_REVISION_CONFLICT, message);
    }
}
