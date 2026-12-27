package com.bifos.assistant.memory.profilehold.application;

import com.bifos.assistant.memory.application.MemoryRevisionWriter;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자가 확인 전 프로필 칸을 확인하거나 고치거나 지우면 그 칸 조각을 기억에서 지운다. 규칙은 {@code docs/features/memory/user-profile/design.md} 의
 * 「확인과 고침, 지우기, 건너뛰기(PR2)」 의 「칸 조각 지우기」 가 갖는다.
 *
 * <p>부르는 쪽이 프로필 줄을 먼저 잠그고, 이 클래스가 기억 줄을 번호 순으로 잠근 뒤 가림을 다시 읽는다. 잠그기 전에 읽은 가림으로 쓰지 않는다. 부르는 쪽의
 * 트랜잭션 안에서만 돈다. 기억 고침이 실패하면 프로필도 바뀌지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryHeldRelease {

    private final MemoryRepository memories;
    private final MemoryProfileHolds holds;
    private final MemoryRevisionWriter revisionWriter;


    /**
     * 그 기억들에서 그 칸 조각을 지운다. 번호 순으로 잠근다.
     *
     * @param changedBy 바꾼 사용자
     * @param memoryIds 그 칸 조각이 있다고 적힌 기억 번호
     * @param field 칸 키
     * @throws ApiException 풀지 못한 가림이나 봉인 실패. 프로필 쓰기도 함께 물러난다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Long changedBy, List<Long> memoryIds, String field) {
        for (Long id : memoryIds.stream().distinct().sorted().toList()) {
            memories.findByIdForUpdate(id).ifPresent(locked -> releaseOne(changedBy, locked, field));
        }
    }


    private void releaseOne(Long changedBy, Memory locked, String field) {
        if (locked.status() != MemoryStatus.ACCEPTED) {
            return;
        }
        Optional<MemoryProfileHold> found = holds.holdOf(locked);
        if (found.isEmpty()) {
            return;
        }
        MemoryProfileHold hold = found.get();
        if (MemoryProfileHolds.unreadable(hold)) {
            log.warn("가림을 풀지 못해 칸 조각을 지우지 못한다 memoryId={}", locked.id());
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the profile hold cannot be opened now");
        }
        if (hold.unsplit()) {
            // 나누지 못한 동안 정한 칸이다. 사용자가 고쳐 다시 나누면 그 칸을 가리지 않고 구절을 지운다
            holds.write(locked, hold.withResolved(field));
            return;
        }
        if (!hold.heldFields().contains(field)) {
            // 이미 지웠거나 다시 나누기에서 빠진 칸이다
            return;
        }
        if (hold.stale(locked.revision())) {
            // 다시 나누기가 적용한다
            holds.write(locked, hold.withResolved(field));
            return;
        }
        List<Segment> kept = trimmed(hold.segments().stream().filter(segment -> !field.equals(segment.field())).toList());
        String content = kept.stream().map(Segment::text).collect(Collectors.joining());
        if (!MemoryProfileHold.meaningful(content)) {
            holds.clear(locked);
            if (locked.retrieval() != MemoryRetrieval.ARCHIVE) {
                revisionWriter.reviseForProfile(changedBy, locked, locked.title(), locked.content(), locked.summary(), MemoryRetrieval.ARCHIVE);
            }
            log.info("칸 조각뿐인 기억을 보관했다 memoryId={} field={}", locked.id(), field);
            return;
        }
        boolean othersHeld = kept.stream().anyMatch(segment -> segment.field() != null);
        String title = othersHeld ? locked.title() : hold.title();
        String summary = othersHeld ? locked.summary() : hold.summary() == null ? "" : hold.summary();
        Memory revised = revisionWriter.reviseForProfile(changedBy, locked, title, content, summary, locked.retrieval());
        if (othersHeld) {
            holds.write(revised, new MemoryProfileHold(revised.revision(), kept, hold.title(), hold.summary(),
                hold.resolved().stream().filter(key -> !key.equals(field)).toList(), false));
        } else {
            holds.clear(revised);
        }
        log.info("기억에서 칸 조각을 지웠다 memoryId={} field={} othersHeld={}", locked.id(), field, othersHeld);
    }


    /** 남은 조각의 앞뒤 공백을 걷는다. 조각을 이은 글이 본문과 같게 첫 조각의 앞과 끝 조각의 뒤만 다룬다. */
    static List<Segment> trimmed(List<Segment> segments) {
        List<Segment> result = new ArrayList<>(segments);
        while (!result.isEmpty() && result.getFirst().text().isBlank()) {
            result.removeFirst();
        }
        while (!result.isEmpty() && result.getLast().text().isBlank()) {
            result.removeLast();
        }
        if (result.isEmpty()) {
            return result;
        }
        Segment first = result.getFirst();
        result.set(0, new Segment(first.field(), first.text().stripLeading()));
        Segment last = result.getLast();
        result.set(result.size() - 1, new Segment(last.field(), last.text().stripTrailing()));
        return List.copyOf(result);
    }
}
