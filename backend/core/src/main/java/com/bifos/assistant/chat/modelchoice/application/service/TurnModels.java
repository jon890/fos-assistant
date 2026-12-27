package com.bifos.assistant.chat.modelchoice.application.service;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.OfferedTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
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


    /** 이 turn 이 맡길 때 고를 수 있는 단계다. {@link #resolve} 와 같은 범주에서 찾는다. */
    public OfferedTiers offered(CurrentUser user, Conversation conversation, Agent agent, TurnModelSource source) {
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
