package com.bifos.assistant.user.domain.entity;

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
 * <p>설정 성격의 그룹 데이터는 새 테이블 대신 여기에 새 종류로 둔다. 값의 형식은 설정 종류를 쓰는 쪽이 저장할 때 검사한다. 이 엔티티는 문자열만 갖는다.
 */
@Entity
@Table(name = "group_setting")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InstallationSetting {

    /** 단계별 모델과 그룹 기본 단계, 숨김 목록을 담는 설정 종류다. */
    public static final String MODEL = "MODEL";

    /** 그룹이 도구 화면에서 숨긴 toolset 이름 목록을 담는 설정 종류다. */
    public static final String TOOLSET = "TOOLSET";

    /**
     * 그룹이 쓰는 Memory collection 목록을 담는 설정 종류다. 줄이 없으면 코드의 기본 목록을 쓴다. 바꾸는 화면과 API 가 없어 다른 목록은 줄을 직접 써서 정한다. 목록에서
     * key 를 빼도 그 영역에 있던 기억은 그대로 읽힌다.
     */
    public static final String MEMORY_COLLECTIONS = "MEMORY_COLLECTIONS";

    /** 그룹의 기억 요약 구역 예산과 기억 전체 상한을 담는 설정 종류다. 줄이 없으면 코드의 기본값을 쓴다. */
    public static final String MEMORY_CONTEXT = "MEMORY_CONTEXT";

    /** 관리자가 그룹 전체의 「내 브라우저」 에이전트 조작을 껐는지 담는 설정 종류다. 줄이 없으면 허용이다. */
    public static final String BROWSER_AGENT_CONTROL = "BROWSER_AGENT_CONTROL";

    /** 배포 뒤 확인이 돌 개인 구독 범주와 단계를 담는 설정 종류다. 줄이 없거나 두 칸이 비었으면 공용 단계로 돈다. 읽지 못하는 값이면 확인이 실패한다. */
    public static final String DEPLOY_CHECK_MODEL = "DEPLOY_CHECK_MODEL";

    /**
     * 그룹이 고친 공통 지침 절의 설정 종류 접두어다. 뒤에 절 열쇠를 붙여 절마다 줄 하나를 둔다. 줄이 없는 절은 코드의 기본값을 쓴다
     * ({@code docs/features/admin/shared-instructions/design.md} 의 「저장」).
     *
     * <p>모든 절의 글을 {@code memory} 의 {@code instructions} collection 으로 옮겨 이 줄은 이제 생기지 않는다. 읽고 쓰는 코드는 뒤 PR 이 지운다.
     */
    public static final String INSTRUCTION_PREFIX = "INSTRUCTION.";

    @EmbeddedId
    private InstallationSettingId id;

    /** 설정 종류마다 모양이 다른 JSON 이다. */
    @Column(name = "setting_value", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String settingValue;

    /** 옛 표에서 옮겨 온 줄은 바꾼 시각을 몰라 비어 있다. */
    @Column(name = "updated_at")
    private Instant updatedAt;


    private InstallationSetting(Long groupId, String settingKey, String settingValue, Instant updatedAt) {
        this.id = new InstallationSettingId(groupId, settingKey);
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }


    public static InstallationSetting of(Long groupId, String settingKey, String settingValue, Instant updatedAt) {
        return new InstallationSetting(groupId, settingKey, settingValue, updatedAt);
    }


    public void change(String settingValue, Instant updatedAt) {
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }
}
