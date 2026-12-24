package com.bifos.assistant.user.infra;

import com.bifos.assistant.user.domain.AppUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code app_user.theme_pack} 을 읽고 쓰는 전용 쿼리다(docs/features/platform/ui-redesign/design.md 「저장 API(2단계)」). {@link AppUser} 는 이 칸을
 * 넣기와 고치기에서 뺀다.
 */
public interface ThemePackRepository extends Repository<AppUser, Long> {

    /** 사용자가 없거나 고른 적이 없으면 빈 값이다. */
    @Query(nativeQuery = true, value = "SELECT theme_pack FROM app_user WHERE id = :userId")
    Optional<String> find(@Param("userId") Long userId);


    /** 그 사용자 행을 잠그고 읽는다. 잠금 읽기라 MySQL REPEATABLE READ 에서도 다른 기기가 방금 저장한 값을 본다. */
    @Query(nativeQuery = true, value = "SELECT theme_pack FROM app_user WHERE id = :userId FOR UPDATE")
    Optional<String> lockAndFind(@Param("userId") Long userId);


    /** 이름을 쓰고 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE app_user SET theme_pack = :themePack WHERE id = :userId")
    int store(@Param("userId") Long userId, @Param("themePack") String themePack);


    /** 고른 적이 없을 때만 이름을 쓰고 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE app_user SET theme_pack = :themePack WHERE id = :userId AND theme_pack IS NULL")
    int storeIfUnset(@Param("userId") Long userId, @Param("themePack") String themePack);
}
