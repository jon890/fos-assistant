package com.bifos.assistant.quality.checkmodel.application;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelChoice;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelState;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 관리자가 배포 뒤 확인에 정한 범주와 단계를 읽고 쓴다(docs/features/admin/agent-quality/design.md 의 「배포 뒤 확인의 모델」).
 *
 * <p>{@code group_setting} 의 {@link InstallationSetting#DEPLOY_CHECK_MODEL} 줄에 둔다. 줄이 없거나 두 칸이 비었으면 정하지 않은 것이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckModelSettings {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 지금 쓰는 JSON 의 버전이다. 모양을 바꾸면 올리고 옛 버전을 읽는 길을 함께 둔다. */
    private static final int VERSION = 1;

    private final InstallationSettingStore settings;
    private final ModelSettingStore models;


    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸려면 버전을 올린다. */
    private record Stored(int version, String category, ModelTier tier) {
    }


    /**
     * 정한 범주와 단계다. 정하지 않았으면 비어 있다.
     *
     * @throws IllegalStateException 저장된 값을 읽지 못한다. 정하지 않은 것으로 보면 공용 모델로 돌아 버리므로 구분해 알린다
     */
    public Optional<CheckModelChoice> read(Long groupId) {
        return settings.read(groupId, InstallationSetting.DEPLOY_CHECK_MODEL)
            .map(CheckModelSettings::parse)
            .filter(stored -> stored.category() != null)
            .map(stored -> new CheckModelChoice(stored.category(), stored.tier()));
    }


    /** 관리자에게 보일 상태다. 저장된 값이 깨졌으면 예외 대신 그 사실을 준다. 다시 정하거나 비우면 고쳐진다. */
    public CheckModelState state(Long groupId) {
        try {
            return new CheckModelState(read(groupId).orElse(null), false);
        } catch (IllegalStateException ex) {
            log.warn("배포 뒤 확인의 모델 설정을 읽지 못한다 groupId={}", groupId, ex);
            return new CheckModelState(null, true);
        }
    }


    /**
     * 다음 확인부터 돌 범주와 단계를 저장한다.
     *
     * @throws ApiException {@code VALIDATION_FAILED}. 그룹이 켜지 않은 범주이거나 그 단계가 비었다
     */
    public void choose(Long groupId, CheckModelChoice choice) {
        ModelSetting.PersonalCategory category = models.read(groupId).personal().get(choice.category());
        if (category == null || !category.enabled() || category.tiers().get(choice.tier().ordinal()).isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the category is off or the tier is empty");
        }
        write(groupId, new Stored(VERSION, choice.category(), choice.tier()));
    }


    /** 정한 값을 비운다. 다음 확인부터 공용 단계로 돈다. */
    public void clear(Long groupId) {
        write(groupId, new Stored(VERSION, null, null));
    }


    private void write(Long groupId, Stored stored) {
        settings.write(groupId, InstallationSetting.DEPLOY_CHECK_MODEL, JSON.writeValueAsString(stored));
    }


    private static Stored parse(String value) {
        Stored stored;
        try {
            stored = JSON.readValue(value, Stored.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("deploy check model setting is unreadable", ex);
        }
        if (stored.version() != VERSION || (stored.category() == null) != (stored.tier() == null)) {
            throw new IllegalStateException("deploy check model setting has an unknown shape");
        }
        return stored;
    }
}
