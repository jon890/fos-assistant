package com.bifos.assistant.user.infra.repository;

import com.bifos.assistant.user.domain.entity.UserSiteNotice;
import com.bifos.assistant.user.domain.entity.UserSiteNoticeId;
import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import java.util.Collection;
import java.util.Set;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 사이트마다 보인 안내를 읽고 더한다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). */
public interface SiteNoticeRepository extends Repository<UserSiteNotice, UserSiteNoticeId> {

    /** 준 사이트 가운데 이미 적힌 것이다. */
    @Query("select n.id.site from UserSiteNotice n where n.id.userId = :userId and n.id.kind = :kind and n.id.site in :sites")
    Set<String> findShown(@Param("userId") Long userId, @Param("kind") SiteNoticeKind kind, @Param("sites") Collection<String> sites);


    /**
     * 없는 줄만 더한다. 새로 더했으면 1, 이미 있으면 0 이다. 다른 트랜잭션이 같은 줄을 넣는 중이면 그 결과를 기다린다. 제약 이름을 주면 겹칠 때 문장만
     * 실패하고 트랜잭션은 이어진다. 칸 이름으로 주면 MySQL 이 겹친 줄도 1 로 세어 새 줄인지 알 수 없다.
     */
    @Modifying(flushAutomatically = true)
    @Query("insert into UserSiteNotice (id.userId, id.kind, id.site) values (:userId, :kind, :site)"
        + " on conflict on constraint PRIMARY do nothing")
    int addIfAbsent(@Param("userId") Long userId, @Param("kind") SiteNoticeKind kind, @Param("site") String site);
}
