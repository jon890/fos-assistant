package com.bifos.assistant.user.infra;

import com.bifos.assistant.user.domain.AppUser;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code app_user.site_notices} 를 읽고 쓰는 전용 쿼리다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 쓰는 쪽이 먼저 사용자 행을
 * 잠근다.
 *
 * <p>{@link AppUser} 는 이 칸을 넣기와 고치기에서 뺀다. 일반 사용자 저장이 먼저 읽어 둔 옛 값으로 덮지 않게 하려는 것이다.
 */
public interface SiteNoticeRepository extends Repository<AppUser, Long> {

    /**
     * 그 사용자 행을 잠그고 지금 글을 읽는다. 잠금 읽기라 MySQL REPEATABLE READ 에서도 최신 값을 본다. 사용자가 없으면 빈 목록이고, 칸이 비면 null
     * 하나다.
     */
    @Query(nativeQuery = true, value = "SELECT site_notices FROM app_user WHERE id = :userId FOR UPDATE")
    List<String> lockAndReadJson(@Param("userId") Long userId);


    /** 글을 쓴다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE app_user SET site_notices = :json WHERE id = :userId")
    int store(@Param("userId") Long userId, @Param("json") String json);
}
