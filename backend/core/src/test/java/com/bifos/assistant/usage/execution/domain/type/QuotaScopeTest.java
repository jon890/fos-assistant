package com.bifos.assistant.usage.execution.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실행이 하루 한도의 어느 쪽에 드는지 정하는 규칙을 확인한다. */
class QuotaScopeTest {

    @Test
    @DisplayName("범주가 없으면 공용, 자기 구독 범주면 자기 구독이고, 평가면 범주와 상관없이 평가다")
    void followsResolvedCategory() {
        ResolvedModelTier shared = new ResolvedModelTier(ModelChoice.defaults(), ModelTier.INSTANT);
        ResolvedModelTier personal = new ResolvedModelTier(ModelChoice.defaults(), ModelTier.INSTANT, "personal");

        assertThat(shared.quotaScope(false)).isEqualTo(QuotaScope.SHARED);
        assertThat(personal.quotaScope(false)).isEqualTo(QuotaScope.PERSONAL);
        assertThat(shared.quotaScope(true)).isEqualTo(QuotaScope.EVALUATION);
        assertThat(personal.quotaScope(true)).isEqualTo(QuotaScope.EVALUATION);
    }


    @Test
    @DisplayName("앞 실행에서는 평가인지만 이어받고, 자기 구독 부모가 공용으로 맡긴 일은 공용으로 센다")
    void inheritsOnlyEvaluation() {
        assertThat(QuotaScope.following(QuotaScope.EVALUATION, QuotaScope.SHARED)).isEqualTo(QuotaScope.EVALUATION);
        assertThat(QuotaScope.following(QuotaScope.EVALUATION, null)).isEqualTo(QuotaScope.EVALUATION);
        assertThat(QuotaScope.following(QuotaScope.PERSONAL, QuotaScope.SHARED)).isEqualTo(QuotaScope.SHARED);
        assertThat(QuotaScope.following(null, QuotaScope.PERSONAL)).isEqualTo(QuotaScope.PERSONAL);
    }
}
