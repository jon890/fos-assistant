package com.bifos.assistant.user.infra.repository;

import com.bifos.assistant.user.domain.entity.InstallationSetting;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstallationSettingRepository extends JpaRepository<InstallationSetting, String> {

    /** 한 설정의 일부만 바꾸는 저장이 다른 저장의 변경을 덮지 않도록 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from InstallationSetting s where s.settingKey = :settingKey")
    Optional<InstallationSetting> findForUpdate(@Param("settingKey") String settingKey);
}
