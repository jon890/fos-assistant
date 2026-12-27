package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.AgentCredentialLocks;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.agent.application.dto.PrivateAgentCreated;
import com.bifos.assistant.agent.application.port.AgentProfileCredentials;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.PersonalModelsChanged;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.dto.CredentialRewrite;
import com.bifos.assistant.subscription.config.SubscriptionProperties;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 개인 구독 토큰을 에이전트 profile 에 쓰고 지운다(Claude 구독 설계 「토큰 반영」, 스펙 REQ4, REQ11, REQ12).
 *
 * <p>에이전트 하나는 {@link AgentCredentialLocks} 의 잠금 안에서 에이전트와 주인 항목을 다시 읽고 무엇을 보낼지 정한다.
 *
 * <ul>
 * <li>비공개이고 주인의 항목이 「입력됨」 이나 「거절됨」 이면 쓴다. 대시보드 plugin 이 거절하면 도는 실행이 없을 때 지운다
 * <li>비공개이고 주인의 항목이 「지우는 중」 이면 그 에이전트에 {@code RUNNING} 실행이 없을 때만 지운다
 * <li>그 밖(공개, 주인 항목 없음)은 늘 지운다. 대시보드 plugin 은 없는 것을 지워도 성공으로 답한다
 * </ul>
 *
 * <p>주인의 모든 에이전트에서 지우기가 성공한 「지우는 중」 항목은 같은 번호일 때만 지운다. 대시보드 호출은 트랜잭션 밖에서 하고, 값과 예외
 * 메시지는 로그에 남기지 않는다. 선언을 한 번도 읽지 못했으면 아무것도 보내지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProviderCredentialReflector implements AgentProfileCredentials {

    /**
     * 토큰을 넣거나 지운 요청들이 한꺼번에 맞추는 에이전트 수의 상한이다. 요청이 겹쳐도 합쳐서 이 수를 넘지 않는다.
     *
     * <p>시간은 대부분 쓴 뒤 모델 목록을 다시 읽는 데 든다. 상한을 두지 않으면 에이전트가 많은 사용자의 저장 하나가 gateway 에 목록 조회를 한꺼번에 보낸다.
     */
    static final int OWNER_REFLECT_SLOTS = 4;

    private final ProviderCredentialStore store;
    private final ProviderCredentialRepository credentialRows;
    private final ModelProviderDeclarations declarations;
    private final HermesModelProviderCredentialClient hermes;
    private final AgentRepository agents;
    private final AgentExecutionRepository executions;
    private final ModelOptionsService modelOptions;
    private final OwnedTextCipher cipher;
    private final AgentCredentialLocks locks;
    private final BackgroundTasks backgroundTasks;
    private final SubscriptionProperties properties;
    private final AppUserRepository users;
    private final ModelSettingStore modelSettings;

    /**
     * 에이전트마다, 선언마다 profile 에 반영됐다고 확인한 토큰 번호다(Claude 구독 설계 「인증 실패를 거절로 보는 조건」 1).
     *
     * <p>대시보드 plugin 이 거절하지 않은 쓰기의 답을 받으면 에이전트 잠금 안에서 적고, 지우기가 성공하면 뺀다. Control Plane 을 다시 띄우면
     * 비어 있다가 첫 맞추기에서 채운다.
     */
    private final Map<Long, Map<String, String>> applied = new ConcurrentHashMap<>();

    private final Semaphore ownerReflects = new Semaphore(OWNER_REFLECT_SLOTS, true);


    @Override
    public <T> T locked(Long agentId, Supplier<T> work) {
        return locks.with(agentId, work);
    }


    @Override
    public void clearWhileIdle(Agent agent) {
        if (agent.runtime() != RuntimeKind.HERMES || agent.hermesProfile() == null || agent.ownerUserId() == null) {
            return;
        }
        List<ProviderCredential> items = store.read(agent.ownerUserId()).items();
        if (items.isEmpty()) {
            return;
        }
        if (executions.existsByAgentIdAndStatus(agent.id(), ExecutionStatus.RUNNING)) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "retry after the agent finishes running");
        }
        for (ProviderCredential item : items) {
            hermes.deleteCredential(agent.hermesProfile(), item.provider());
            forget(agent.id(), item.provider());
        }
        modelOptions.invalidate(agent);
    }


    /** 그 에이전트 profile 에 그 선언의 토큰이 반영됐다고 확인한 번호다. 없으면 null 이다. */
    public String appliedRevision(Long agentId, String provider) {
        return applied.getOrDefault(agentId, Map.of()).get(provider);
    }


    /**
     * 실패한 실행의 profile 에 지금 항목을 다시 쓴다(Claude 구독 설계 「실패 분류」). 그 에이전트의 잠금을 쥔 채 부른다.
     *
     * <p>맞추기와 달리 거절 답에서 사본을 지우지 않는다. 인증 실패 처리는 {@code DELETE} 를 보내지 않는다.
     */
    CredentialRewrite rewriteLocked(Long agentId, String provider) {
        Agent agent = agents.findById(agentId).orElse(null);
        if (agent == null || agent.isDeleted() || agent.runtime() != RuntimeKind.HERMES || agent.hermesProfile() == null
            || agent.visibility() != AgentVisibility.PRIVATE || agent.ownerUserId() == null) {
            return CredentialRewrite.NOT_ELIGIBLE;
        }
        Optional<ProviderCredential> credential = store.read(agent.ownerUserId()).find(provider);
        Optional<ModelProviderDeclaration> declaration = declarations.find(provider);
        if (credential.isEmpty() || !credential.get().state().usable() || declaration.isEmpty()) {
            return CredentialRewrite.NOT_ELIGIBLE;
        }
        if (!declaration.get().installable()) {
            return CredentialRewrite.NOT_WRITTEN;
        }
        try {
            Optional<String> value = cipher.open(credential.get().keyId(), KeyOwner.user(agent.ownerUserId()),
                ProviderCredentialService.aad(agent.ownerUserId(), provider), credential.get().sealed());
            if (value.isEmpty()) {
                return CredentialRewrite.NOT_WRITTEN;
            }
            ModelProviderCredentialWrite answer = put(agent, declaration.get(), value.get(), credential.get().revision());
            if (answer.refused()) {
                log.warn("실패 뒤 다시 쓰기를 대시보드 plugin 이 거절했다 agent={} provider={} reason={}", agentId, provider, answer.reason());
                return CredentialRewrite.NOT_WRITTEN;
            }
            remember(agentId, provider, credential.get().revision());
            if (answer.changed()) {
                modelOptions.invalidate(agent);
                return CredentialRewrite.CHANGED;
            }
            return CredentialRewrite.UNCHANGED;
        } catch (RuntimeException ex) {
            log.warn("실패 뒤 개인 구독 토큰을 다시 쓰지 못했다 agent={} provider={} kind={}", agentId, provider, ex.getClass().getSimpleName());
            return CredentialRewrite.NOT_WRITTEN;
        }
    }


    private void remember(Long agentId, String provider, String revision) {
        applied.computeIfAbsent(agentId, id -> new ConcurrentHashMap<>()).put(provider, revision);
    }


    private void forget(Long agentId, String provider) {
        Map<String, String> byProvider = applied.get(agentId);
        if (byProvider != null) {
            byProvider.remove(provider);
        }
    }


    @TransactionalEventListener
    public void onPrivateAgentCreated(PrivateAgentCreated event) {
        backgroundTasks.start("subscription-credential-new-agent", () -> {
            try {
                locks.with(event.agentId(), () -> {
                    reflectNewAgent(event.agentId());
                    return null;
                });
            } catch (RuntimeException ex) {
                log.warn("새 에이전트에 개인 구독 토큰을 반영하지 못했다 agent={} kind={}", event.agentId(), ex.getClass().getSimpleName());
            }
        });
    }


    private void reflectNewAgent(Long agentId) {
        Agent agent = agents.findById(agentId).orElse(null);
        if (agent == null || agent.isDeleted() || agent.visibility() != AgentVisibility.PRIVATE || agent.ownerUserId() == null) {
            return;
        }
        for (ProviderCredential item : store.read(agent.ownerUserId()).items()) {
            if (item.state().usable()) {
                declarations.find(item.provider()).ifPresent(declaration -> reflectLocked(agentId, item.provider(), declaration));
            }
        }
    }


    /**
     * 에이전트 하나, 선언 하나를 맞춘 결과와 그때 잠금 안에서 읽은 주인 항목의 번호다. 항목이 없었으면 번호는 null 이다.
     *
     * <p>「지우는 중」 항목의 마무리는 이 번호가 마무리할 항목과 같은 결과만 센다. 맞추기 도중 새 토큰을 넣었다 다시 지우면 옛 지우기 결과로 새 항목을
     * 마무리하지 않게 한다(rule-68).
     */
    private record Result(Outcome outcome, String revision) {
    }

    /** 에이전트 하나, 선언 하나를 맞춘 결과다. */
    private enum Outcome {
        /** 토큰을 썼거나 이미 같았다. */
        WRITTEN,
        /** 사본을 지웠다(없었던 것 포함). */
        DELETED,
        /** profile 이 없거나 지운 에이전트라 할 일이 없다. */
        NOT_APPLICABLE,
        /** 도는 실행이 있어 지우기를 미뤘거나, 플러그인 원본이 없어 쓰지 않았다. */
        DEFERRED,
        /** 대시보드를 부르지 못했거나 토큰을 풀지 못했다. 다음 주기가 다시 한다. */
        FAILED
    }


    /** 기동을 늦추지 않게 백그라운드에서 한 번 맞춘다. 검사에서는 설정으로 끄고 {@link #reconcileAll} 을 직접 부른다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (properties.reconcileOnStart()) {
            backgroundTasks.start("subscription-credential-reconcile", this::reconcileAll);
        }
    }


    /** 10분마다 돈다. 검사에서는 {@code -} 로 끈다. */
    @Scheduled(cron = "${assistant.subscription.reconcile-cron}")
    public void runScheduled() {
        reconcileAll();
    }


    /** 지우지 않은 모든 에이전트를 있어야 할 상태로 맞추고, 사본을 모두 지운 「지우는 중」 항목을 지운다. */
    public void reconcileAll() {
        Optional<List<ModelProviderDeclaration>> current = declarations.current();
        if (current.isEmpty()) {
            return;
        }
        Map<Long, Map<String, Result>> outcomes = new HashMap<>();
        Set<Long> owners = new LinkedHashSet<>(credentialRows.findUserIdsWithCredentials());
        Map<String, ModelProviderDeclaration> providers = providers(current.get(), owners);
        for (Agent agent : agents.findByDeletedAtIsNullOrderByCodeAsc()) {
            reflect(agent.id(), providers, outcomes);
        }
        for (Long owner : owners) {
            try {
                finishRemovals(owner, outcomes);
            } catch (RuntimeException ex) {
                log.warn("지우는 중인 개인 구독 토큰 항목을 마무리하지 못했다 user={} kind={}", owner, ex.getClass().getSimpleName());
            }
        }
        long failed = outcomes.values().stream().flatMap(map -> map.values().stream()).filter(result -> result.outcome() == Outcome.FAILED).count();
        if (failed > 0) {
            log.warn("개인 구독 토큰 맞추기에서 반영하지 못한 profile 이 있다 failed={}", failed);
        }
    }


    /** 단계의 모델이 바뀌면 다음 주기를 기다리지 않고 그 그룹의 토큰을 다시 맞춘다. 새 모델에 바로 사진을 보낼 수 있게 한다. */
    @EventListener
    public void onPersonalModelsChanged(PersonalModelsChanged event) {
        backgroundTasks.start("subscription-credential-models-changed", () -> {
            Set<Long> owners = new HashSet<>(credentialRows.findUserIdsWithCredentials());
            for (AppUser member : users.findByGroupIdOrderByIdAsc(event.groupId())) {
                if (!owners.contains(member.id())) {
                    continue;
                }
                try {
                    reflectOwner(member.id());
                } catch (RuntimeException ex) {
                    log.warn("단계의 모델이 바뀐 뒤 개인 구독 토큰을 맞추지 못했다 user={} kind={}", member.id(), ex.getClass().getSimpleName());
                }
            }
        });
    }


    /**
     * 그 사용자가 주인인 에이전트를 모두 맞추고 끝나기를 기다린다. 토큰을 넣거나 지운 직후에 부른다.
     *
     * <p>서로 다른 에이전트는 {@link #OWNER_REFLECT_SLOTS} 까지 함께 맞춘다. 같은 에이전트는 {@link AgentCredentialLocks} 의 잠금으로 차례를 지킨다.
     * 겹친 저장과 지우기는 저마다 잠금 안에서 지금 항목을 다시 읽으므로, 어느 쪽이 나중에 돌아도 마지막에 커밋한 상태를 보낸다.
     */
    public void reflectOwner(Long userId) {
        Optional<List<ModelProviderDeclaration>> current = declarations.current();
        if (current.isEmpty()) {
            return;
        }
        Map<Long, Map<String, Result>> outcomes = new ConcurrentHashMap<>();
        Map<String, ModelProviderDeclaration> providers = providers(current.get(), List.of(userId));
        List<Thread> workers = new ArrayList<>();
        for (Agent agent : agents.findByOwnerUserIdAndDeletedAtIsNullOrderByIdAsc(userId)) {
            workers.add(backgroundTasks.start("subscription-credential-reflect-" + agent.id(), () -> reflectInSlot(agent.id(), providers, outcomes)));
        }
        try {
            for (Thread worker : workers) {
                worker.join();
            }
        } catch (InterruptedException ex) {
            // 띄운 일은 끝까지 돈다. 「지우는 중」 항목의 마무리는 다음 맞추기가 한다.
            Thread.currentThread().interrupt();
            return;
        }
        finishRemovals(userId, outcomes);
    }


    private void reflectInSlot(Long agentId, Map<String, ModelProviderDeclaration> providers, Map<Long, Map<String, Result>> outcomes) {
        ownerReflects.acquireUninterruptibly();
        try {
            reflect(agentId, providers, outcomes);
        } catch (RuntimeException ex) {
            // 결과를 남기지 않으므로 「지우는 중」 항목은 마무리되지 않고 다음 맞추기가 다시 한다.
            log.warn("개인 구독 토큰을 profile 에 맞추지 못했다 agent={} kind={}", agentId, ex.getClass().getSimpleName());
        } finally {
            ownerReflects.release();
        }
    }


    /**
     * 맞출 provider 와 그 선언이다. 지금 선언 모두에, 그 사용자들의 항목 가운데 선언이 사라진 provider 를 선언 없이(null) 더한다. 선언이 사라진
     * 「지우는 중」 항목도 대시보드 plugin 이 쓸 때 남긴 표식으로 사본을 지우고 마무리한다.
     */
    private Map<String, ModelProviderDeclaration> providers(List<ModelProviderDeclaration> current, Iterable<Long> owners) {
        Map<String, ModelProviderDeclaration> result = new LinkedHashMap<>();
        current.forEach(declaration -> result.put(declaration.id(), declaration));
        for (Long owner : owners) {
            try {
                store.read(owner).items().forEach(item -> result.putIfAbsent(item.provider(), null));
            } catch (RuntimeException ex) {
                log.warn("개인 구독 토큰 항목을 읽지 못해 그 사용자의 선언 없는 항목은 이번에 건너뛴다 user={} kind={}", owner, ex.getClass().getSimpleName());
            }
        }
        return result;
    }


    private void reflect(Long agentId, Map<String, ModelProviderDeclaration> providers, Map<Long, Map<String, Result>> outcomes) {
        providers.forEach((provider, declaration) -> {
            Result result = locks.with(agentId, () -> reflectLocked(agentId, provider, declaration));
            outcomes.computeIfAbsent(agentId, id -> new HashMap<>()).put(provider, result);
        });
    }


    /** 잠금 안에서 에이전트와 주인 항목을 다시 읽고 보낸다. 선언이 사라진 provider({@code declaration} 이 null)는 「지우는 중」 항목의 사본만 지운다. */
    private Result reflectLocked(Long agentId, String provider, ModelProviderDeclaration declaration) {
        Agent agent = agents.findById(agentId).orElse(null);
        if (agent == null || agent.isDeleted() || agent.runtime() != RuntimeKind.HERMES || agent.hermesProfile() == null) {
            return new Result(Outcome.NOT_APPLICABLE, null);
        }
        String revision = null;
        try {
            Optional<ProviderCredential> owned = agent.ownerUserId() == null
                ? Optional.empty()
                : store.read(agent.ownerUserId()).find(provider);
            revision = owned.map(ProviderCredential::revision).orElse(null);
            if (declaration == null) {
                return new Result(owned.filter(item -> item.state() == CredentialState.REMOVING).isPresent()
                    ? deleteWhenIdle(agent, provider)
                    : Outcome.NOT_APPLICABLE, revision);
            }
            Optional<ProviderCredential> credential = agent.visibility() == AgentVisibility.PRIVATE ? owned : Optional.empty();
            if (credential.isPresent() && credential.get().state().usable()) {
                return new Result(write(agent, declaration, credential.get()), revision);
            }
            if (credential.isPresent()) {
                return new Result(deleteWhenIdle(agent, provider), revision);
            }
            hermes.deleteCredential(agent.hermesProfile(), provider);
            forget(agentId, provider);
            return new Result(Outcome.DELETED, revision);
        } catch (ApiException ex) {
            // 대시보드 plugin 의 거절(관리 표식 없음 같은)이 운영 로그에 보이게 남긴다. 메시지는 값을 담을 수 있어 오류 코드만 적는다.
            log.warn("개인 구독 토큰을 profile 에 반영하지 못했다 agent={} provider={} code={}", agentId, provider, ex.code());
            return new Result(Outcome.FAILED, revision);
        } catch (RuntimeException ex) {
            // 한 사용자의 깨진 항목이 나머지 에이전트의 맞추기를 멈추지 않게 한다. 메시지는 값을 담을 수 있어 종류만 남긴다.
            log.warn("개인 구독 토큰을 profile 에 반영하지 못했다 agent={} provider={} kind={}", agentId, provider, ex.getClass().getSimpleName());
            return new Result(Outcome.FAILED, revision);
        }
    }


    private Outcome write(Agent agent, ModelProviderDeclaration declaration, ProviderCredential credential) {
        if (!declaration.installable()) {
            return Outcome.DEFERRED;
        }
        Optional<String> value;
        try {
            value = cipher.open(credential.keyId(), KeyOwner.user(agent.ownerUserId()),
                ProviderCredentialService.aad(agent.ownerUserId(), declaration.id()), credential.sealed());
        } catch (RuntimeException ex) {
            log.warn("개인 구독 토큰을 풀지 못해 쓰지 않는다 agent={} provider={} kind={}", agent.id(), declaration.id(), ex.getClass().getSimpleName());
            return Outcome.FAILED;
        }
        if (value.isEmpty()) {
            log.warn("개인 구독 토큰을 풀지 못해 쓰지 않는다 agent={} provider={}", agent.id(), declaration.id());
            return Outcome.FAILED;
        }
        ModelProviderCredentialWrite answer = put(agent, declaration, value.get(), credential.revision());
        if (answer.refused()) {
            log.warn("대시보드 plugin 이 개인 구독 토큰 쓰기를 거절했다 agent={} provider={} reason={}", agent.id(), declaration.id(), answer.reason());
            deleteWhenIdle(agent, declaration.id());
            return Outcome.DEFERRED;
        }
        remember(agent.id(), declaration.id(), credential.revision());
        if (answer.changed()) {
            log.info("개인 구독 토큰을 profile 에 썼다 agent={} provider={} revision={}", agent.id(), declaration.id(), credential.revision());
            // 다시 읽기 간격 안이어도 바로 다시 읽어야 이 대화들에 범주가 보인다.
            modelOptions.invalidate(agent);
        }
        return Outcome.WRITTEN;
    }


    /** 선언이 모델 목록 칸을 내면 단계가 쓰는 모델도 함께 보낸다. 그 칸이 없는 옛 plugin 은 모르는 칸이 든 요청을 거절한다. */
    private ModelProviderCredentialWrite put(Agent agent, ModelProviderDeclaration declaration, String value, String revision) {
        if (declaration.catalog() == null) {
            return hermes.putCredential(agent.hermesProfile(), declaration.id(), value, revision);
        }
        return hermes.putCredential(
            agent.hermesProfile(), declaration.id(), value, revision, tierModels(agent.ownerUserId(), declaration.id()));
    }


    /** 주인의 그룹이 그 범주의 단계에 정한 모델이다. */
    private List<String> tierModels(Long ownerUserId, String provider) {
        ModelSetting.PersonalCategory category = users.findById(ownerUserId)
            .map(owner -> modelSettings.read(owner.groupId()).personal().get(provider))
            .orElse(null);
        return category == null
            ? List.of()
            : category.tiers().stream().map(ModelSetting.Stop::model).filter(Objects::nonNull).distinct().toList();
    }


    private Outcome deleteWhenIdle(Agent agent, String provider) {
        if (executions.existsByAgentIdAndStatus(agent.id(), ExecutionStatus.RUNNING)) {
            return Outcome.DEFERRED;
        }
        hermes.deleteCredential(agent.hermesProfile(), provider);
        forget(agent.id(), provider);
        return Outcome.DELETED;
    }


    /** 이번에 본 주인의 에이전트 모두에서 같은 번호로 지우기가 끝난 「지우는 중」 항목을 지운다. 이번에 보지 못한 에이전트가 있으면 다음 주기로 미룬다. */
    private void finishRemovals(Long ownerId, Map<Long, Map<String, Result>> outcomes) {
        List<ProviderCredential> removing = store.read(ownerId).items().stream()
            .filter(item -> item.state() == CredentialState.REMOVING)
            .toList();
        if (removing.isEmpty()) {
            return;
        }
        List<Agent> owned = agents.findByOwnerUserIdAndDeletedAtIsNullOrderByIdAsc(ownerId);
        for (ProviderCredential item : removing) {
            boolean done = owned.stream().allMatch(agent -> {
                Result result = outcomes.getOrDefault(agent.id(), Map.of()).get(item.provider());
                return result != null && (result.outcome() == Outcome.NOT_APPLICABLE
                    || result.outcome() == Outcome.DELETED && item.revision().equals(result.revision()));
            });
            if (done && store.removeIfRemoving(ownerId, item.provider(), item.revision())) {
                log.info("개인 구독 토큰의 profile 사본을 모두 지워 항목을 지웠다 user={} provider={}", ownerId, item.provider());
            }
        }
    }
}
