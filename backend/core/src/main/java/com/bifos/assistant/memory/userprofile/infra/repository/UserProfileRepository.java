package com.bifos.assistant.memory.userprofile.infra.repository;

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
 * {@code app_user} 의 사용자 프로필 세 칸을 읽고 쓰는 전용 쿼리다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」). 쓰는 쪽이 먼저 사용자 행을
 * 잠근다.
 *
 * <p>{@link AppUser} 는 이 칸들을 넣기와 고치기에서 뺀다. 일반 사용자 저장이 먼저 읽어 둔 옛 값으로 덮지 않게 하려는 것이다. 칸을 바꿔도 일반 감사
 * {@code updated_at} 은 바꾸지 않는다.
 */
public interface UserProfileRepository extends Repository<AppUser, Long> {

    /** 그 사용자 행을 잠근다. 사용자가 없으면 빈 목록이다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.id from AppUser u where u.id = :userId")
    List<Long> lockUser(@Param("userId") Long userId);


    /** 프로필 글(평문이나 암호문)이다. 칸이 비면 빈 값이다. */
    @Query("select u.userProfileText from AppUser u where u.id = :userId")
    Optional<String> findText(@Param("userId") Long userId);


    /** 프로필 글을 암호화한 데이터 key 번호다. 평문이면 빈 값이다. */
    @Query("select u.userProfileKeyId from AppUser u where u.id = :userId")
    Optional<Long> findKeyId(@Param("userId") Long userId);


    /** 진행 상태 글이다. 칸이 비면 빈 값이다. */
    @Query("select u.userProfileProgress from AppUser u where u.id = :userId")
    Optional<String> findProgress(@Param("userId") Long userId);


    /** 프로필 글과 key 번호를 함께 쓴다. 글이 null 이면 칸을 비운다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query("update AppUser u set u.userProfileText = :text, u.userProfileKeyId = :keyId where u.id = :userId")
    int storeText(@Param("userId") Long userId, @Param("text") String text, @Param("keyId") Long keyId);


    /** 진행 상태 글을 쓴다. null 이면 칸을 비운다. 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query("update AppUser u set u.userProfileProgress = :json where u.id = :userId")
    int storeProgress(@Param("userId") Long userId, @Param("json") String json);
}
