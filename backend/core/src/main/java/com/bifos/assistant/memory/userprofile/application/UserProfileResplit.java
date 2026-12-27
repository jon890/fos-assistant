package com.bifos.assistant.memory.userprofile.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRelease;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Seed;
import com.bifos.assistant.memory.userprofile.domain.UserProfileSeedBlock;
import com.bifos.assistant.memory.userprofile.domain.UserProfileSeedBlock.Item;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 다시 나누기의 묶음 고르기와 적기다. 규칙은 {@code docs/features/memory/user-profile/design.md} 의 「다시 나누기」 가 갖는다. {@link UserProfileSeeding} 이
 * 사용자 행을 잠근 트랜잭션 안에서만 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class UserProfileResplit {

    private final UserProfileService profiles;
    private final MemoryRepository memories;
    private final MemoryProfileHolds holds;
    private final MemoryHeldRelease heldRelease;


    /**
     * 다시 나눌 기억의 묶음이다. 가림이 낡았거나 풀지 못한 기억이다. 풀지 못한 가림과 {@code unsplit} 은 앞 칸을 몰라 다섯 칸을 모두 보고, 그 가운데 프로필에서 확인
     * 전이고 값이 있는 칸과 {@code resolved} 칸만 본다. 볼 칸이 없으면 모델 없이 가림을 지운다.
     */
    Optional<SeedBatch> batch(Long userId, Seed seed) {
        List<Memory> held = memories.findAllById(holds.heldIdsOf(userId)).stream()
            .filter(memory -> UserProfileSeeding.usable(memory, userId))
            .sorted(Comparator.comparing(Memory::id))
            .toList();
        Map<Long, MemoryProfileHold> found = holds.holdsOf(held);
        UserProfile profile = held.isEmpty() ? UserProfile.empty() : profiles.profileOf(userId);
        List<SeedBatch.Entry> entries = new ArrayList<>();
        int chars = 0;
        for (Memory memory : held) {
            MemoryProfileHold hold = found.get(memory.id());
            if (!UserProfileSeeding.needsResplit(Optional.ofNullable(hold), memory)) {
                continue;
            }
            List<String> base = MemoryProfileHolds.unreadable(hold) || hold.unsplit() ? UserProfileSeeding.ALL_FIELDS : List.copyOf(hold.heldFields());
            List<String> resolved = resolvedOf(hold);
            List<String> fields = base.stream().filter(field -> resolved.contains(field) || holdable(profile, field)).toList();
            if (fields.isEmpty()) {
                clearStale(userId, memory.id());
                continue;
            }
            SeedBatch.Entry entry = UserProfileSeeding.entryOf(memory, fields);
            chars += UserProfileSeeding.size(entry);
            if (!entries.isEmpty() && (entries.size() >= UserProfileSeeding.BATCH_MAX || chars > UserProfileSeeding.BATCH_CHARS)) {
                break;
            }
            entries.add(entry);
        }
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new SeedBatch(userId, true, entries, seed == null ? null : seed.cursor(), seed == null ? null : seed.recheckCursor()));
    }


    /**
     * 다시 나눈 가림을 적는다. 프로필 값은 바꾸지 않는다. 프로필에서 확인 전이고 값이 있는 칸만 가리고 그 칸의 {@code memoryIds} 에 이 기억을 더한다. 확인했거나 빈
     * 칸의 구절은 나머지 조각으로 둔다. 가린 칸이 없으면 가림을 지운다. 앞 가림의 {@code resolved} 칸은 칸 조각 지우기와 같은 규칙으로 바로 지운다.
     */
    void apply(Long userId, Memory memory, MemoryProfileHold before, List<Segment> segments, Item item) {
        List<String> resolved = resolvedOf(before);
        UserProfile profile = profiles.profileOf(userId);
        List<Segment> kept = UserProfileSeedBlock.merged(segments.stream()
            .map(segment -> segment.field() == null || resolved.contains(segment.field()) || holdable(profile, segment.field()) ? segment
                : new Segment(null, segment.text()))
            .toList());
        if (kept.stream().noneMatch(segment -> segment.field() != null)) {
            holds.clear(memory);
            return;
        }
        MemoryProfileHold next = UserProfileSeeding.heldSplit(memory, kept, item);
        holds.write(memory, next);
        UserProfile added = profile;
        for (String field : next.heldFields()) {
            if (!resolved.contains(field)) {
                UserProfileField key = UserProfileField.ofKey(field).orElseThrow();
                Slot slot = added.slot(key).orElseThrow();
                Set<Long> ids = new TreeSet<>(slot.memoryIds());
                ids.add(memory.id());
                added = added.with(key, new Slot(slot.value(), slot.state(), List.copyOf(ids), slot.sourceUpdatedAt()));
            }
        }
        if (!added.equals(profile)) {
            profiles.store(userId, added);
        }
        for (String field : resolved) {
            if (next.heldFields().contains(field)) {
                heldRelease.release(userId, List.of(memory.id()), field);
            }
        }
    }


    /** 다시 나누기가 가릴 수 있는 칸인가. 프로필에서 확인 전이고 값이 있는 칸이다. */
    private static boolean holdable(UserProfile profile, String field) {
        return UserProfileField.ofKey(field).flatMap(profile::slot)
            .filter(slot -> slot.state() == SlotState.PENDING && slot.value() != null)
            .isPresent();
    }


    /** 그 가림에서 지우기로 정한 칸이다. 풀지 못한 가림은 모른다. */
    static List<String> resolvedOf(MemoryProfileHold hold) {
        return MemoryProfileHolds.unreadable(hold) ? List.of() : hold.resolved();
    }


    /** 볼 칸이 없는 다시 나눌 기억의 가림을 모델 없이 지운다. 기억 줄을 잠근 뒤 가림을 다시 읽는다. */
    private void clearStale(Long userId, Long memoryId) {
        memories.findByIdForUpdate(memoryId).filter(locked -> UserProfileSeeding.usable(locked, userId)).ifPresent(locked -> {
            Optional<MemoryProfileHold> current = holds.holdOf(locked);
            if (UserProfileSeeding.needsResplit(current, locked) && resolvedOf(current.get()).isEmpty()) {
                holds.clear(locked);
                log.info("다시 나눌 칸이 없어 가림을 지웠다 memoryId={}", locked.id());
            }
        });
    }
}
