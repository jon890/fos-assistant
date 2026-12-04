package com.bifos.assistant.user.application;

import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import com.bifos.assistant.user.infra.GroupSettingRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code group_setting} 줄을 읽고, 잠그고 읽고, 쓰는 공통 부분이다(ADR-20261202 / table-drop-steps).
 *
 * <p>값은 문자열로만 다룬다. JSON 의 모양과 버전, 검사는 설정 종류를 쓰는 기능이 갖는다. 줄 전체를 다시 쓰는 저장은
 * {@link #readForUpdate} 로 잠그고 읽은 뒤 {@link #write} 로 쓴다. 그룹에 줄이 아직 없으면 잠글 줄이 없어, 첫 저장 둘이
 * 동시에 오면 한쪽이 중복 key 나 deadlock 오류로 실패한다. 값을 조용히 잃지는 않는다.
 */
@Service
@RequiredArgsConstructor
public class GroupSettingStore {

    private final GroupSettingRepository settings;
    private final Clock clock;


    /** 줄이 없으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<String> read(Long groupId, String settingKey) {
        return settings.findById(new GroupSettingId(groupId, settingKey)).map(GroupSetting::settingValue);
    }


    /**
     * 한 그룹에서 설정 종류가 {@code prefix} 로 시작하는 줄을 한 번에 읽는다. 열쇠는 설정 종류 전체다. 줄이 없으면 빈 맵이다.
     *
     * @param prefix SQL {@code LIKE} 의 와일드카드({@code %}, {@code _})가 없는 접두어
     */
    @Transactional(readOnly = true)
    public Map<String, String> readByPrefix(Long groupId, String prefix) {
        Map<String, String> values = new LinkedHashMap<>();
        for (GroupSetting row : settings.findByIdGroupIdAndIdSettingKeyStartingWith(groupId, prefix)) {
            values.put(row.id().settingKey(), row.settingValue());
        }
        return values;
    }


    /** 설정 종류가 {@code prefix} 로 시작하는 줄을 가진 그룹 번호를 번호 순으로 낸다. */
    @Transactional(readOnly = true)
    public List<Long> groupsWithPrefix(String prefix) {
        return settings.findGroupIdsBySettingKeyPrefix(prefix);
    }


    /** 줄을 잠그고 읽는다. 부분만 바꾸는 저장이 동시에 온 다른 저장을 덮지 않게 한다. */
    @Transactional
    public Optional<String> readForUpdate(Long groupId, String settingKey) {
        return settings.findForUpdate(new GroupSettingId(groupId, settingKey)).map(GroupSetting::settingValue);
    }


    /**
     * 줄이 있으면 값을 고치고 없으면 넣는다. 새 줄은 바로 INSERT 해, 첫 저장 둘이 겹친 중복 key 나 deadlock 오류가 커밋이 아니라 이 호출에서
     * 번역된 예외({@code DataIntegrityViolationException}, {@code PessimisticLockingFailureException})로 난다.
     */
    @Transactional
    public void write(Long groupId, String settingKey, String settingValue) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        settings.findById(new GroupSettingId(groupId, settingKey)).ifPresentOrElse(
            row -> row.change(settingValue, now),
            () -> settings.saveAndFlush(GroupSetting.of(groupId, settingKey, settingValue, now)));
    }
}
