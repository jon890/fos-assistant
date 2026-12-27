package com.bifos.assistant.memory.profilehold.application;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.memory.domain.StoredMemoryText;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.infra.MemoryProfileHoldCodec;
import com.bifos.assistant.memory.profilehold.infra.repository.MemoryProfileHoldRepository;
import com.bifos.assistant.memory.profilehold.infra.projection.StoredHoldRow;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 기억의 가림({@code memory.profile_hold})을 읽고 쓴다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」, 「실패와 일관성」).
 *
 * <p>가림은 그 기억의 데이터 key 로 봉인한다. AAD 는 {@code memory:<id>:profile_hold:<범위>:<주인>} 이다. 평문 기억(데이터 key 가 없는 줄)의 가림은
 * 평문이다. 봉인하지 못하면 저장을 거절하고 평문으로 내려 저장하지 않는다. 풀지 못하거나 깨진 가림은 {@link #UNREADABLE} 로 읽어 그 기억 전체를 실행에서
 * 뺀다. 로그에는 기억 번호만 남긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryProfileHolds {

    /** 풀지 못한 가림이다. 낡은 가림과 같게 그 기억 전체를 실행에서 뺀다. 이 값을 저장하지 않는다. */
    public static final MemoryProfileHold UNREADABLE = MemoryProfileHold.unsplitAt(-1);

    private final MemoryProfileHoldRepository holds;
    private final OwnedTextCipher cipher;


    /** 풀지 못한 가림인가. */
    public static boolean unreadable(MemoryProfileHold hold) {
        return hold != null && hold.revision() < 0;
    }


    /** 그 기억들의 가림이다. 가림이 없는 기억은 맵에 없다. 풀지 못한 가림은 {@link #UNREADABLE} 이다. */
    public Map<Long, MemoryProfileHold> holdsOf(Collection<Memory> memories) {
        if (memories.isEmpty()) {
            return Map.of();
        }
        Map<Long, Memory> byId = memories.stream().collect(Collectors.toMap(Memory::id, Function.identity(), (a, b) -> a));
        Map<Long, MemoryProfileHold> result = new HashMap<>();
        for (StoredHoldRow row : holds.findHolds(byId.keySet())) {
            result.put(row.getId(), open(byId.get(row.getId()), row.getProfileHold()));
        }
        return result;
    }


    /** 그 기억의 가림이다. 없으면 빈 값이다. */
    public Optional<MemoryProfileHold> holdOf(Memory memory) {
        return holds.findHold(memory.id()).map(stored -> open(memory, stored));
    }


    /** 그 사용자가 주인인 가림이 있는 기억 번호다. 번호 순이다. */
    public List<Long> heldIdsOf(Long userId) {
        return holds.heldIdsOf(userId);
    }


    /**
     * 가림을 쓴다. 부르는 쪽이 기억 줄을 잠갔다.
     *
     * @throws ApiException 봉인하지 못할 때 {@code MEMORY_ENCRYPTION_UNAVAILABLE}
     */
    public void write(Memory memory, MemoryProfileHold hold) {
        if (unreadable(hold)) {
            throw new IllegalArgumentException("an unreadable hold cannot be stored");
        }
        String plain = MemoryProfileHoldCodec.encode(hold);
        if (!memory.sealed() || !cipher.enabled()) {
            holds.storeHold(memory.id(), plain);
            return;
        }
        StoredMemoryText where = memory.stored();
        SealedText sealed;
        try {
            sealed = cipher.seal(owner(where), aad(where), plain).orElseThrow(() -> new IllegalStateException("encryption is off"));
        } catch (IllegalStateException ex) {
            log.warn("가림을 봉인하지 못해 저장하지 않는다 memoryId={}", memory.id());
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the profile hold cannot be sealed now");
        }
        if (!sealed.keyId().equals(where.dataKeyId())) {
            // 가림은 기억의 데이터 key 번호로 푼다. 다른 key 로 봉인한 글은 다시 풀 수 없으므로 저장하지 않는다
            log.warn("가림을 기억과 다른 key 로 봉인해 저장하지 않는다 memoryId={}", memory.id());
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the profile hold cannot be sealed now");
        }
        holds.storeHold(memory.id(), sealed.content());
    }


    /** 가림을 지운다. 부르는 쪽이 기억 줄을 잠갔다. */
    public void clear(Memory memory) {
        holds.storeHold(memory.id(), null);
    }


    private MemoryProfileHold open(Memory memory, String stored) {
        try {
            if (!memory.sealed()) {
                return MemoryProfileHoldCodec.decode(stored);
            }
            StoredMemoryText where = memory.stored();
            Optional<String> plain = cipher.open(where.dataKeyId(), owner(where), aad(where), stored);
            if (plain.isEmpty()) {
                log.warn("가림을 풀지 못해 그 기억을 실행에서 뺀다 memoryId={}", memory.id());
                return UNREADABLE;
            }
            return MemoryProfileHoldCodec.decode(plain.get());
        } catch (RuntimeException ex) {
            log.warn("가림을 읽지 못해 그 기억을 실행에서 뺀다 memoryId={} kind={}", memory.id(), ex.getClass().getSimpleName());
            return UNREADABLE;
        }
    }


    private static KeyOwner owner(StoredMemoryText stored) {
        return stored.scope() == MemoryScope.GROUP ? KeyOwner.group(stored.ownerId()) : KeyOwner.user(stored.ownerId());
    }


    /** 가림 암호문의 AAD 다. 다른 기억이나 다른 칸, 다른 주인의 줄로 옮긴 암호문은 풀리지 않는다. */
    static String aad(StoredMemoryText stored) {
        return "memory:" + stored.memoryId() + ":profile_hold:" + stored.scope().name() + ":" + stored.ownerId();
    }
}
