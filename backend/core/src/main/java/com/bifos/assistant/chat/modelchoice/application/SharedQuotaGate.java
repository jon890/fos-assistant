package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind.WhenExhausted;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 공용 계정으로 돌 차례인 실행이 오늘 한도를 다 썼을 때 자기 구독으로 넘길지 멈출지 정한다(docs/features/admin/usage-daily-quota/design.md 의 "한도 판정").
 *
 * <p>아직 어느 실행도 이 판정을 부르지 않는다. 화면이 카드 답 표시를 보내고 새 오류를 그린 뒤에 켠다. 먼저 켜면 질문 카드의 답이 거절된다.
 */
@Service
@RequiredArgsConstructor
public class SharedQuotaGate {

    private final DailyQuotaService quotas;
    private final ModelSettingStore settings;
    private final ModelTierService modelTiers;
    private final ModelCategoryAvailability availability;
    private final ModelProviderDeclarations declarations;


    /**
     * @param kind 실행의 시작 종류
     * @param resolved 지금 규칙으로 정한 범주와 단계
     */
    public SharedQuotaDecision decide(CurrentUser user, Agent agent, StartKind kind, ResolvedModelTier resolved) {
        if (resolved.category() != null || kind.whenExhausted() == WhenExhausted.IGNORE || !exhausted(user)) {
            return SharedQuotaDecision.kept(resolved);
        }
        if (kind.whenExhausted() == WhenExhausted.STOP) {
            return SharedQuotaDecision.exhausted();
        }
        return ownSubscription(user, agent, kind, resolved)
            .map(SharedQuotaDecision::switched)
            .orElseGet(SharedQuotaDecision::exhausted);
    }


    private boolean exhausted(CurrentUser user) {
        DailyQuota today = quotas.today(List.of(user.id())).get(user.id());
        if (today == null) {
            throw new IllegalStateException("cannot read the daily quota of the user");
        }
        return today.status() == DailyQuotaStatus.EXHAUSTED;
    }


    /** 넘길 자기 구독이다. 사용자 기본 범주가 먼저고 다음은 선언 순서다. */
    private Optional<ResolvedModelTier> ownSubscription(CurrentUser user, Agent agent, StartKind kind, ResolvedModelTier resolved) {
        ModelSetting setting = settings.read(user.groupId());
        String preferred = modelTiers.startingChoice(user).category();
        // 거짓이 먼저 오는 안정 정렬이라 기본 범주만 앞으로 오고 나머지는 선언 순서 그대로다
        Comparator<ModelProviderDeclaration> preferredFirst = Comparator.comparing(it -> !Objects.equals(it.id(), preferred));
        return declarations.current().orElse(List.of()).stream()
            .sorted(preferredFirst)
            .filter(it -> availability.judge(user, agent, setting, it.id()) == CategoryUse.USABLE)
            .filter(it -> kind.whenExhausted() == WhenExhausted.SWITCH || !availability.rejectedOrExpired(user, it.id()))
            .findFirst()
            .map(it -> ModelCategoryChoices.personal(setting, it, resolved.tier()));
    }
}
