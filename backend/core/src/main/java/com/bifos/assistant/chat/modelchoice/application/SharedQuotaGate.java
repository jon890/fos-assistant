package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.AcceptedQuota;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision.Outcome;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaFallback;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaSwitched;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind.WhenExhausted;
import com.bifos.assistant.chat.modelchoice.domain.SharedQuotaExhaustedException;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 공용 계정으로 돌 차례인 실행이 오늘 한도를 다 썼을 때 자기 구독으로 넘길지 멈출지 정한다(docs/features/admin/usage-daily-quota/design.md 의 "한도 판정").
 *
 * <p>판정은 요청마다 한 번이고 질문 저장, 대화방 요약, 발화 시작보다 먼저 한다({@link #before}). 부르는 쪽은 그 결과를 {@link ModelExecutionStart} 까지 들고 가고, 거기서 에이전트를 잠근 채 범주만 다시
 * 확인한다({@link #settle}). 앞서 저장할 것이 없는 실행은 {@link ModelExecutionStart} 가 처음 판정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SharedQuotaGate {

    private final DailyQuotaService quotas;
    private final ModelSettingStore settings;
    private final ModelTierService modelTiers;
    private final ModelCategoryAvailability availability;
    private final ModelProviderDeclarations declarations;
    private final ApplicationEventPublisher events;


    /**
     * @param kind 실행의 시작 종류
     * @param resolved 지금 규칙으로 정한 범주와 단계
     */
    public SharedQuotaDecision decide(CurrentUser user, Agent agent, StartKind kind, ResolvedModelTier resolved) {
        if (resolved.category() != null || kind.whenExhausted() == WhenExhausted.IGNORE) {
            return SharedQuotaDecision.kept(resolved);
        }
        Optional<Instant> resetsAt = exhaustedUntil(user);
        if (resetsAt.isEmpty()) {
            return SharedQuotaDecision.kept(resolved);
        }
        if (kind.whenExhausted() == WhenExhausted.STOP) {
            return SharedQuotaDecision.exhausted(resetsAt.get());
        }
        return ownSubscription(user, agent, kind, resolved)
            .map(model -> SharedQuotaDecision.switched(model, resetsAt.get()))
            .orElseGet(() -> SharedQuotaDecision.exhausted(resetsAt.get()));
    }


    /**
     * 지금 그 에이전트에서 공용 범주로 새 부탁({@link StartKind#NEW_REQUEST})을 보내면 판정이 무엇을 할지다. {@link #decide} 를 그대로 부르며, 읽기만 하고 실행 줄도 알림도 만들지 않는다.
     *
     * @return 오늘 한도를 다 쓰지 않았으면 비어 있다
     */
    public Optional<SharedQuotaFallback> fallback(CurrentUser user, Agent agent) {
        // 판정은 범주가 null 이면 공용으로 돌 차례로 본다. 넘길 범주는 단계와 모델에 달려 있지 않아 비운다
        SharedQuotaDecision decision = decide(user, agent, StartKind.NEW_REQUEST, new ResolvedModelTier(ModelChoice.defaults(), null));
        return switch (decision.outcome()) {
            case KEPT -> Optional.empty();
            case SWITCHED -> Optional.of(SharedQuotaFallback.switchTo(decision.model().category()));
            case EXHAUSTED -> Optional.of(SharedQuotaFallback.stop());
        };
    }


    /**
     * 아무것도 저장하기 전에 판정한다. 모델을 정하지 못하면 판정하지 않는다. 그 실패는 시작할 때 다시 나 지금처럼 실행 줄에 남는다.
     *
     * @param resolve 지금 규칙으로 범주와 단계를 정한다
     * @return 시작할 때까지 들고 갈 결과. 한도를 보지 않는 시작 종류이거나 모델을 정하지 못했으면 null
     * @throws ApiException 다 썼고 넘길 구독이 없으면 {@code SHARED_QUOTA_EXHAUSTED}
     */
    public SharedQuotaDecision before(CurrentUser user, Agent agent, StartKind kind, Supplier<ResolvedModelTier> resolve) {
        if (kind.whenExhausted() == WhenExhausted.IGNORE) {
            return null;
        }
        ResolvedModelTier resolved;
        try {
            resolved = resolve.get();
        } catch (RuntimeException ex) {
            log.info("모델을 정하지 못해 하루 한도를 미리 보지 않는다 userId={} kind={}", user.id(), ex.getClass().getSimpleName());
            return null;
        }
        SharedQuotaDecision decision = decide(user, agent, kind, resolved);
        if (decision.outcome() == Outcome.EXHAUSTED) {
            throw exhaustedError(decision.resetsAt());
        }
        return decision;
    }


    /**
     * 에이전트를 잠근 안에서 실행이 쓸 값을 정한다(설계 "한도 판정" 의 잠금 표). 앞서 공용으로 통과했으면 그 사이 한도를 다 써도 공용으로 돌고, 자기 구독으로 넘겼으면 그 구독만 다시 확인한다. 처음부터 자기
     * 구독이었는데 공용으로 바뀌었으면 넘기지 않고 한도만 본다.
     *
     * @param agent 잠근 뒤 다시 읽은 에이전트
     * @param before {@link #before} 의 결과. 없으면 null 이고 여기서 처음 판정한다
     * @return 실행이 쓸 값과 자기 구독으로 넘겼는지. 다 써서 멈춘 결과는 돌려주지 않고 던진다
     */
    SharedQuotaDecision settle(CurrentUser user, Agent agent, StartKind kind, SharedQuotaDecision before, Supplier<ResolvedModelTier> resolve) {
        if (before != null && before.outcome() == Outcome.SWITCHED) {
            if (!usable(user, agent, settings.read(user.groupId()), kind, before.model().category())) {
                throw exhaustedError(before.resetsAt());
            }
            return before;
        }
        ResolvedModelTier resolved = resolve.get();
        if (before != null) {
            if (before.model().category() != null && resolved.category() == null) {
                exhaustedUntil(user).ifPresent(resetsAt -> {
                    throw exhaustedError(resetsAt);
                });
            }
            return SharedQuotaDecision.kept(resolved);
        }
        SharedQuotaDecision decision = decide(user, agent, kind, resolved);
        if (decision.outcome() == Outcome.EXHAUSTED) {
            throw exhaustedError(decision.resetsAt());
        }
        return decision;
    }


    /** 그 판정으로 실행을 시작했다. 자기 구독으로 넘긴 것이면 {@link SharedQuotaSwitched} 를 낸다. */
    void started(CurrentUser user, SharedQuotaDecision decision) {
        if (decision.switched()) {
            events.publishEvent(new SharedQuotaSwitched(user.id(), decision.resetsAt()));
        }
    }


    /** {@link #accept} 로 계정을 정한 일을 저장까지 마쳤다. 자기 구독으로 넘긴 것이면 {@link SharedQuotaSwitched} 를 낸다. 거절된 일은 알리지 않게 저장한 뒤에 부른다. */
    public void accepted(CurrentUser user, AcceptedQuota accepted) {
        if (accepted.switchedUntil() != null) {
            events.publishEvent(new SharedQuotaSwitched(user.id(), accepted.switchedUntil()));
        }
    }


    /**
     * 사람이 시킨 일을 받을 때 그 일이 끝까지 쓸 계정을 판정한다. 스킬 맡기기와 계획 시작이 부른다. 받은 일은 줄을 서는 동안 다시 판정하지 않으므로, 공용으로 돌 일이면 지금 한도를 본다. 다 썼으면
     * 모든 에이전트가 쓸 수 있는 자기 구독으로만 넘긴다. 일을 저장한 뒤 {@link #accepted} 를 부른다.
     *
     * @param agents 그 일의 실행을 맡을 에이전트
     * @param account 지금 규칙으로 정한 계정
     * @throws ApiException 다 썼고 넘길 구독이 없으면 {@code SHARED_QUOTA_EXHAUSTED}
     */
    public AcceptedQuota accept(CurrentUser user, List<Agent> agents, AcceptedAccount account) {
        Optional<Instant> resetsAt = account.category() != null ? Optional.empty() : exhaustedUntil(user);
        if (resetsAt.isEmpty()) {
            return AcceptedQuota.kept(account);
        }
        ModelSetting setting = settings.read(user.groupId());
        return ownCategories(user)
            .filter(it -> agents.stream().allMatch(agent -> usable(user, agent, setting, StartKind.NEW_REQUEST, it.id())))
            .findFirst()
            .map(it -> new AcceptedQuota(new AcceptedAccount(it.id()), resetsAt.get()))
            .orElseThrow(() -> exhaustedError(resetsAt.get()));
    }


    /** 한도 때문에 시작하지 않은 것인가. 부르는 쪽이 바쁨이나 고장과 나눠 다룬다. */
    public static boolean stopped(RuntimeException ex) {
        return ex instanceof ApiException api && api.code() == ErrorCode.SHARED_QUOTA_EXHAUSTED;
    }


    private static ApiException exhaustedError(Instant resetsAt) {
        return new SharedQuotaExhaustedException(resetsAt);
    }


    /** 오늘 한도를 다 썼으면 다시 채워지는 때다. 남았으면 비어 있다. */
    private Optional<Instant> exhaustedUntil(CurrentUser user) {
        DailyQuota today = quotas.today(List.of(user.id())).get(user.id());
        if (today == null) {
            throw new IllegalStateException("cannot read the daily quota of the user");
        }
        return today.status() == DailyQuotaStatus.EXHAUSTED ? Optional.of(today.resetsAt()) : Optional.empty();
    }


    private Optional<ResolvedModelTier> ownSubscription(CurrentUser user, Agent agent, StartKind kind, ResolvedModelTier resolved) {
        ModelSetting setting = settings.read(user.groupId());
        return ownCategories(user)
            .filter(it -> usable(user, agent, setting, kind, it.id()))
            .findFirst()
            .map(it -> ModelCategoryChoices.personal(setting, it, resolved.tier()));
    }


    /** 넘길 자기 구독을 볼 차례다. 사용자 기본 범주가 먼저고 다음은 선언 순서다. */
    private Stream<ModelProviderDeclaration> ownCategories(CurrentUser user) {
        String preferred = modelTiers.startingChoice(user).category();
        // 거짓이 먼저 오는 안정 정렬이라 기본 범주만 앞으로 오고 나머지는 선언 순서 그대로다
        Comparator<ModelProviderDeclaration> preferredFirst = Comparator.comparing(it -> !Objects.equals(it.id(), preferred));
        return declarations.current().orElse(List.of()).stream().sorted(preferredFirst);
    }


    /** 그 자기 구독으로 넘길 수 있는가. 거절되거나 만료된 토큰은 사람이 청한 일에만 보내 본다. */
    private boolean usable(CurrentUser user, Agent agent, ModelSetting setting, StartKind kind, String category) {
        return availability.judge(user, agent, setting, category) == CategoryUse.USABLE
            && (kind.whenExhausted() == WhenExhausted.SWITCH || !availability.rejectedOrExpired(user, category));
    }
}
