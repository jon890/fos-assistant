package com.bifos.assistant.user.application.service;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.domain.entity.InstallationSettingId;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code group_setting} 줄을 읽고, 잠그고 읽고, 쓰는 공통 부분이다.
 *
 * <p>값은 문자열로만 다룬다. JSON 의 모양과 버전, 검사는 설정 종류를 쓰는 기능이 갖는다. 줄 전체를 다시 쓰는 저장은
 * {@link #readForUpdate} 로 잠그고 읽은 뒤 {@link #write} 로 쓴다. 그룹에 줄이 아직 없으면 잠글 줄이 없어 잠그지 않는다. 같은 줄의 첫 저장
 * 둘이 겹치면 MySQL 에서는 유일 key 가 하나만 남기고 진 쪽이 실패하지만, H2 는 트랜잭션 안에서 다시 읽을 때 다른 쪽이 커밋한 줄을 보므로
 * {@link #write} 가 그 줄을 고쳐 덮을 수 있다. 첫 저장이 겹치면 안 되는 기능은 줄이 없다고 읽었을 때 {@link #insert} 로 쓴다.
 */
@Service
@RequiredArgsConstructor
public class InstallationSettingStore {

    private final InstallationSettingRepository settings;
    private final Clock clock;


    /** 줄이 없으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<String> read(Long groupId, String settingKey) {
        return settings.findById(new InstallationSettingId(groupId, settingKey)).map(InstallationSetting::settingValue);
    }


    /**
     * 한 그룹에서 설정 종류가 {@code prefix} 로 시작하는 줄을 한 번에 읽는다. 열쇠는 설정 종류 전체다. 줄이 없으면 빈 맵이다.
     *
     * @param prefix SQL {@code LIKE} 의 와일드카드({@code %}, {@code _})가 없는 접두어
     */
    @Transactional(readOnly = true)
    public Map<String, String> readByPrefix(Long groupId, String prefix) {
        Map<String, String> values = new LinkedHashMap<>();
        for (InstallationSetting row : settings.findByIdGroupIdAndIdSettingKeyStartingWith(groupId, prefix)) {
            values.put(row.id().settingKey(), row.settingValue());
        }
        return values;
    }


    /** 설정 종류가 {@code prefix} 로 시작하는 줄을 가진 그룹 번호를 번호 순으로 낸다. */
    @Transactional(readOnly = true)
    public List<Long> groupsWithPrefix(String prefix) {
        return settings.findGroupIdsBySettingKeyPrefix(prefix);
    }


    /**
     * 줄을 잠그고 읽는다. 부분만 바꾸는 저장이 동시에 온 다른 저장을 덮지 않게 한다.
     *
     * <p>줄이 있을 때만 잠근다. 없는 줄을 잠그면 MySQL 이 빈 자리를 잠가, 이웃한 자리에 첫 설정을 넣는 다른 저장과 교착한다.
     */
    @Transactional
    public Optional<String> readForUpdate(Long groupId, String settingKey) {
        InstallationSettingId id = new InstallationSettingId(groupId, settingKey);
        if (!settings.existsById(id)) {
            return Optional.empty();
        }
        return settings.findForUpdate(id).map(InstallationSetting::settingValue);
    }


    /**
     * 줄이 있으면 값을 고치고 없으면 넣는다. 새 줄은 바로 INSERT 해, 같은 줄의 첫 저장 둘이 겹친 중복 key 가 커밋이 아니라 이 호출에서 드러난다.
     *
     * @throws ApiException 같은 줄을 다른 저장이 먼저 넣었으면 {@code AGENT_BUSY}. 잠금을 기다리다 진 저장과 같은 답이다
     */
    @Transactional
    public void write(Long groupId, String settingKey, String settingValue) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        settings.findById(new InstallationSettingId(groupId, settingKey)).ifPresentOrElse(
            row -> row.change(settingValue, now),
            () -> add(InstallationSetting.of(groupId, settingKey, settingValue, now)));
    }


    /** 새 줄을 넣는다. 부르는 쪽이 줄이 없다고 읽었으므로 무결성 오류는 다른 저장이 먼저 넣은 것이다. */
    private void add(InstallationSetting row) {
        try {
            settings.saveAndFlush(row);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "the group setting is being updated");
        }
    }


    /**
     * 새 줄을 넣는다. {@link #readForUpdate} 로 줄이 없다고 읽은 쓰기가 쓴다. 줄을 다시 읽지 않으므로, 그 사이 다른 트랜잭션이 같은 줄을
     * 넣었으면 덮지 않고 이 호출에서 {@code DataIntegrityViolationException} 이나 {@code PessimisticLockingFailureException} 으로 실패한다.
     */
    @Transactional
    public void insert(Long groupId, String settingKey, String settingValue) {
        settings.insert(groupId, settingKey, settingValue, clock.instant().truncatedTo(ChronoUnit.MICROS));
    }
}
