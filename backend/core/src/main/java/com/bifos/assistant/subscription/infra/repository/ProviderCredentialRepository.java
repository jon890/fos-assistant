package com.bifos.assistant.subscription.infra.repository;

import com.bifos.assistant.user.domain.AppUser;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code app_user.provider_credentials} 를 읽고 쓰는 전용 쿼리다(Claude 구독 설계 「토큰 보관」). 쓰는 쪽이 먼저 사용자 행을 잠근다.
 *
 * <p>{@link AppUser} 는 이 칸을 넣기와 고치기에서 뺀다. 일반 사용자 저장이 먼저 읽어 둔 옛 값으로 항목을 덮지 않게 하려는 것이다. 칸을 바꿔도
 * 일반 감사 {@code updated_at} 은 바꾸지 않는다.
 */
public interface ProviderCredentialRepository extends Repository<AppUser, Long> {

    /** 그 사용자 행을 잠그고 지금 글을 읽는다. 사용자가 없으면 빈 목록이고, 칸이 비면 null 하나다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.providerCredentials from AppUser u where u.id = :userId")
    List<String> lockAndReadJson(@Param("userId") Long userId);


    /** 잠그지 않고 지금 글을 읽는다. 사용자가 없거나 칸이 비면 빈 값이다. */
    @Query("select u.providerCredentials from AppUser u where u.id = :userId")
    Optional<String> findJson(@Param("userId") Long userId);


    /** 글을 쓴다. null 이면 칸을 비운다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query("update AppUser u set u.providerCredentials = :json where u.id = :userId")
    int storeJson(@Param("userId") Long userId, @Param("json") String json);


    /** 토큰 칸이 비지 않은 사용자 번호다. 맞추기 주기가 에이전트 없이 「지우는 중」 항목만 남은 사용자도 보려고 쓴다. */
    @Query("select u.id from AppUser u where u.providerCredentials is not null order by u.id")
    List<Long> findUserIdsWithCredentials();
}
