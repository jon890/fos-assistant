package com.bifos.assistant.memory.profilehold.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.domain.MemoryHeldEditRefused;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비서가 가림이 있는 기억을 고치면 가려 둔 칸 구절을 새 본문 뒤에 다시 붙이고 가림을 다시 적는다. 규칙은
 * {@code docs/features/memory/user-profile/design.md} 의 「가린 글로 읽기(PR2)」 와 설계 DECISION15 가 갖는다.
 *
 * <p>{@code memory_remember} 의 번호 고침, {@code knowledge_write} 의 고침, {@code memory_forget} 의 일부 지우기가 부른다. 부르는 쪽이 기억 줄을
 * 잠갔고, 이 클래스가 잠근 뒤에 가림을 읽는다. 잠그기 전에 읽은 가림으로 쓰면 그 사이 확인으로 지운 구절을 되살린다. 모델을 다시 부르지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryHeldRevisions {

    /** {@code memory_remember} 와 {@code memory_forget} 의 본문 상한이다. */
    public static final int MEMORY_CONTENT_MAX = 2000;
    /** {@code knowledge_write} 의 본문 상한이다. */
    public static final int KNOWLEDGE_CONTENT_MAX = 12000;
    /** 새 본문과 붙인 구절 사이, 구절과 구절 사이에 두는 글이다. */
    private static final String SEPARATOR = "\n";

    private final MemoryProfileHolds holds;


    /**
     * 잠근 기억을 비서가 낸 본문으로 고친다. 가림이 없으면 그 본문을 그대로 {@code write} 에 넘긴다. 가림이 유효하면 본문 뒤에 줄을 바꿔 가린 칸 구절을 원래
     * 차례대로 붙여 넘기고, 고친 뒤 새 revision 으로 가림을 다시 적는다. 새 본문이 나머지 조각, 붙인 구절이 칸 조각이다.
     *
     * @param locked 부르는 쪽이 잠근 기억. {@code write} 가 이 엔티티를 고친다
     * @param content 비서가 낸 새 본문
     * @param title 가림의 제목이 될 값. 비서가 낸 제목이다. null 이면 지금 가림의 제목을 둔다
     * @param summary 가림의 요약이 될 값. null 이면 지금 가림의 요약을 둔다
     * @param contentMax 그 도구의 본문 상한. 붙인 뒤의 길이를 이 값으로 본다
     * @param write 저장할 본문으로 기억을 고친다
     * @return 칸 구절을 다시 붙였으면 참
     * @throws MemoryHeldEditRefused 가림이 낡았거나 나누지 못했거나 붙이면 상한을 넘을 때. 고치지 않는다
     * @throws ApiException 가림을 풀지 못해 붙일 구절을 모를 때 {@code MEMORY_ENCRYPTION_UNAVAILABLE}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean revise(Memory locked, String content, String title, String summary, int contentMax, Consumer<String> write) {
        Optional<MemoryProfileHold> found = holds.holdOf(locked);
        if (found.isEmpty()) {
            write.accept(content);
            return false;
        }
        MemoryProfileHold hold = found.get();
        if (MemoryProfileHolds.unreadable(hold)) {
            log.warn("가림을 풀지 못해 비서 고침을 거절한다 memoryId={}", locked.id());
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the profile hold cannot be opened now");
        }
        if (hold.stale(locked.revision())) {
            throw MemoryHeldEditRefused.stale();
        }
        if (hold.unsplit()) {
            throw MemoryHeldEditRefused.unsplit();
        }
        List<Segment> attached = attachments(hold);
        if (attached.isEmpty()) {
            // 가린 구절이 없는 가림은 지킬 것이 없다. 가림을 지우고 그대로 고친다
            holds.clear(locked);
            write.accept(content);
            return false;
        }
        int attachedLength = attached.stream().mapToInt(segment -> length(segment.text())).sum();
        if (length(content) + attachedLength > contentMax) {
            throw MemoryHeldEditRefused.tooLong(contentMax - attachedLength);
        }
        List<Segment> segments = new ArrayList<>();
        segments.add(new Segment(null, content));
        segments.addAll(attached);
        write.accept(String.join("", segments.stream().map(Segment::text).toList()));
        holds.write(locked, new MemoryProfileHold(locked.revision(), segments, title == null ? hold.title() : title, summary == null ? hold.summary() : summary,
            hold.resolved(), false));
        log.info("비서 고침에 칸 구절을 다시 붙였다 memoryId={} fields={}", locked.id(), hold.heldFields());
        return true;
    }


    /** 다시 붙일 칸 조각이다. 원래 차례대로 앞뒤 공백을 걷고 앞에 줄바꿈을 둔다. 빈 구절은 뺀다. */
    static List<Segment> attachments(MemoryProfileHold hold) {
        return hold.heldSegments().stream()
            .filter(segment -> !segment.text().isBlank())
            .map(segment -> new Segment(segment.field(), SEPARATOR + segment.text().strip()))
            .toList();
    }


    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }
}
