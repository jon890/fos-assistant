package com.bifos.assistant.user.application;

import com.bifos.assistant.shared.cache.RefreshableCache;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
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
 *
 * <p>{@link #read} 와 {@link #readByPrefix} 는 그룹마다 한 번에 읽어 메모리에 둔 값을 준다. {@code group_setting} 은 이 클래스로만 고친다. 다른 길로 고치면
 * 메모리의 값이 옛것으로 남는다. {@link #readForUpdate} 와 쓰기, 그 뒤 같은 트랜잭션의 읽기는 늘 DB 를 읽는다.
 */
@Service
public class GroupSettingStore {

    private final GroupSettingRepository settings;
    private final Clock clock;

    /** 그룹 번호에서 그 그룹의 모든 줄로의 표다. 줄이 없는 그룹은 빈 표다. */
    private final RefreshableCache<Long, Map<String, String>> rows;


    public GroupSettingStore(GroupSettingRepository settings, Clock clock, RefreshableCaches caches) {
        this.settings = settings;
        this.clock = clock;
        this.rows = caches.create("group-settings", groupId -> settings.findByIdGroupId(groupId).stream()
            .collect(Collectors.toUnmodifiableMap(row -> row.id().settingKey(), GroupSetting::settingValue)));
    }


    /** 줄이 없으면 비어 있다. */
    public Optional<String> read(Long groupId, String settingKey) {
        return Optional.ofNullable(rowsOf(groupId).get(settingKey));
    }


    /**
     * 한 그룹에서 설정 종류가 {@code prefix} 로 시작하는 줄을 한 번에 읽는다. 열쇠는 설정 종류 전체다. 줄이 없으면 빈 맵이다.
     */
    public Map<String, String> readByPrefix(Long groupId, String prefix) {
        return rowsOf(groupId).entrySet().stream().filter(row -> row.getKey().startsWith(prefix))
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }


    private Map<String, String> rowsOf(Long groupId) {
        return groupId == null ? Map.of() : rows.get(groupId);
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
        GroupSettingId id = new GroupSettingId(groupId, settingKey);
        if (!settings.existsById(id)) {
            return Optional.empty();
        }
        // 잠근 뒤에는 앞 저장이 방금 커밋한 값이 보여야 한다. 메모리의 값은 아직 비워지지 않았을 수 있다
        rows.changing(groupId);
        return settings.findForUpdate(id).map(GroupSetting::settingValue);
    }


    /**
     * 줄이 있으면 값을 고치고 없으면 넣는다. 새 줄은 바로 INSERT 해, 같은 줄의 첫 저장 둘이 겹친 중복 key 가 커밋이 아니라 이 호출에서 드러난다.
     *
     * @throws ApiException 같은 줄을 다른 저장이 먼저 넣었으면 {@code AGENT_BUSY}. 잠금을 기다리다 진 저장과 같은 답이다
     */
    @Transactional
    public void write(Long groupId, String settingKey, String settingValue) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        settings.findById(new GroupSettingId(groupId, settingKey)).ifPresentOrElse(
            row -> row.change(settingValue, now),
            () -> add(GroupSetting.of(groupId, settingKey, settingValue, now)));
        rows.changing(groupId);
    }


    /** 새 줄을 넣는다. 부르는 쪽이 줄이 없다고 읽었으므로 무결성 오류는 다른 저장이 먼저 넣은 것이다. */
    private void add(GroupSetting row) {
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
        rows.changing(groupId);
    }
}
