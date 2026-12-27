package com.bifos.assistant.chat.modelchoice.application.service;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.OfferedTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.dto.TurnModelSource;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 대화의 turn 이 어느 AI 계정과 단계로 도는지 정한다. 받을 때 계정을 정한 일의 결과는 그 계정을, 그 밖에 이미 시작한 일을 잇는 turn 은 원래 실행의 계정을 따르고, 그 밖에는 사용자가 보낸 turn 이면 대화의 범주를, 자동 turn 이면 사용자
 * 기본 범주를 읽는다(Claude 구독 설계 DECISION15).
 */
@Service
@RequiredArgsConstructor
public class TurnModels {

    private final ModelTierService modelTiers;
    private final DelegatedModelTiers delegatedTiers;
    private final FollowedModelTiers followedTiers;
    private final SharedQuotaGate quotaGate;


    /**
     * 요약과 질문 저장보다 먼저 하루 한도를 판정한다. 결과는 {@code ModelExecutionStart} 까지 들고 간다.
     *
     * @return {@link SharedQuotaGate#before} 와 같다
     * @throws com.bifos.assistant.shared.error.ApiException 다 썼고 넘길 구독이 없으면 {@code SHARED_QUOTA_EXHAUSTED}
     */
    public SharedQuotaDecision judgeQuota(CurrentUser user, Conversation conversation, Agent agent, StartKind kind, TurnModelSource source) {
        return quotaGate.before(user, agent, kind, () -> resolve(user, conversation, agent, source));
    }


    /** 이 turn 이 Hermes 에 보낼 값이다. */
    public ResolvedModelTier resolve(CurrentUser user, Conversation conversation, Agent agent, TurnModelSource source) {
        if (source.accepted() != null) {
            return followedTiers.resolveAccepted(user, conversation, agent, source.accepted(), tierOf(user, conversation, agent, source), false);
        }
        Long followed = followedOf(source);
        if (followed != null) {
            var resolved = followedTiers.resolve(user, conversation, agent, followed, tierOf(user, conversation, agent, source));
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        return source.followsConversation()
            ? modelTiers.resolve(user, conversation, agent)
            : modelTiers.resolveAutomatic(user, conversation, agent, source.tier());
    }


    /**
     * 이 turn 이 맡길 때 고를 수 있는 단계다. 이 turn 이 실제로 돌 범주에서 찾는다. 맡긴 일은 부모 실행의 범주를 따르기 때문이다.
     *
     * @param quota {@link #judgeQuota} 의 결과. 자기 구독으로 넘어갔으면 그 구독의 단계를 준다. 없으면 null 이다
     */
    public OfferedTiers offered(CurrentUser user, Conversation conversation, Agent agent, TurnModelSource source, SharedQuotaDecision quota) {
        if (quota != null && quota.switched()) {
            return delegatedTiers.offeredIn(user, conversation, new CategoryChoice(quota.model().category(), quota.model().tier()));
        }
        if (source.accepted() != null) {
            return delegatedTiers.offeredIn(user, conversation,
                new CategoryChoice(source.accepted().category(), tierOf(user, conversation, agent, source)));
        }
        Long followed = followedOf(source);
        if (followed != null) {
            var choice = followedTiers.choice(followed, tierOf(user, conversation, agent, source));
            if (choice.isPresent()) {
                return delegatedTiers.offeredIn(user, conversation, choice.get());
            }
        }
        return delegatedTiers.offeredIn(user, conversation, agent, source.followsConversation(), source.tier());
    }


    private Long followedOf(TurnModelSource source) {
        return source.followedExecutionId() == null || source.followsItself() ? source.followedExecutionId() : followedTiers.rootOf(source.followedExecutionId());
    }


    /** 이어 하는 turn 도 단계는 지금 규칙으로 정한다. */
    private ModelTier tierOf(CurrentUser user, Conversation conversation, Agent agent, TurnModelSource source) {
        return source.followsConversation()
            ? modelTiers.selectedChoice(user, conversation).tier()
            : modelTiers.automaticChoice(user, conversation, agent, source.tier()).tier();
    }
}
