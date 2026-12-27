package com.bifos.assistant.memory.profilehold.infra.repository;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.profilehold.infra.projection.StoredHoldRow;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code memory.profile_hold} 를 읽고 쓰는 전용 쿼리다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」). {@link Memory} 엔티티는 이 칸을
 * 넣기와 고치기에서 뺀다. 엔티티 저장이 먼저 읽어 둔 옛 값으로 가림을 덮지 않게 하려는 것이다. 쓰는 쪽이 먼저 기억 줄을 잠근다.
 */
public interface MemoryProfileHoldRepository extends Repository<Memory, Long> {

    /** 그 기억의 가림 글(평문이나 암호문)이다. 가림이 없으면 빈 값이다. */
    @Query("select m.profileHold from Memory m where m.id = :id")
    Optional<String> findHold(@Param("id") Long id);


    /** 그 기억들 가운데 가림이 있는 줄의 번호와 가림 글이다. */
    @Query("select m.id as id, m.profileHold as profileHold from Memory m where m.id in :ids and m.profileHold is not null")
    List<StoredHoldRow> findHolds(@Param("ids") Collection<Long> ids);


    /** 그 사용자가 주인인 USER 범위 기억 가운데 가림이 있는 줄의 번호다. 번호 순이다. */
    @Query("select m.id from Memory m where m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.ownerUserId = :userId and m.profileHold is not null order by m.id")
    List<Long> heldIdsOf(@Param("userId") Long userId);


    /** 가림 글을 쓴다. null 이면 가림을 지운다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query("update Memory m set m.profileHold = :hold where m.id = :id")
    int storeHold(@Param("id") Long id, @Param("hold") String hold);
}
