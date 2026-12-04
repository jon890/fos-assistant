package com.bifos.assistant.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 그룹 설정 한 줄이다. 그룹과 설정 종류마다 JSON 하나를 둔다(ADR-20261101 / model-setting).
 *
 * <p>값의 형식은 설정 종류를 쓰는 쪽이 저장할 때 검사한다. 이 엔티티는 문자열만 갖는다.
 */
@Entity
@Table(name = "group_setting")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GroupSetting {

    /** 단계별 모델과 그룹 기본 단계, 숨김 목록을 담는 설정 종류다. */
    public static final String MODEL = "MODEL";

    /** 그룹이 도구 화면에서 숨긴 toolset 이름 목록을 담는 설정 종류다. */
    public static final String TOOLSET = "TOOLSET";

    /** 그룹이 쓰는 Memory collection 목록을 담는 설정 종류다. 줄이 없으면 코드의 기본 목록을 쓴다. */
    public static final String MEMORY_COLLECTIONS = "MEMORY_COLLECTIONS";

    /** 그룹의 기억 요약 구역 예산과 기억 전체 상한을 담는 설정 종류다. 줄이 없으면 코드의 기본값을 쓴다. */
    public static final String MEMORY_CONTEXT = "MEMORY_CONTEXT";

    /** 관리자가 그룹 전체의 「내 브라우저」 에이전트 조작을 껐는지 담는 설정 종류다. 줄이 없으면 허용이다. */
    public static final String BROWSER_AGENT_CONTROL = "BROWSER_AGENT_CONTROL";

    /** 관리자가 그룹에 더한 「내 브라우저」 의 막는 사이트 목록을 담는 설정 종류다. 줄이 없으면 더한 사이트가 없다. */
    public static final String BROWSER_BLOCKED_SITES = "BROWSER_BLOCKED_SITES";

    /**
     * 그룹이 고친 공통 지침 절의 설정 종류 접두어다. 뒤에 절 열쇠를 붙여 절마다 줄 하나를 둔다. 줄이 없는 절은 코드의 기본값을 쓴다
     * ({@code docs/features/admin/shared-instructions/design.md} 의 「저장」).
     */
    public static final String INSTRUCTION_PREFIX = "INSTRUCTION.";

    @EmbeddedId
    private GroupSettingId id;

    /** 설정 JSON 문자열이다. MySQL {@code JSON} 타입이 아니라 문자열로 둔다. 공통 지침의 이력이 TEXT 를 넘어 {@code MEDIUMTEXT} 다. */
    @Column(name = "setting_value", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String settingValue;

    /** 마지막으로 바꾼 시각이다. 옮겨 온 줄은 바꾼 시각을 몰라 비어 있다. */
    @Column(name = "updated_at")
    private Instant updatedAt;


    private GroupSetting(Long groupId, String settingKey, String settingValue, Instant updatedAt) {
        this.id = new GroupSettingId(groupId, settingKey);
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }


    public static GroupSetting of(Long groupId, String settingKey, String settingValue, Instant updatedAt) {
        return new GroupSetting(groupId, settingKey, settingValue, updatedAt);
    }


    public void change(String settingValue, Instant updatedAt) {
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }
}
