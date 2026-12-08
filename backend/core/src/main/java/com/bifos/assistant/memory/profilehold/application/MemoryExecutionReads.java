package com.bifos.assistant.memory.profilehold.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 실행으로 가는 기억 읽기가 지나는 한 곳이다. 가림을 보고 칸 조각을 뺀 글로 바꾸거나 기억 전체를 뺀다. 규칙은
 * {@code docs/features/memory/user-profile/design.md} 의 「가린 글로 읽기(PR2)」 가 갖는다.
 *
 * <p>가림이 없으면 원문 그대로다. 가림이 유효하면(revision 같음, 나눔, 풀림) 나머지 조각을 이은 본문과 가림의 제목, 요약을 가진 읽기 전용 복사본
 * ({@link Memory#maskedView})이다. 나머지가 비었거나({@code whole}) 가림이 낡았거나 나누지 못했거나 풀지 못했으면 뺀다. 받은 엔티티는 바꾸지 않는다.
 * 가림은 번호 목록으로 한 번에 읽는다.
 */
@Service
@RequiredArgsConstructor
public class MemoryExecutionReads {

    private final MemoryProfileHolds holds;


    /**
     * 실행에 보낼 기억이다. 차례는 그대로다.
     *
     * @param dropHeld 참이면 가림이 있는 기억을 통째로 뺀다. 하루 정리 실행이 쓴다. 정리가 가린 기억을 합치거나 고쳐 가림이 엉키지 않게 한다
     */
    public List<Memory> forExecution(List<Memory> memories, boolean dropHeld) {
        Map<Long, MemoryProfileHold> found = holds.holdsOf(memories);
        if (found.isEmpty()) {
            return memories;
        }
        List<Memory> result = new ArrayList<>(memories.size());
        for (Memory memory : memories) {
            MemoryProfileHold hold = found.get(memory.id());
            if (hold == null) {
                result.add(memory);
            } else if (!dropHeld) {
                view(memory, hold).ifPresent(result::add);
            }
        }
        return result;
    }


    /** 가림이 있는 기억을 통째로 뺀다. 하루 정리와 정비 작업의 후보가 쓴다. */
    public List<Memory> withoutHeld(List<Memory> memories) {
        return forExecution(memories, true);
    }


    /** 가림이 있는 기억인가. 낡았거나 풀지 못한 가림도 가림이다. */
    public boolean held(Memory memory) {
        return holds.holdOf(memory).isPresent();
    }


    /** 그 기억들의 가림이다. 가림이 없는 기억은 맵에 없다. 기억 화면 목록이 옮기는 중 표시를 고르는 데 쓴다. */
    public Map<Long, MemoryProfileHold> holdsOf(List<Memory> memories) {
        return holds.holdsOf(memories);
    }


    /** 그 가림 때문에 기억 전체가 실행에서 빠지는가. 기억 화면의 「늘 아는 것」 이 이 판정으로 그 기억을 뺀다. */
    public static boolean dropped(Memory memory, MemoryProfileHold hold) {
        return view(memory, hold).isEmpty();
    }


    /** 유효한 가림이면 가린 글의 복사본이다. 아니면 비어 있어 기억 전체를 뺀다. */
    static Optional<Memory> view(Memory memory, MemoryProfileHold hold) {
        if (MemoryProfileHolds.unreadable(hold) || hold.whole() || hold.stale(memory.revision()) || hold.title() == null) {
            return Optional.empty();
        }
        return Optional.of(memory.maskedView(hold.title(), hold.visibleText(), hold.summary()));
    }
}
