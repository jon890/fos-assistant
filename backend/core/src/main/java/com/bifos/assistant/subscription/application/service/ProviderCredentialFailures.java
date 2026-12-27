package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.AgentCredentialLocks;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.subscription.application.dto.CredentialRewrite;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 개인 구독 범주 실행이 실패한 뒤 토큰 상태와 알림을 다룬다(Claude 구독 설계 「실패 분류」, 「인증 실패를 거절로 보는 조건」).
 *
 * <p>모든 판단은 그 에이전트의 잠금({@link AgentCredentialLocks}) 안에서 다시 읽은 값으로 한다. 사용자 행 잠금은 그 안에서 짧게 쥔다(「메모리 잠금,
 * 그다음 행 잠금」). 토큰 사본은 지우지 않는다. 자격을 잃은 profile 의 사본은 맞추기 주기가 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProviderCredentialFailures implements PersonalCredentialFailures {

    private final ProviderCredentialReflector reflector;
    private final ProviderCredentialStore store;
    private final CredentialOwnerNotices ownerNotices;
    private final ProviderCredentialNotices notices;
    private final AgentCredentialLocks locks;
    private final AgentRepository agents;
    private final ModelProviderDeclarations declarations;

    /**
     * 관리자 알림의 「읽지 않은 것이 있는가」 확인부터 커밋까지를 에이전트와 상관없이 한 줄로 세운다. 서로 다른 에이전트의 실패가 겹쳐도 알림이
     * 하나만 남게 한다. Control Plane 한 대 전제다. 잠금 차례는 에이전트 잠금, 이 잠금, 행 잠금이다.
     */
    private final Object adminNoticeLock = new Object();


    @Override
    public String appliedRevision(Long agentId, String declarationId) {
        return reflector.appliedRevision(agentId, declarationId);
    }


    @Override
    public void authFailed(Long agentId, String declarationId, String revisionAtStart) {
        if (revisionAtStart == null) {
            // 다시 띄운 뒤 아직 맞추지 않았거나 새 값이 profile 에 쓰이기 전에 시작한 실행이다. 그 실행이 쓴 토큰을 알 수 없다
            return;
        }
        locks.with(agentId, () -> {
            Long owner = agents.findById(agentId).map(Agent::ownerUserId).orElse(null);
            Optional<ProviderCredential> item = owner == null ? Optional.empty() : store.read(owner).find(declarationId);
            if (item.isEmpty() || item.get().state() != CredentialState.ACTIVE || !revisionAtStart.equals(item.get().revision())) {
                return null;
            }
            // 같은 번호의 값이 이미 있다고 확인했을 때만 거절로 본다. 고쳐 썼으면 줄이 어긋났던 것이다(설계 DECISION9)
            if (reflector.rewriteLocked(agentId, declarationId) != CredentialRewrite.UNCHANGED) {
                return null;
            }
            declarations.find(declarationId).ifPresent(declaration -> {
                if (store.markRejected(owner, declarationId, revisionAtStart,
                    ownerNotices.rejected(rejectedTitle(declaration), rejectedBody(declaration)))) {
                    log.info("개인 구독 토큰을 거절됨으로 바꿨다 user={} provider={} revision={}", owner, declarationId, revisionAtStart);
                }
            });
            return null;
        });
    }


    @Override
    public UnavailableOutcome unavailable(Long agentId, String declarationId) {
        return locks.with(agentId, () -> {
            CredentialRewrite rewrite = reflector.rewriteLocked(agentId, declarationId);
            if (rewrite == CredentialRewrite.NOT_ELIGIBLE) {
                return UnavailableOutcome.NONE;
            }
            if (rewrite == CredentialRewrite.CHANGED) {
                // 토큰이나 provider 플러그인이 profile 에 없었던 것이라 다음 실행부터 돈다
                return UnavailableOutcome.REPAIRED;
            }
            Agent agent = agents.findById(agentId).orElse(null);
            Optional<ModelProviderDeclaration> declaration = declarations.find(declarationId);
            if (agent == null || agent.ownerUserId() == null || declaration.isEmpty()) {
                return UnavailableOutcome.NONE;
            }
            synchronized (adminNoticeLock) {
                return notices.unavailable(agent.ownerUserId(), declaration.get()) ? UnavailableOutcome.NOTIFIED : UnavailableOutcome.NONE;
            }
        });
    }


    @Override
    public void modelRejected(Long agentId, String declarationId, String model, ModelTier tier) {
        Long owner = agents.findById(agentId).map(Agent::ownerUserId).orElse(null);
        if (owner == null) {
            return;
        }
        declarations.find(declarationId).ifPresent(declaration -> {
            synchronized (adminNoticeLock) {
                notices.modelRejected(owner, declaration, model, tier);
            }
        });
    }


    private static String rejectedTitle(ModelProviderDeclaration declaration) {
        return declaration.providerLabel() + " 토큰을 다시 넣어 주세요";
    }


    private static NoticeBody rejectedBody(ModelProviderDeclaration declaration) {
        return NoticeBody.sentence(declaration.providerLabel() + " 토큰이 끝났거나 맞지 않아요. 설정의 AI 구독에서 다시 넣어 주세요.",
            declaration.providerLabel() + " 토큰이 끝났거나 맞지 않아. 설정의 AI 구독에서 다시 넣어 줘.");
    }
}
