package com.bifos.assistant.user.infra;

import com.bifos.assistant.user.domain.AppUser;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code app_user.purchase_reach} 를 읽고 쓰는 전용 쿼리다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 쓰는 쪽이 먼저 사용자
 * 행을 잠근다. {@link AppUser} 는 이 칸을 넣기와 고치기에서 뺀다.
 */
public interface PurchaseReachRepository extends Repository<AppUser, Long> {

    /** 그 사용자 행을 잠그고 지금 글을 읽는다. 사용자가 없으면 빈 목록이고, 칸이 비면 null 하나다. */
    @Query(nativeQuery = true, value = "SELECT purchase_reach FROM app_user WHERE id = :userId FOR UPDATE")
    List<String> lockAndReadJson(@Param("userId") Long userId);


    /** 같은 그룹의 글이다. 평가 전용 사용자는 자기 글만 읽고, 다른 사용자가 읽을 때는 평가 전용 사용자의 글을 뺀다. */
    @Query(nativeQuery = true, value = "SELECT peer.purchase_reach FROM app_user me JOIN app_user peer ON peer.group_id = me.group_id"
        + " WHERE me.id = :userId AND peer.purchase_reach IS NOT NULL"
        + " AND (peer.id = me.id OR (me.evaluation = FALSE AND peer.evaluation = FALSE))")
    List<String> readGroupJson(@Param("userId") Long userId);


    /** 글을 쓴다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE app_user SET purchase_reach = :json WHERE id = :userId")
    int store(@Param("userId") Long userId, @Param("json") String json);
}
