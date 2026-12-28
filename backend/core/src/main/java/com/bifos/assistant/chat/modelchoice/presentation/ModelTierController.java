package com.bifos.assistant.chat.modelchoice.presentation;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaReader;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 모델을 고르는 자리에 보일 단계와 범주, 오늘 공용 사용량을 준다. */
@RestController
@RequestMapping("/api/v1/chat/model-tiers")
@RequiredArgsConstructor
public class ModelTierController {

    private final CurrentUserProvider currentUser;
    private final AgentService agents;
    private final ConversationAccess access;
    private final ModelTierService modelTiers;
    private final SharedQuotaReader sharedQuotas;


    /** 고를 수 있는 단계와 범주다. 대화를 주면 그 대화가 고른 범주와 그 대화에서만 남는 「쓸 수 없음」 범주를 함께 낸다. */
    @GetMapping
    public ModelTierOptions modelTiers(@RequestParam String agentCode, @RequestParam(required = false) UUID conversationId) {
        CurrentUser user = currentUser.require();
        Agent agent = agents.requireStartable(user, agentCode);
        return modelTiers.optionsFor(user, agent, conversationId == null ? null : access.requireOwn(user, conversationId))
            .withSharedQuota(sharedQuotas.read(user, agent));
    }
}
