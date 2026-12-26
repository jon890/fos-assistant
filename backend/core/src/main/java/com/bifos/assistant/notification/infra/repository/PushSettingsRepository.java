package com.bifos.assistant.notification.infra.repository;

import com.bifos.assistant.user.domain.AppUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code app_user.push_settings} 를 읽고 쓰는 전용 쿼리다. {@link AppUser} 는 {@code push_devices} 와 같은 까닭으로 이 칸을 넣기와 고치기에서 뺀다.
 */
public interface PushSettingsRepository extends Repository<AppUser, Long> {

    /** 사용자가 없거나 칸이 비면 빈 값이다. */
    @Query("select u.pushSettings from AppUser u where u.id = :userId")
    Optional<String> findSettingsJson(@Param("userId") Long userId);


    /** 글을 쓰고 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query("update AppUser u set u.pushSettings = :json where u.id = :userId")
    int storeSettings(@Param("userId") Long userId, @Param("json") String json);
}
