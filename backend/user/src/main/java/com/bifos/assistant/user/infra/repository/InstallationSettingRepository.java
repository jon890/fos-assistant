package com.bifos.assistant.user.infra.repository;

import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.domain.entity.InstallationSettingId;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstallationSettingRepository extends JpaRepository<InstallationSetting, InstallationSettingId> {

    /** 한 설정의 일부만 바꾸는 저장이 다른 저장의 변경을 덮지 않도록 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from InstallationSetting s where s.id = :id")
    Optional<InstallationSetting> findForUpdate(@Param("id") InstallationSettingId id);


    /**
     * 새 줄을 넣는다. 같은 줄이 이미 있으면 고치지 않고 중복 key 로 실패한다. {@code save} 는 줄을 다시 찾아 있으면 UPDATE 하므로, 잠그고
     * 읽어 줄이 없다고 본 쓰기가 그 사이 다른 트랜잭션이 넣은 줄을 덮을 수 있다.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            insert into InstallationSetting (id.groupId, id.settingKey, settingValue, updatedAt)
            values (:groupId, :settingKey, :settingValue, :updatedAt)
            """)
    int insert(
        @Param("groupId") Long groupId,
        @Param("settingKey") String settingKey,
        @Param("settingValue") String settingValue,
        @Param("updatedAt") Instant updatedAt);


    /** 한 그룹에서 설정 종류가 접두어로 시작하는 줄을 모두 읽는다. 공통 지침처럼 한 기능이 줄을 여럿 둘 때 쓴다. */
    List<InstallationSetting> findByIdGroupIdAndIdSettingKeyStartingWith(Long groupId, String prefix);


    /** 설정 종류가 접두어로 시작하는 줄을 가진 그룹 번호다. */
    @Query("select distinct s.id.groupId from InstallationSetting s where s.id.settingKey like concat(:prefix, '%') order by s.id.groupId")
    List<Long> findGroupIdsBySettingKeyPrefix(@Param("prefix") String prefix);
}
