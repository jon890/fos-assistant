package com.bifos.assistant.user.infra;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    List<AppUser> findByGroupIdAndRole(Long groupId, UserRole role);


    /** 모든 그룹에서 그 역할의 사용자를 읽는다. 꺼진 사용자도 든다. */
    List<AppUser> findByRole(UserRole role);


    /** 그룹의 모든 사용자를 번호 순으로 읽는다. 꺼진 사용자도 든다. */
    List<AppUser> findByGroupIdOrderByIdAsc(Long groupId);


    Optional<AppUser> findByEmail(String email);


    /**
     * 정규화한 메일 주소로 찾는다. {@code app_user.email} 은 로그인한 원문이라 대소문자와 공백이 허용 목록의
     * 정규화 주소와 다를 수 있다.
     */
    @Query("select u from AppUser u where lower(trim(u.email)) = :normalizedEmail")
    List<AppUser> findAllByNormalizedEmail(@Param("normalizedEmail") String normalizedEmail);


    boolean existsByGroupId(Long groupId);


    /**
     * 사용자 한 줄을 쓰기 잠금으로 읽는다.
     *
     * <p>그 사용자의 에이전트 수를 세고 새 에이전트를 저장하는 일을 한 번에 하나씩 돌리려고 쓴다. 같은 사람이
     * 두 번 눌러도 둘째 요청은 첫째가 끝날 때까지 기다린 뒤 센다. 대기 시간을 0 으로 두지 않는 것은 곧바로
     * 거절하면 상한이 아닌 잠금 오류가 화면에 가기 때문이다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> findByIdForUpdate(@Param("id") Long id);


    /** 사용자 기본 범주와 단계를 한 쌍으로 바꾼다. 둘 다 그대로면 줄을 건드리지 않고 0 을 돌려준다. 범주가 null 이면 공용 범주다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AppUser u set u.modelDefaultTier = :tier, u.modelDefaultCategory = :category, u.updatedAt = :at
            where u.id = :userId and (coalesce(u.modelDefaultTier, '') <> coalesce(:tier, '')
                or coalesce(u.modelDefaultCategory, '') <> coalesce(:category, ''))
            """)
    int updateModelDefault(
        @Param("userId") Long userId, @Param("tier") String tier, @Param("category") String category, @Param("at") Instant at);


    /**
     * 사용자 정리의 마지막에 사용자 줄을 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다.
     *
     * <p>{@code ON DELETE CASCADE} 가 아닌 외래 키 표의 줄을 모두 지운 뒤에만 부른다. 남아 있으면 외래 키가 거절한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from AppUser u where u.id = :id")
    int deletePurged(@Param("id") Long id);


    /** 평가 전용 사용자로 표시한다. 엔티티 저장이 이 칸을 덮지 않으므로 이 쿼리로만 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.evaluation = true, u.updatedAt = :at where u.id = :id and u.evaluation = false")
    int markEvaluation(@Param("id") Long id, @Param("at") Instant at);


    boolean existsByIdAndBrowserAgentOffAtIsNull(Long id);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.browserAgentOffAt = :now where u.id = :userId and u.browserAgentOffAt is null")
    int disableBrowserAgent(@Param("userId") Long userId, @Param("now") Instant now);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.browserAgentOffAt = null where u.id = :userId and u.browserAgentOffAt is not null")
    int enableBrowserAgent(@Param("userId") Long userId);


    /** 그 사용자가 예약 작업의 쓰기를 영구로 켜 두었는가. */
    boolean existsByIdAndScheduledWriteOnAtIsNotNull(Long id);


    /** 예약 작업의 쓰기를 영구로 켠다. 이미 켜져 있으면 처음 켠 시각을 그대로 두고 0 을 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.scheduledWriteOnAt = :now where u.id = :userId and u.scheduledWriteOnAt is null")
    int turnOnScheduledWrite(@Param("userId") Long userId, @Param("now") Instant now);


    /** 예약 작업의 쓰기를 끈다. 꺼져 있었으면 0 을 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.scheduledWriteOnAt = null where u.id = :userId and u.scheduledWriteOnAt is not null")
    int turnOffScheduledWrite(@Param("userId") Long userId);


    /** 테마 팩 이름을 쓰고 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.themePack = :themePack where u.id = :userId")
    int updateThemePack(@Param("userId") Long userId, @Param("themePack") String themePack);


    /** 고른 적이 없을 때만 테마 팩 이름을 쓰고 고친 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.themePack = :themePack where u.id = :userId and u.themePack is null")
    int updateThemePackIfUnset(@Param("userId") Long userId, @Param("themePack") String themePack);


    /** 그룹의 평가 전용 사용자다. 그룹마다 많아야 하나다. */
    Optional<AppUser> findFirstByGroupIdAndEvaluationTrueOrderByIdAsc(Long groupId);
}
