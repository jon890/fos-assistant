package com.bifos.assistant.user.application.service;

import com.bifos.assistant.shared.cache.RefreshableCache;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code installation_setting} 줄을 읽고, 잠그고 읽고, 쓰는 공통 부분이다.
 *
 * <p>값은 문자열로만 다룬다. JSON 의 모양과 버전, 검사는 설정 종류를 쓰는 기능이 갖는다. 줄 전체를 다시 쓰는 저장은
 * {@link #readForUpdate} 로 잠그고 읽은 뒤 {@link #write} 로 쓴다. 줄이 아직 없으면 잠글 줄이 없어 잠그지 않는다. 같은 줄의 첫 저장
 * 둘이 겹치면 MySQL 에서는 유일 key 가 하나만 남기고 진 쪽이 실패하지만, H2 는 트랜잭션 안에서 다시 읽을 때 다른 쪽이 커밋한 줄을 보므로
 * {@link #write} 가 그 줄을 고쳐 덮을 수 있다.
 *
 * <p>{@link #read} 는 설정 종류마다 한 번 읽어 메모리에 둔 값을 준다. {@code installation_setting} 은 이 클래스로만 고친다. 다른 길로 고치면 메모리의 값이 옛것으로
 * 남는다. {@link #readForUpdate} 와 쓰기, 그 뒤 같은 트랜잭션의 읽기는 늘 DB 를 읽는다.
 */
@Service
public class InstallationSettingStore {

    private final InstallationSettingRepository settings;
    private final Clock clock;

    /** 설정 종류에서 값으로의 표다. 줄이 없는 종류도 빈 값으로 담는다. */
    private final RefreshableCache<String, Optional<String>> values;


    public InstallationSettingStore(InstallationSettingRepository settings, Clock clock, RefreshableCaches caches) {
        this.settings = settings;
        this.clock = clock;
        this.values = caches.create("installation-settings", settingKey -> settings.findById(settingKey).map(InstallationSetting::settingValue));
    }


    /** 줄이 없으면 비어 있다. */
    public Optional<String> read(String settingKey) {
        return values.get(settingKey);
    }


    /**
     * 줄을 잠그고 읽는다. 부분만 바꾸는 저장이 동시에 온 다른 저장을 덮지 않게 한다.
     *
     * <p>줄이 있을 때만 잠근다. 없는 줄을 잠그면 MySQL 이 빈 자리를 잠가, 이웃한 자리에 첫 설정을 넣는 다른 저장과 교착한다.
     */
    @Transactional
    public Optional<String> readForUpdate(String settingKey) {
        if (!settings.existsById(settingKey)) {
            return Optional.empty();
        }
        // 잠근 뒤에는 앞 저장이 방금 커밋한 값이 보여야 한다. 메모리의 값은 아직 비워지지 않았을 수 있다
        values.changing(settingKey);
        return settings.findForUpdate(settingKey).map(InstallationSetting::settingValue);
    }


    /**
     * 줄이 있으면 값을 고치고 없으면 넣는다. 새 줄은 바로 INSERT 해, 같은 줄의 첫 저장 둘이 겹친 중복 key 가 커밋이 아니라 이 호출에서 드러난다.
     *
     * @throws ApiException 같은 줄을 다른 저장이 먼저 넣었으면 {@code AGENT_BUSY}. 잠금을 기다리다 진 저장과 같은 답이다
     */
    @Transactional
    public void write(String settingKey, String settingValue) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        settings.findById(settingKey).ifPresentOrElse(
            row -> row.change(settingValue, now),
            () -> add(InstallationSetting.of(settingKey, settingValue, now)));
        values.changing(settingKey);
    }


    /** 새 줄을 넣는다. 부르는 쪽이 줄이 없다고 읽었으므로 무결성 오류는 다른 저장이 먼저 넣은 것이다. */
    private void add(InstallationSetting row) {
        try {
            settings.saveAndFlush(row);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "the installation setting is being updated");
        }
    }
}
