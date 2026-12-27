package com.bifos.assistant.chat.modelchoice.application.service;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.FollowedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이미 시작한 일을 잇는 실행이 원래 실행의 AI 계정으로 돌 값을 정한다(docs/features/admin/usage-daily-quota/design.md 의 "이어 하기는 계정을 바꾸지 않는다").
 *
 * <p>공용으로 돈 일은 공용으로, 자기 구독으로 돈 일은 그 provider 의 범주로 잇는다. 그 구독을 더 쓸 수 없으면 공용으로 바꾸지 않고 오류로 멈춘다. 단계는 부르는 쪽이 지금 규칙으로 정한다.
 * 평가가 모델을 고정한 대화면 그 모델이 먼저다.
 */
@Service
@RequiredArgsConstructor
public class FollowedModelTiers {

    private final ModelTierService modelTiers;
    private final DelegatedModelTiers delegatedTiers;
    private final ModelCategoryAvailability availability;
    private final EvaluationModelPins pins;
    private final AgentExecutionRepository executions;


    /**
     * 원래 실행의 계정에서 그 단계로 돌 값이다. 따를 실행을 모르면 비어 있고 부르는 쪽이 지금 규칙으로 정한다.
     *
     * @param executionId 따를 실행. 모르면 null
     * @param tier 지금 규칙으로 정한 단계. 고른 적이 없으면 null
     */
    @Transactional(readOnly = true)
    public Optional<ResolvedModelTier> resolve(CurrentUser user, Conversation conversation, Agent agent, Long executionId, ModelTier tier) {
        if (conversation != null && pins.find(conversation.id()).isPresent()) {
            return Optional.of(modelTiers.resolveShared(user, conversation, agent, tier));
        }
        return choice(executionId, tier).map(followed -> resolveIn(user, conversation, agent, followed));
    }


    /**
     * 받을 때 정한 계정에서 그 단계로 돌 값이다. 그 구독을 더 쓸 수 없으면 공용으로 바꾸지 않고 {@link ModelTierService#resolveFollowed} 의 오류로 멈춘다.
     *
     * @param tier 맡기며 고른 단계이거나 지금 규칙으로 정한 단계. 고른 적이 없으면 null
     * @param picked 맡기며 고른 단계다. 그 단계가 비었으면 다른 단계로 바꾸지 않고 {@code MODEL_NOT_CONFIGURED} 로 거절한다
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveAccepted(
        CurrentUser user, Conversation conversation, Agent agent, AcceptedAccount accepted, ModelTier tier, boolean picked) {
        if (conversation != null && pins.find(conversation.id()).isPresent()) {
            return modelTiers.resolveShared(user, conversation, agent, tier);
        }
        CategoryChoice choice = new CategoryChoice(accepted.category(), tier);
        if (picked) {
            delegatedTiers.requireFilled(user, choice);
        }
        return resolveIn(user, conversation, agent, choice);
    }


    /**
     * 받은 계획의 단계 하나가 쓸 계정이다. 공개 에이전트처럼 개인 구독을 처음부터 쓸 수 없는 에이전트가 맡은 단계만 공용이다. 비서가 개인 구독으로 돌며 그런 에이전트에게 맡긴 일과 같다.
     */
    public AcceptedAccount accountOfStep(CurrentUser user, Agent agent, AcceptedAccount accepted) {
        return availability.ownedPrivately(user, agent) ? accepted : new AcceptedAccount(null);
    }


    private ResolvedModelTier resolveIn(CurrentUser user, Conversation conversation, Agent agent, CategoryChoice choice) {
        return choice.category() == null
            ? modelTiers.resolveShared(user, conversation, agent, choice.tier())
            : modelTiers.resolveFollowed(user, agent, choice);
    }


    /** 맡기며 고른 단계로 잇는다. 그 단계가 비었으면 다른 단계로 바꾸지 않고 {@code MODEL_NOT_CONFIGURED} 로 거절한다. */
    @Transactional(readOnly = true)
    public Optional<ResolvedModelTier> resolvePicked(CurrentUser user, Conversation conversation, Agent agent, Long executionId, ModelTier tier) {
        if (conversation == null || pins.find(conversation.id()).isEmpty()) {
            choice(executionId, tier).ifPresent(followed -> delegatedTiers.requireFilled(user, followed));
        }
        return resolve(user, conversation, agent, executionId, tier);
    }


    /**
     * 원래 실행의 범주와 그 단계다. 범주를 지금 쓸 수 있는지는 보지 않는다. 따를 실행을 모르면 비어 있다.
     *
     * @throws ApiException 자기 구독으로 돈 실행인데 선언을 읽지 못하면 {@code MODEL_PROVIDER_UNREADABLE}, 그 선언이 없어졌으면
     * {@code MODEL_CATEGORY_UNAVAILABLE}
     */
    @Transactional(readOnly = true)
    public Optional<CategoryChoice> choice(Long executionId, ModelTier tier) {
        return find(executionId).map(execution -> new CategoryChoice(categoryOf(execution), tier));
    }


    /** 그 실행을 잇는 일이 쓸 계정이다. 선언을 읽지 못해도 묶음을 나눌 수 있게 오류를 내지 않는다. */
    @Transactional(readOnly = true)
    public FollowedAccount accountOf(Long executionId) {
        return find(executionId).map(execution -> {
            QuotaScope scope = execution.quotaScope();
            boolean shared = scope != null && scope.isShared();
            boolean personal = scope != null && scope.isPersonal();
            String provider = !shared && (personal || delegatedTiers.categoryOf(execution) != null) ? execution.provider() : null;
            return new FollowedAccount(true, scope != null && scope.isEvaluation(), provider);
        }).orElse(FollowedAccount.UNKNOWN);
    }


    /** 대화의 turn 이 그 실행의 일을 이을 때 쓸 계정이다. {@link #rootOf} 의 계정이다. */
    @Transactional(readOnly = true)
    public FollowedAccount accountOfRoot(Long executionId) {
        return accountOf(rootOf(executionId));
    }


    /** 그 실행이 속한 트리의 루트다. 맡은 쪽의 실행이 아니라 대화의 turn 을 따르게 한다. 모르면 null 이다. */
    @Transactional(readOnly = true)
    public Long rootOf(Long executionId) {
        return executionId == null ? null : executions.findById(executionId).map(AgentExecution::treeRootId).orElse(null);
    }


    /** 모델을 정하지 못하고 끝난 실행은 계정을 모르므로 없는 것으로 본다. */
    private Optional<AgentExecution> find(Long executionId) {
        return executionId == null ? Optional.empty()
            : executions.findById(executionId).filter(FollowedModelTiers::ranOnKnownModel);
    }


    private static boolean ranOnKnownModel(AgentExecution execution) {
        QuotaScope scope = execution.quotaScope();
        return scope != null && !scope.isEvaluation() || execution.provider() != null || execution.modelTier() != null;
    }


    /** 그 실행이 돈 범주다. null 이면 공용이다. 자기 구독이었는데 범주를 찾지 못하면 공용으로 보지 않고 거절한다. */
    private String categoryOf(AgentExecution execution) {
        QuotaScope scope = execution.quotaScope();
        boolean personal = scope != null && scope.isPersonal();
        // 단계 없이 돈 실행은 공용의 profile 기본 모델이다(DelegatedModelTiers#categoryOf)
        if (scope != null && scope.isShared() || !personal && execution.modelTier() == null) {
            return null;
        }
        return availability.categoryOfProvider(execution.provider()).orElseGet(() -> {
            if (!availability.readable()) {
                throw new ApiException(ErrorCode.MODEL_PROVIDER_UNREADABLE, "the model provider declarations are unreadable");
            }
            if (personal) {
                throw new ApiException(ErrorCode.MODEL_CATEGORY_UNAVAILABLE, "the subscription of the followed run is no longer offered");
            }
            return null;
        });
    }
}
