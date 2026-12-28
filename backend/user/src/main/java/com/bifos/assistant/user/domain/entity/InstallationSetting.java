package com.bifos.assistant.user.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 설치 전체 설정 한 줄이다. 설정 종류마다 JSON 하나를 두고 모든 사용자가 같은 값을 쓴다(ADR-20261101 / model-setting).
 *
 * <p>설치 전체에 하나뿐인 설정은 새 테이블 대신 여기에 새 종류로 둔다. 값의 형식은 설정 종류를 쓰는 쪽이 저장할 때 검사한다. 이 엔티티는 문자열만 갖는다.
 */
@Entity
@Table(name = "installation_setting")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InstallationSetting {

    /** 단계별 모델과 기본 단계, 숨김 목록을 담는 설정 종류다. */
    public static final String MODEL = "MODEL";

    /** 관리자가 도구 화면에서 숨긴 toolset 이름 목록을 담는 설정 종류다. */
    public static final String TOOLSET = "TOOLSET";

    /**
     * Memory collection 목록을 담는 설정 종류다. 줄이 없으면 코드의 기본 목록을 쓴다. 바꾸는 화면과 API 가 없어 다른 목록은 줄을 직접 써서 정한다. 목록에서
     * key 를 빼도 그 영역에 있던 기억은 그대로 읽힌다.
     */
    public static final String MEMORY_COLLECTIONS = "MEMORY_COLLECTIONS";

    /** 기억 요약 구역 예산과 기억 전체 상한을 담는 설정 종류다. 줄이 없으면 코드의 기본값을 쓴다. */
    public static final String MEMORY_CONTEXT = "MEMORY_CONTEXT";

    /** 관리자가 모든 사용자의 「내 브라우저」 에이전트 조작을 껐는지 담는 설정 종류다. 줄이 없으면 허용이다. */
    public static final String BROWSER_AGENT_CONTROL = "BROWSER_AGENT_CONTROL";

    /** 배포 뒤 확인이 돌 개인 구독 범주와 단계를 담는 설정 종류다. 줄이 없거나 두 칸이 비었으면 공용 단계로 돈다. 읽지 못하는 값이면 확인이 실패한다. */
    public static final String DEPLOY_CHECK_MODEL = "DEPLOY_CHECK_MODEL";

    @Id
    @Column(name = "setting_key", length = 32)
    private String settingKey;

    /** 설정 종류마다 모양이 다른 JSON 이다. */
    @Column(name = "setting_value", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String settingValue;

    /** 옮겨 온 줄은 옛 표의 시각을 그대로 갖는다. 옛 표에서도 시각을 몰랐던 줄만 비어 있다. */
    @Column(name = "updated_at")
    private Instant updatedAt;


    private InstallationSetting(String settingKey, String settingValue, Instant updatedAt) {
        this.settingKey = settingKey;
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }


    public static InstallationSetting of(String settingKey, String settingValue, Instant updatedAt) {
        return new InstallationSetting(settingKey, settingValue, updatedAt);
    }


    public void change(String settingValue, Instant updatedAt) {
        this.settingValue = settingValue;
        this.updatedAt = updatedAt;
    }
}
