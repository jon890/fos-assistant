package com.bifos.assistant.memory.profilehold.infra;

import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code memory.profile_hold} 를 읽고 쓰는 전용 쿼리다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」). {@link Memory} 엔티티는 이 칸을
 * 매핑하지 않는다. 엔티티 저장이 먼저 읽어 둔 옛 값으로 가림을 덮지 않게 하려는 것이다. 쓰는 쪽이 먼저 기억 줄을 잠근다.
 */
public interface MemoryProfileHoldRepository extends Repository<Memory, Long> {

    /** 그 기억의 가림 글(평문이나 암호문)이다. 가림이 없으면 빈 값이다. */
    @Query(nativeQuery = true, value = "SELECT profile_hold FROM memory WHERE id = :id")
    Optional<String> findHold(@Param("id") Long id);


    /** 그 기억들 가운데 가림이 있는 줄의 번호와 가림 글이다. */
    @Query(nativeQuery = true, value = "SELECT id AS id, profile_hold AS profileHold FROM memory WHERE id IN (:ids) AND profile_hold IS NOT NULL")
    List<StoredHoldRow> findHolds(@Param("ids") Collection<Long> ids);


    /** 그 사용자가 주인인 USER 범위 기억 가운데 가림이 있는 줄의 번호다. 번호 순이다. */
    @Query(nativeQuery = true,
        value = "SELECT id FROM memory WHERE scope = 'USER' AND owner_user_id = :userId AND profile_hold IS NOT NULL ORDER BY id")
    List<Long> heldIdsOf(@Param("userId") Long userId);


    /** 가림 글을 쓴다. null 이면 가림을 지운다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE memory SET profile_hold = :hold WHERE id = :id")
    int storeHold(@Param("id") Long id, @Param("hold") String hold);
}
