package com.bifos.assistant.quality.checkmodel.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModel;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelChoice;
import com.bifos.assistant.quality.domain.type.CheckReason;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 관리자가 정한 범주와 단계에서 이번 확인이 돌 모델을 정한다. 정한 모델로 돌 수 없으면 공용 모델로 넘기지 않고 까닭을 돌려준다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckModelResolver {

    private final CheckModelSettings settings;
    private final ModelSettingStore models;
    private final ModelCategoryAvailability availability;


    /** @param primary 평가 사용자의 기본 비서. 범주를 쓸 수 있는지는 이 비서의 profile 로 본다 */
    public CheckModel resolve(CurrentUser evaluation, Agent primary) {
        Optional<CheckModelChoice> chosen;
        try {
            chosen = settings.read(evaluation.groupId());
        } catch (IllegalStateException ex) {
            log.warn("배포 뒤 확인의 모델 설정을 읽지 못해 확인을 돌리지 않는다 groupId={}", evaluation.groupId(), ex);
            return new CheckModel(null, CheckReason.MODEL_UNAVAILABLE);
        }
        return chosen.map(choice -> resolve(evaluation, primary, choice)).orElseGet(CheckModel::shared);
    }


    private CheckModel resolve(CurrentUser evaluation, Agent primary, CheckModelChoice chosen) {
        ModelSetting setting = models.read(evaluation.groupId());
        CategoryUse use = availability.judge(evaluation, primary, setting, chosen.category());
        if (use == CategoryUse.NOT_OFFERED || use == CategoryUse.UNREADABLE) {
            return new CheckModel(null, CheckReason.MODEL_UNAVAILABLE);
        }
        ModelChoice model = availability.declaration(chosen.category())
            .map(declaration -> ModelCategoryChoices.personal(setting, declaration, chosen.tier()).choice())
            .orElse(null);
        if (model == null) {
            return new CheckModel(null, CheckReason.MODEL_UNAVAILABLE);
        }
        if (use == CategoryUse.NO_CREDENTIAL) {
            return new CheckModel(model, CheckReason.MODEL_CREDENTIAL_MISSING);
        }
        // NOT_AUTHENTICATED 는 막지 않는다. 넣은 토큰이 profile 의 모델 목록에 늦게 보일 수 있어 대화도 그대로 보낸다
        return new CheckModel(model, availability.rejectedOrExpired(evaluation, chosen.category()) ? CheckReason.MODEL_CREDENTIAL_REJECTED : null);
    }
}
