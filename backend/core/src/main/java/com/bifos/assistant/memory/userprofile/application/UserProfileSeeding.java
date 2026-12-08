package com.bifos.assistant.memory.userprofile.application;

import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRelease;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Retry;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Seed;
import com.bifos.assistant.memory.userprofile.domain.UserProfileSeedBlock;
import com.bifos.assistant.memory.userprofile.domain.UserProfileSeedBlock.Item;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.UserProfileRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 처음 나누기와 다시 나누기의 대상 고르기, 결과 검사, 적기다. 규칙은 {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」 0~6단계,
 * 「다시 나누기」, 「실패와 일관성」 이 갖는다. 모델 실행은 {@code proactive} 의 실행기가 연다.
 *
 * <p>쓰는 일은 모두 사용자 행을 잠근 뒤 기억 줄을 번호 순으로 잠그고, 잠근 뒤에 가림과 revision 을 다시 읽는다. 잠그기 전에 읽은 가림으로 쓰지 않는다. 적기는 한
 * 트랜잭션이라 중간에 실패하면 그 묶음은 남지 않고 {@code cursor} 도 그대로다. 보관했거나 받아들이지 않은 기억은 가리지 않고 다시 나누기 대상도 아니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserProfileSeeding {

    /** 한 묶음의 최대 기억 수다. */
    public static final int BATCH_MAX = 50;
    /** 한 묶음의 최대 글자 수(제목, 요약, 본문)다. 첫 기억은 넘어도 넣는다. */
    public static final int BATCH_CHARS = 30_000;
    /** 한 기억이 검사를 통과하지 못해도 되는 수다. 이만큼 실패하면 {@code unsplit} 이다(설계 DECISION14). */
    public static final int TRIES_MAX = 3;
    /** 가림의 제목 상한이다. 기억 제목의 상한과 같다. */
    static final int TITLE_MAX = 200;

    private static final List<String> ALL_FIELDS = Arrays.stream(UserProfileField.values()).map(UserProfileField::key).toList();

    private final UserProfileService profiles;
    private final UserProfileRepository repository;
    private final MemoryRepository memories;
    private final MemoryProfileHolds holds;
    private final MemoryHeldRelease heldRelease;
    private final AppUserRepository users;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;


    /**
     * 처음 나누기를 아직 시작하지 않은 사용자가 평가 전용 사용자이거나 후보 기억이 없으면 모델 없이 끝낸다. 온보딩 접속이 부른다.
     *
     * @return 이번에 끝냈으면 참
     */
    @Transactional
    public boolean settleEmpty(Long userId) {
        profiles.lock(userId);
        UserProfileProgress progress = progressOf(userId);
        if (progress.seed() != null) {
            return false;
        }
        boolean evaluation = users.findById(userId).map(AppUser::evaluation).orElse(false);
        if (!evaluation && !candidates(userId).isEmpty()) {
            return false;
        }
        store(userId, progress.withSeed(Seed.started(clock.instant()).done()));
        log.info("처음 나눌 기억이 없어 프로필을 켰다 userId={} evaluation={}", userId, evaluation);
        return true;
    }


    /**
     * 그 사용자의 다음 묶음을 고른다. 다시 나눌 기억이 있으면 그 묶음이 먼저다. 처음 나누기를 끝낼 차례이거나 모델이 필요 없으면 진행 상태를 그 자리에서 적고 빈 값을
     * 낸다.
     */
    @Transactional
    public Optional<SeedBatch> next(Long userId) {
        profiles.lock(userId);
        UserProfileProgress progress = progressOf(userId);
        if (progress.active()) {
            return resplitBatch(userId, progress.seed());
        }
        Optional<AppUser> user = users.findById(userId);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        List<Memory> candidates = candidates(userId);
        Seed seed = progress.seed();
        if (user.get().evaluation() || seed == null && candidates.isEmpty()) {
            store(userId, progress.withSeed(Seed.started(clock.instant()).done()));
            log.info("처음 나눌 기억이 없어 프로필을 켰다 userId={}", userId);
            return Optional.empty();
        }
        if (seed == null || seed.startedAt() == null) {
            Seed started = Seed.started(clock.instant());
            seed = seed == null ? started : new Seed(seed.state(), seed.attempts(), seed.cursor(), started.startedAt(), seed.retry(), null);
            store(userId, progress.withSeed(seed));
        }
        Optional<SeedBatch> resplit = resplitBatch(userId, seed);
        if (resplit.isPresent()) {
            return resplit;
        }
        Map<Long, MemoryProfileHold> held = holds.holdsOf(candidates);
        Set<Long> retryIds = seed.retry().stream().map(Retry::memoryId).collect(Collectors.toSet());
        List<Memory> free = candidates.stream().filter(memory -> !held.containsKey(memory.id())).toList();
        List<Memory> retried = free.stream().filter(memory -> retryIds.contains(memory.id())).toList();
        long cursor = seed.cursor() == null ? 0 : seed.cursor();
        if (seed.recheckCursor() == null) {
            List<Memory> fresh = free.stream().filter(memory -> memory.id() > cursor && !retryIds.contains(memory.id())).toList();
            if (!retried.isEmpty() || !fresh.isEmpty()) {
                return Optional.of(batch(userId, retried, fresh, false, seed));
            }
            seed = seed.rechecking();
            store(userId, progress.withSeed(seed));
        }
        Instant startedAt = seed.startedAt();
        long recheckCursor = seed.recheckCursor();
        List<Memory> changed = free.stream()
            .filter(memory -> memory.id() > recheckCursor && memory.updatedAt().isAfter(startedAt) && !retryIds.contains(memory.id()))
            .toList();
        if (!retried.isEmpty() || !changed.isEmpty()) {
            return Optional.of(batch(userId, retried, changed, true, seed));
        }
        store(userId, progress.withSeed(seed.done()));
        log.info("처음 나누기를 끝내 프로필을 켰다 userId={}", userId);
        return Optional.empty();
    }


    /** 실행 하나를 열었다. 결과를 적기 전에 실행이 실패하면 이 수가 남는다. 실행 줄과 같은 트랜잭션에서 부른다. */
    @Transactional
    public void attempted(Long userId) {
        profiles.updateProgress(userId, progress -> progress.seed() == null ? progress : progress.withSeed(progress.seed().attempted()));
    }


    /**
     * 결과 블록을 검사하고 적는다. 블록을 읽지 못하면 아무것도 적지 않고 그 까닭을 낸다. 다음 시도가 같은 묶음을 다시 본다.
     *
     * @return 블록을 읽지 못한 까닭. 적었으면 null
     * @throws com.bifos.assistant.shared.error.ApiException 가림을 봉인하지 못할 때. 묶음 전체가 물러난다
     */
    @Transactional
    public String receive(SeedBatch batch, String output) {
        UserProfileSeedBlock.Read read = UserProfileSeedBlock.read(output);
        if (read.invalid() != null) {
            return read.invalid();
        }
        Long userId = batch.userId();
        profiles.lock(userId);
        UserProfileProgress progress = progressOf(userId);
        Seed seed = progress.seed();
        if (seed == null || !batch.resplit() && progress.active()) {
            return null;
        }
        Map<Long, Item> items = new HashMap<>();
        Set<Long> duplicated = new HashSet<>();
        read.items().forEach(item -> {
            if (items.putIfAbsent(item.id(), item) != null) {
                duplicated.add(item.id());
            }
        });
        Map<Long, Integer> tries = new TreeMap<>();
        seed.retry().forEach(entry -> tries.put(entry.memoryId(), entry.tries()));
        Map<Memory, Split> accepted = new LinkedHashMap<>();
        for (SeedBatch.Entry entry : batch.entries().stream().sorted(Comparator.comparing(SeedBatch.Entry::memoryId)).toList()) {
            Memory memory = memories.findByIdForUpdate(entry.memoryId()).filter(locked -> usable(locked, userId)).orElse(null);
            Optional<MemoryProfileHold> current = memory == null ? Optional.empty() : holds.holdOf(memory);
            if (memory == null || (batch.resplit() ? !needsResplit(current, memory) : current.isPresent())) {
                // 지워졌거나 보관했거나 다른 차례가 먼저 나눴다
                tries.remove(entry.memoryId());
                continue;
            }
            Item item = items.get(entry.memoryId());
            if (item == null) {
                // 결과에 없는 기억은 칸 내용이 없다
                tries.remove(entry.memoryId());
                if (batch.resplit()) {
                    holds.clear(memory);
                }
                continue;
            }
            List<Segment> segments = duplicated.contains(entry.memoryId()) ? null : checked(entry, memory, item, batch.resplit());
            if (segments == null) {
                failed(memory, tries);
                continue;
            }
            tries.remove(entry.memoryId());
            if (batch.resplit()) {
                resplit(userId, memory, current.get(), segments, item);
            } else {
                accepted.put(memory, new Split(segments, item));
            }
        }
        if (!accepted.isEmpty()) {
            fill(userId, accepted);
        }
        List<Retry> retry = tries.entrySet().stream().map(entry -> new Retry(entry.getKey(), entry.getValue())).toList();
        store(userId, progress.withSeed(batch.resplit()
            ? seed.settled(seed.cursor(), retry, seed.recheckCursor())
            : seed.settled(batch.cursorAfter(), retry, batch.recheckCursorAfter())));
        log.info("나눈 결과를 적었다 userId={} resplit={} entries={} accepted={} retry={}", userId, batch.resplit(), batch.entries().size(),
            accepted.size(), retry.size());
        return null;
    }


    /** 처음 나누기의 후보다. 받아들인 USER 범위이고 대체되지 않았고 풀리며 보관하지 않은 개인 맥락 기억이나 매 실행에 넣는 기억이다. 번호 순이다. */
    List<Memory> candidates(Long userId) {
        return memories.findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(MemoryScope.USER, userId, MemoryStatus.ACCEPTED).stream()
            .filter(memory -> usable(memory, userId))
            .filter(memory -> MemoryTopics.personal(memory) || memory.retrieval() == MemoryRetrieval.ALWAYS)
            .toList();
    }


    /** 다시 나눌 기억의 묶음이다. 가림이 낡았거나 풀지 못한 기억이다. 풀지 못한 가림과 {@code unsplit} 은 앞 칸을 몰라 다섯 칸을 모두 본다. */
    private Optional<SeedBatch> resplitBatch(Long userId, Seed seed) {
        List<Memory> held = memories.findAllById(holds.heldIdsOf(userId)).stream()
            .filter(memory -> usable(memory, userId))
            .sorted(Comparator.comparing(Memory::id))
            .toList();
        Map<Long, MemoryProfileHold> found = holds.holdsOf(held);
        List<SeedBatch.Entry> entries = new ArrayList<>();
        int chars = 0;
        for (Memory memory : held) {
            MemoryProfileHold hold = found.get(memory.id());
            if (hold == null || !MemoryProfileHolds.unreadable(hold) && !hold.stale(memory.revision())) {
                continue;
            }
            List<String> fields = MemoryProfileHolds.unreadable(hold) || hold.unsplit() ? ALL_FIELDS : List.copyOf(hold.heldFields());
            SeedBatch.Entry entry = entryOf(memory, fields);
            chars += size(entry);
            if (!entries.isEmpty() && (entries.size() >= BATCH_MAX || chars > BATCH_CHARS)) {
                break;
            }
            entries.add(entry);
        }
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new SeedBatch(userId, true, entries, seed == null ? null : seed.cursor(), seed == null ? null : seed.recheckCursor()));
    }


    /** 다시 볼 기억을 앞에 두고 상한까지 담은 처음 나누기 묶음이다. 차례 번호는 담은 새 기억의 마지막 번호로 옮긴다. */
    private SeedBatch batch(Long userId, List<Memory> retried, List<Memory> fresh, boolean recheck, Seed seed) {
        List<SeedBatch.Entry> entries = new ArrayList<>();
        int chars = 0;
        Long lastFresh = null;
        List<Memory> ordered = new ArrayList<>(retried);
        ordered.addAll(fresh);
        Set<Long> freshIds = fresh.stream().map(Memory::id).collect(Collectors.toSet());
        for (Memory memory : ordered) {
            SeedBatch.Entry entry = entryOf(memory, ALL_FIELDS);
            chars += size(entry);
            if (!entries.isEmpty() && (entries.size() >= BATCH_MAX || chars > BATCH_CHARS)) {
                break;
            }
            entries.add(entry);
            if (freshIds.contains(memory.id())) {
                lastFresh = memory.id();
            }
        }
        Long cursor = !recheck && lastFresh != null ? lastFresh : seed.cursor();
        Long recheckCursor = recheck && lastFresh != null ? lastFresh : seed.recheckCursor();
        return new SeedBatch(userId, false, entries, cursor, recheckCursor);
    }


    /**
     * 결과 하나를 검사해 조각을 낸다. 통과하지 못하면 null 이다. 다시 나누기는 앞 가림에 없던 칸의 구절을 나머지 조각으로 둔다. 처음 나누기는 구절이 있는 칸마다 값이
     * 있어야 한다. 값이 맞는지는 적을 때 본다.
     */
    private static List<Segment> checked(SeedBatch.Entry entry, Memory memory, Item item, boolean resplit) {
        if (item.malformed() || item.revision() == null || item.revision() != entry.revision() || memory.revision() != entry.revision()) {
            return null;
        }
        List<Segment> cut = UserProfileSeedBlock.cut(memory.content(), item.quotes());
        if (cut == null) {
            return null;
        }
        if (resplit) {
            cut = cut.stream().map(segment -> segment.field() == null || entry.fields().contains(segment.field()) ? segment
                : new Segment(null, segment.text())).toList();
        } else if (item.quotes().stream().map(quote -> UserProfileField.ofKey(quote.field()).orElseThrow())
            .anyMatch(field -> !item.values().containsKey(field) && !item.badValues().contains(field))) {
            return null;
        }
        List<Segment> segments = UserProfileSeedBlock.merged(cut);
        boolean held = segments.stream().anyMatch(segment -> segment.field() != null);
        String visible = segments.stream().filter(segment -> segment.field() == null).map(Segment::text).collect(Collectors.joining());
        if (held && MemoryProfileHold.meaningful(visible) && !(within(item.title(), TITLE_MAX) && within(item.summary(), Memory.SUMMARY_MAX))) {
            return null;
        }
        return segments;
    }


    /** 검사를 통과하지 못한 기억의 시도 수를 올린다. 상한에 닿으면 {@code unsplit} 가림을 적고 다시 보지 않는다. */
    private void failed(Memory memory, Map<Long, Integer> tries) {
        int next = tries.getOrDefault(memory.id(), 0) + 1;
        if (next < TRIES_MAX) {
            tries.put(memory.id(), next);
            return;
        }
        tries.remove(memory.id());
        holds.write(memory, MemoryProfileHold.unsplitAt(memory.revision()));
        log.info("기억을 나누지 못해 실행에서 뺀다 memoryId={}", memory.id());
    }


    /**
     * 다시 나눈 가림을 적는다. 프로필 값은 바꾸지 않는다. 가린 칸이 없으면 가림을 지운다. 앞 가림의 {@code resolved} 칸은 칸 조각 지우기와 같은 규칙으로 바로
     * 지운다.
     */
    private void resplit(Long userId, Memory memory, MemoryProfileHold before, List<Segment> segments, Item item) {
        if (segments.stream().noneMatch(segment -> segment.field() != null)) {
            holds.clear(memory);
            return;
        }
        MemoryProfileHold next = MemoryProfileHold.split(memory.revision(), segments, item.title(), item.summary());
        holds.write(memory, next);
        List<String> resolved = MemoryProfileHolds.unreadable(before) ? List.of() : before.resolved();
        for (String field : resolved) {
            if (next.heldFields().contains(field)) {
                heldRelease.release(userId, List.of(memory.id()), field);
            }
        }
    }


    /**
     * 받은 기억의 칸 값으로 확인 전({@code PENDING}) 칸을 채우고 가림을 적는다. 칸마다 값이 검사를 통과한 기억 가운데 갱신 시각이 가장 늦은 것의 값이고, 앞 묶음에서
     * 채운 값보다 최근이면 바꾼다. {@code memoryIds} 에는 그 칸 조각이 있는 기억을 모두 더한다. 어떤 기억에서도 값이 통과하지 못한 칸은 채우지 않고 그 칸 조각을 가리지
     * 않는다.
     */
    private void fill(Long userId, Map<Memory, Split> accepted) {
        UserProfile profile = profiles.profileOf(userId);
        int year = Year.now(clock.withZone(serviceTime.zone())).getValue();
        Map<Long, List<Segment>> segments = new HashMap<>();
        accepted.forEach((memory, split) -> segments.put(memory.id(), split.segments()));
        for (UserProfileField field : UserProfileField.values()) {
            List<Memory> with = accepted.entrySet().stream()
                .filter(entry -> entry.getValue().segments().stream().anyMatch(segment -> field.key().equals(segment.field())))
                .map(Map.Entry::getKey)
                .toList();
            if (with.isEmpty()) {
                continue;
            }
            Optional<Slot> slot = profile.slot(field);
            Memory newest = null;
            Object value = null;
            for (Memory memory : with) {
                Object checked = valid(field, accepted.get(memory).item(), year);
                if (checked != null && (newest == null || memory.updatedAt().isAfter(newest.updatedAt()))) {
                    newest = memory;
                    value = checked;
                }
            }
            boolean confirmed = slot.isPresent() && slot.get().state() == SlotState.CONFIRMED;
            if (confirmed || newest == null && slot.isEmpty()) {
                // 채울 값이 없는 칸은 가리지 않는다. 처음 나누기 동안 사용자가 정한 칸은 생기지 않지만 그 값을 덮지 않는다
                with.forEach(memory -> segments.put(memory.id(), released(segments.get(memory.id()), field.key())));
                continue;
            }
            Set<Long> ids = new TreeSet<>(slot.map(Slot::memoryIds).orElse(List.of()));
            with.forEach(memory -> ids.add(memory.id()));
            Instant before = slot.map(Slot::sourceUpdatedAt).orElse(null);
            boolean replace = newest != null && (slot.isEmpty() || before == null || newest.updatedAt().isAfter(before));
            profile = profile.with(field, new Slot(replace ? value : slot.get().value(), SlotState.PENDING, List.copyOf(ids),
                replace ? newest.updatedAt() : before));
        }
        accepted.forEach((memory, split) -> {
            List<Segment> kept = UserProfileSeedBlock.merged(segments.get(memory.id()));
            if (kept.stream().anyMatch(segment -> segment.field() != null)) {
                holds.write(memory, MemoryProfileHold.split(memory.revision(), kept, split.item().title(), split.item().summary()));
            }
        });
        profiles.store(userId, profile);
    }


    /** 그 칸 값이 검사를 통과하면 다듬은 값이다. 없거나 어긋나면 null 이다. */
    private static Object valid(UserProfileField field, Item item, int year) {
        if (item.badValues().contains(field) || !item.values().containsKey(field)) {
            return null;
        }
        try {
            return UserProfileValues.check(field, item.values().get(field), year);
        } catch (RuntimeException ex) {
            return null;
        }
    }


    private static List<Segment> released(List<Segment> segments, String field) {
        return segments.stream().map(segment -> field.equals(segment.field()) ? new Segment(null, segment.text()) : segment).toList();
    }


    /** 가림이 낡았거나 풀지 못해 다시 나눌 기억인가. */
    private static boolean needsResplit(Optional<MemoryProfileHold> hold, Memory memory) {
        return hold.isPresent() && (MemoryProfileHolds.unreadable(hold.get()) || hold.get().stale(memory.revision()));
    }


    /** 가릴 수 있는 기억인가. 그 사용자의 받아들인 USER 범위 기억이고 대체되지 않았고 보관하지 않았으며 풀린다. */
    private static boolean usable(Memory memory, Long userId) {
        return memory.scope() == MemoryScope.USER && userId.equals(memory.ownerUserId()) && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null && memory.retrieval() != MemoryRetrieval.ARCHIVE && memory.readable();
    }


    private static SeedBatch.Entry entryOf(Memory memory, List<String> fields) {
        return new SeedBatch.Entry(memory.id(), memory.revision(), memory.title(), memory.summary(), memory.content(), fields);
    }


    private static int size(SeedBatch.Entry entry) {
        return entry.title().length() + entry.summary().length() + entry.content().length();
    }


    private static boolean within(String value, int max) {
        return value != null && !value.isBlank() && value.codePointCount(0, value.length()) <= max;
    }


    private UserProfileProgress progressOf(Long userId) {
        return UserProfileCodec.decodeProgress(repository.findProgress(userId).orElse(null));
    }


    private void store(Long userId, UserProfileProgress progress) {
        repository.storeProgress(userId, UserProfileCodec.encodeProgress(progress));
    }


    /** 검사를 통과한 결과 하나다. */
    private record Split(List<Segment> segments, Item item) {
    }
}
