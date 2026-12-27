package com.bifos.assistant.user.infra.repository;

import com.bifos.assistant.user.domain.entity.UserPurchaseReach;
import com.bifos.assistant.user.domain.entity.UserPurchaseReachId;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.projection.SiteStageRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 사이트마다 이른 구매 단계를 읽고 올린다(docs/features/connectors/purchase-site-reach/design.md 「저장」). */
public interface PurchaseReachRepository extends Repository<UserPurchaseReach, UserPurchaseReachId> {

    /** 같은 그룹의 기록이다. 평가 전용 사용자는 자기 기록만 읽고, 다른 사용자가 읽을 때는 평가 전용 사용자의 기록을 뺀다. */
    @Query("""
        select r.id.site as site, r.stage as stage
        from AppUser me join AppUser peer on peer.groupId = me.groupId join UserPurchaseReach r on r.id.userId = peer.id
        where me.id = :userId and (peer.id = me.id or (me.evaluation = false and peer.evaluation = false))
        """)
    List<SiteStageRow> findOfGroup(@Param("userId") Long userId);


    /**
     * 줄이 없으면 더하고, 적힌 단계가 {@code earlier} 에 있으면 단계와 시각을 함께 바꾼다. 한 문장이라 두 구매가 동시에 올려도 뒤 단계가 남는다.
     *
     * <p>MySQL 은 적은 순서대로 칸을 바꾸며 뒤 칸의 조건에 앞서 바꾼 값을 쓴다. 조건에 드는 단계를 마지막에 바꿔야 시각도 바뀐다.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
        insert into UserPurchaseReach as r (id.userId, id.site, stage, reachedAt) values (:userId, :site, :stage, :at)
        on conflict (id.userId, id.site) do update set reachedAt = excluded.reachedAt, stage = excluded.stage where r.stage in :earlier
        """)
    int raise(@Param("userId") Long userId, @Param("site") String site, @Param("stage") PurchaseStage stage, @Param("at") Instant at,
        @Param("earlier") Collection<PurchaseStage> earlier);
}
