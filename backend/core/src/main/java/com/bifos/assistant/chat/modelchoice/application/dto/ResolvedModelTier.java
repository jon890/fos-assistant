package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;

/**
 * 실행 줄에 남길 실제 요청 값과 그 값을 만든 단계를 함께 둔다.
 *
 * @param category 그 값을 만든 범주. null 이면 공용 범주다
 */
public record ResolvedModelTier(ModelChoice choice, ModelTier tier, String category) {

    /** 공용 범주의 값이다. */
    public ResolvedModelTier(ModelChoice choice, ModelTier tier) {
        this(choice, tier, null);
    }


    /** 이 값으로 도는 실행이 하루 한도의 어느 쪽에 드는가. 평가면 어느 범주로 돌든 평가다. */
    public QuotaScope quotaScope(boolean evaluation) {
        if (evaluation) {
            return QuotaScope.EVALUATION;
        }
        return scopeOf(category);
    }


    /** 평가가 아닌 일이 그 범주로 돌 때의 구분이다. 받을 때 정한 계정을 적는 자리도 이 값을 쓴다. */
    public static QuotaScope scopeOf(String category) {
        return category == null ? QuotaScope.SHARED : QuotaScope.PERSONAL;
    }
}
