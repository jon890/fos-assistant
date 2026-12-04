package com.bifos.assistant.user.infra;

import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GroupSettingRepository extends JpaRepository<GroupSetting, GroupSettingId> {

    /** 한 설정의 일부만 바꾸는 저장이 다른 저장의 변경을 덮지 않도록 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from GroupSetting s where s.id = :id")
    Optional<GroupSetting> findForUpdate(@Param("id") GroupSettingId id);


    /** 한 그룹에서 설정 종류가 접두어로 시작하는 줄을 모두 읽는다. 공통 지침처럼 한 기능이 줄을 여럿 둘 때 쓴다. */
    List<GroupSetting> findByIdGroupIdAndIdSettingKeyStartingWith(Long groupId, String prefix);


    /** 설정 종류가 접두어로 시작하는 줄을 가진 그룹 번호다. */
    @Query("select distinct s.id.groupId from GroupSetting s where s.id.settingKey like concat(:prefix, '%') order by s.id.groupId")
    List<Long> findGroupIdsBySettingKeyPrefix(@Param("prefix") String prefix);
}
