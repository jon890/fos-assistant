package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.modelchoice.application.dto.FollowedAccount;
import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.NativeResultView;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnDelivery;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryAttemptRef;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryInput;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.delivery.domain.ResultAlreadyDeliveredException;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.context.config.ContextProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 저장된 결과를 자동 turn 이나 다시 전달 turn 으로 전한다. */
@Component
@Slf4j
@RequiredArgsConstructor
class ChatDeliveryTurns {
    private final ConversationWriter conversationWriter;
    private final ConversationAccess access;
    private final ChatMessageRepository messages;
    private final AgentService agents;
    private final AgentExecutionRepository executionRepository;
    private final ExecutionDeliveryWriter deliveryWriter;
    private final TurnCancellation turns;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final List<AutoTurnResultSource> resultSources;
    private final ResultDeliveryRecorder resultDeliveries;
    private final ContextProperties contextProperties;
    private final ChatTurnRunner chatTurnRunner;
    private final ChatTurnRouting chatTurnRouting;
    private final ChatDeliveryInput chatDeliveryInput;
    private final DeliveredStarts deliveredStarts;
    private final FollowedModelTiers followedTiers;


    /**
     * 아직 전하지 않은 끝난 위임 결과와 승인한 동작의 결과를 모아 사용자의 질문 없이 turn 하나를 돌린다(ADR-040,
     * ADR-050).
     *
     * <p>부르는 쪽이 그 대화의 turn 잠금을 이미 잡았다. 잠금을 잡기 전에 읽은 목록은 다른 자동 turn 이 이미 전했을 수
     * 있어 여기서 다시 읽는다. 비었으면 아무것도 남기지 않고 돌아간다.
     *
     * <p>위임 결과는 알림 줄을 만들지 않고 결과 답 하나로 전한다(multi-task-card 스펙 DECISION24, 설계 DECISION16). 그 밖의 결과는 결과마다 알림 줄
     * 한 줄이고, 알림 줄 글이 없는 결과(일의 결과 답)는 줄을 만들지 않는다. 따로 전하는 출처의 결과가 있으면 그 결과 하나만 이 turn 에 넣는다. 사람이 시작한 일의
     * 결과와 사람이 없는 실행의 결과, 따를 AI 계정이 다른 결과는 한 turn 에 섞지 않는다. 알림 줄 저장, 결과마다 전했다는 표시, 자동 turn 수
     * 증가, 전달 묶음과 항목과 첫 시도 저장은 한 트랜잭션이다(ADR-075). 그 뒤 Hermes 가 실패해도 같은
     * 결과로 다시 깨우지 않는다. 같은 실패를 되풀이하지 않기 위해서다. 실패는 시도에 남기고 예외로 올라간다.
     *
     * @param owner 대화 주인. 요청이 없으므로 부르는 쪽이 사용자 행으로 만든다
     * @param onEvent 알림 줄, {@code started}, 답 조각, {@code done} 이나 {@code stopped} 를 받는다
     * @param onDeferred 사람이 시작한 일이나 첫 결과와 AI 계정이 같은 일의 결과를 먼저 전하느라 다음 turn 으로 미룬 결과를 받는다. 이 turn 이 실패해도 부르는 쪽이 알게 전하기 전에 부른다
     */
    Optional<ChatTurn> runDelegationResults(
        CurrentUser owner, Long conversationId, TurnHandle handle, Consumer<ChatEvent> onEvent, Consumer<Set<DeliveryItemRef>> onDeferred) {
        List<AgentExecution> results = executionRepository.findUndeliveredResults(conversationId);
        List<AutoTurnDelivery> deliveries = new ArrayList<>();
        List<AutoTurnResult> extras = new ArrayList<>();
        Long workId = null;
        // 따로 전하는 출처(일의 결과 답)가 결과를 내면 그 결과 하나만 혼자 한 turn 으로 전한다. 나머지는 이 turn 이 닫힌 뒤 다음 turn 이 연다.
        Optional<AutoTurnDelivery> separate = firstSeparate(conversationId, extras);
        if (separate.isPresent()) {
            results = List.of();
            deliveries.add(separate.get());
            workId = separate.get().source().workIdOf(separate.get().keys().getFirst());
        } else {
            // 승인한 동작의 결과처럼 다른 패키지가 가진 결과를 같은 turn 에 모은다. 위임 결과가 없어도 돈다.
            Map<AutoTurnResultSource, List<AutoTurnResult>> found = new LinkedHashMap<>();
            resultSources.stream().filter(source -> !source.separate())
                .forEach(source -> found.put(source, source.undelivered(conversationId)));
            // 사람이 없는 실행의 결과가 섞이면 이 turn 도 사람이 없는 실행이 되어 할 일 끝내기의 제한과 확인 카드가 빠진다. 사람이 시작한 일의 결과만 먼저
            // 전하고 나머지는 이 turn 이 닫힌 뒤 다음 turn 이 전한다.
            List<AgentExecution> attended = results.stream().filter(result -> !fromUnattended(List.of(result), List.of())).toList();
            Set<DeliveryItemRef> deferred = new LinkedHashSet<>();
            if (!attended.isEmpty() || found.values().stream().flatMap(List::stream).anyMatch(extra -> !extra.unattended())) {
                results = keep(results, attended::contains, found, extra -> !extra.unattended(), deferred);
            }
            // 한 turn 은 AI 계정 하나로 돈다. 첫 결과와 따를 계정이 같은 것만 전하고 나머지는 다음 turn 이 전한다(usage-daily-quota 설계 "시작 종류")
            Set<FollowedAccount> accounts = new LinkedHashSet<>();
            results.forEach(result -> accounts.add(accountOf(result)));
            found.values().forEach(its -> its.forEach(extra -> accounts.add(accountOf(extra))));
            if (accounts.size() > 1) {
                FollowedAccount first = accounts.iterator().next();
                results = keep(results, result -> accountOf(result).equals(first), found, extra -> accountOf(extra).equals(first), deferred);
            }
            if (!deferred.isEmpty()) {
                onDeferred.accept(deferred);
            }
            found.forEach((source, its) -> {
                if (!its.isEmpty()) {
                    extras.addAll(its);
                    deliveries.add(new AutoTurnDelivery(source, its.stream().map(AutoTurnResult::key).toList()));
                }
            });
        }
        if (results.isEmpty() && extras.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, Agent> resultAgents = chatDeliveryInput.resultAgentsOf(results);
        List<String> notices = new ArrayList<>();
        extras.stream().map(AutoTurnResult::notice).filter(Objects::nonNull).forEach(notices::add);
        DeliveryInput delivery = chatDeliveryInput.deliveryInput(
            results,
            resultAgents,
            chatDeliveryInput.externalAgentsOf(resultAgents),
            extras,
            clock.instant(),
            contextProperties.resultStaleAfter());
        String input = delivery.input() + startsSection(owner, conversationId, itemsOf(results, deliveries));
        Routed routed = chatTurnRouting.route(owner, conversationId, input, null, List.of());
        DeliveryAttemptRef attempt = recordDelivery(
            routed.conversation(), results, notices, deliveries, extras, workId, onEvent);
        return Optional.of(runDeliveryTurn(
            owner,
            routed,
            input,
            new TurnIntent.DelegationResults(attempt, false, delivery.items(), fromUnattended(results, extras), delivery.memoryReadOnly(),
                delivery.fromUnattendedWork(), delivery.viewOnly(), delivery.evaluation(), inCheckSpot(routed), delivery.followedExecutionId(), delivery.accepted()),
            handle,
            onEvent));
    }


    /** 이번 turn 에 전할 결과만 남긴다. 뺀 결과는 {@code deferred} 에 더한다. {@code found} 는 그 자리에서 바꾼다. */
    private static List<AgentExecution> keep(List<AgentExecution> results, Predicate<AgentExecution> result,
        Map<AutoTurnResultSource, List<AutoTurnResult>> found, Predicate<AutoTurnResult> extra, Set<DeliveryItemRef> deferred) {
        results.stream().filter(result.negate()).map(ChatDeliveryTurns::itemOf).forEach(deferred::add);
        found.replaceAll((source, its) -> {
            its.stream().filter(extra.negate()).forEach(it -> deferred.add(new DeliveryItemRef(source.source(), it.key())));
            return its.stream().filter(extra).toList();
        });
        return results.stream().filter(result).toList();
    }


    /** 맡은 쪽이 아니라 일을 맡긴 turn 의 계정이다. 맡긴 답이 없는 스킬 실행은 그 실행 자신이다. */
    private FollowedAccount accountOf(AgentExecution result) {
        return followedTiers.accountOfRoot(result.treeRootId());
    }


    private FollowedAccount accountOf(AutoTurnResult result) {
        return followedTiers.accountOfRoot(result.followedExecutionId());
    }


    private static DeliveryItemRef itemOf(AgentExecution result) {
        return new DeliveryItemRef(ResultDeliveryRecorder.DELEGATION_SOURCE, String.valueOf(result.id()));
    }


    /** 묶음에 넣을 결과들이다. 위임 결과가 먼저이고 그 뒤로 결과를 낸 쪽의 순서대로다. */
    private static List<DeliveryItemRef> itemsOf(List<AgentExecution> results, List<AutoTurnDelivery> deliveries) {
        List<DeliveryItemRef> items = new ArrayList<>();
        results.stream().map(ChatDeliveryTurns::itemOf).forEach(items::add);
        deliveries.forEach(delivery -> delivery.keys()
            .forEach(key -> items.add(new DeliveryItemRef(delivery.source().source(), key))));
        return items;
    }


    /** 할 일에서 시작한 일의 결과면 끝낼 할 일을 알리는 구역이다. 찾지 못해도 결과는 그대로 전한다. */
    private String startsSection(CurrentUser owner, Long conversationId, List<DeliveryItemRef> items) {
        try {
            return deliveredStarts.sectionOf(owner.id(), conversationId, items);
        } catch (RuntimeException ex) {
            log.warn("결과를 시작한 할 일을 찾지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            return "";
        }
    }


    /** 먼저 살펴보기의 점검 자리인가. 그 자리의 답은 기본 대화에 새 결과 메시지로 남아 앞 답을 다시 쓰면 안 된다. */
    private static boolean inCheckSpot(Routed routed) {
        return routed.conversation().purpose() == ConversationPurpose.CHECK_RUN;
    }


    /** 따로 전하는 출처 가운데 전하지 않은 결과가 있는 첫 출처의 첫 결과다. 찾으면 그 결과를 {@code extras} 에 더한다. */
    private Optional<AutoTurnDelivery> firstSeparate(Long conversationId, List<AutoTurnResult> extras) {
        for (AutoTurnResultSource source : resultSources) {
            if (!source.separate()) {
                continue;
            }
            List<AutoTurnResult> found = source.undelivered(conversationId);
            if (!found.isEmpty()) {
                extras.add(found.getFirst());
                return Optional.of(new AutoTurnDelivery(source, List.of(found.getFirst().key())));
            }
        }
        return Optional.empty();
    }


    /**
     * 전할 위임 결과 가운데 사람이 없는 트리(예약 작업, 먼저 살펴보기)가 낸 것이 있는가. 있으면 결과를 전하는 turn 도 사람이 없는
     * 실행이다. 다른 출처의 결과는 그 결과가 사람이 없는 실행에서 나왔다고 밝힌 것만 센다. 승인한 동작의 결과는 사람이 승인한 뒤라
     * 밝히지 않는다.
     */
    private boolean fromUnattended(List<AgentExecution> results, List<AutoTurnResult> extras) {
        if (extras.stream().anyMatch(AutoTurnResult::unattended)) {
            return true;
        }
        List<Long> roots = results.stream().map(AgentExecution::treeRootId).distinct().toList();
        return !roots.isEmpty() && executionRepository.countUnattendedIn(roots) > 0;
    }


    /**
     * 저장된 결과만 다시 읽어 전달 묶음 하나를 부모에 다시 넘긴다(ADR-075). 자식 실행과 커넥터 호출은 다시 하지 않는다.
     *
     * <p>대화, 묶음, 상태, 에이전트를 잠금 전에 본다. 잠금 전에 본 상태는 빠른 거절일 뿐이다. 잠금을 연 뒤 항목의 결과를
     * 다시 읽고, 묶음을 조건부 update 로 {@code DELIVERING} 으로 바꾸는 것과 알림 줄과 새 시도를 한 트랜잭션에 적는다.
     * 활성 시도를 하나로 지키는 것은 그 update 다.
     *
     * <p>사람이 요청한 turn 이라 자동 turn 수를 0 으로 돌린다. 사건은 요청한 창에만 간다.
     *
     * @param onEvent 알림 줄, {@code started}, 답 조각, {@code done} 이나 {@code stopped} 를 받는다
     * @throws ApiException {@code CONVERSATION_NOT_FOUND}, {@code DELIVERY_NOT_FOUND}, {@code DELIVERY_NOT_RETRYABLE},
     * {@code AGENT_NOT_FOUND}, {@code AGENT_DISABLED}, {@code CONVERSATION_BUSY}, {@code USER_BUSY}. 이 예외들은 묶음을
     * 바꾸지 않는다
     */
    void retryDelivery(CurrentUser user, Long conversationId, Long deliveryId, Consumer<ChatEvent> onEvent) {
        Conversation conversation = access.requireOwn(user, conversationId);
        if (!resultDeliveries.require(conversation.id(), deliveryId).status().retryable()) {
            throw ResultDeliveryRecorder.notRetryable();
        }
        Agent agent = agents.requireById(conversation.agentId());
        if (agent.isDeleted() || !agent.isReadableBy(user.id())) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
        }
        if (!agent.enabled()) {
            throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
        }

        // 사용자 실행 한도에 닿으면 USER_BUSY 가 그대로 올라간다. 묶음을 바꾸지 않고 다시 시도를 예약하지 않는다.
        TurnHandle handle = turns.open(user.id(), conversation.id());
        try {
            List<DeliveryItemRef> items = resultDeliveries.itemsOf(deliveryId);
            DeliveryInput delivery = chatDeliveryInput.retryInput(user, conversation.id(), items);
            String input = delivery.input() + startsSection(user, conversation.id(), items);
            Routed routed = chatTurnRouting.route(user, conversation.id(), input, null, List.of());
            if (!routed.agent().isReadableBy(user.id())) {
                throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
            }
            DeliveryAttemptRef attempt = recordRetry(routed.conversation(), deliveryId, onEvent);
            runDeliveryTurn(
                user,
                routed,
                input,
                // 다시 전하는 답도 같은 결과를 읽으므로 처음 전한 답과 같이 보기만 한다. 단추는 결과를 다시 보자는 뜻이지 쓰기를 고른 것이 아니다
                new TurnIntent.DelegationResults(attempt, true, delivery.items(), false, delivery.memoryReadOnly(), delivery.fromUnattendedWork(),
                    delivery.viewOnly(), delivery.evaluation(), inCheckSpot(routed), delivery.followedExecutionId(), delivery.accepted()),
                handle,
                onEvent);
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 다시 전달을 시작한다. 알림 줄 저장, 묶음을 {@code DELIVERING} 으로 바꾸고 마지막 시도 칸을 새 시도로 덮는 조건부
     * update, 자동 turn 수 초기화를 한 트랜잭션에 적고 새 시도를 돌려준다. 커밋한 뒤 알림 줄의 {@code system} 사건을 낸다.
     *
     * <p>그 사이 다른 요청이 묶음을 먼저 바꿨으면 {@code DELIVERY_NOT_RETRYABLE} 로 되돌아가 알림 줄도 시도도 남지 않는다.
     */
    DeliveryAttemptRef recordRetry(Conversation conversation, Long deliveryId, Consumer<ChatEvent> onEvent) {
        record Saved(ChatMessage line, DeliveryAttemptRef attempt) {
        }
        Saved saved = transactions.execute(status -> {
            Instant now = Instant.now(clock);
            ChatMessage line = messages.save(ChatMessage.fromSystem(conversation.id(), ChatService.RETRY_NOTICE, now));
            DeliveryAttemptRef attempt = resultDeliveries.claimRetry(deliveryId, line.id(), now);
            // 사람이 요청한 turn 이라 사용자의 질문 없이 연 turn 의 수를 새로 센다.
            conversationWriter.resetAutoTurns(conversation.id());
            return new Saved(line, attempt);
        });
        onEvent.accept(ChatEvent.system(
            conversation.publicId(), saved.line().id(), saved.line().content()));
        return saved.attempt();
    }


    /**
     * 알림 줄, 전했다는 표시, 자동 turn 수, 전달 묶음과 항목과 첫 시도를 한 트랜잭션에 적고 그 시도를 돌려준다.
     *
     * <p>이 쓰기들이 모두 함께 남거나 함께 빠진다. 제목은 채우지 않는다. 항목은 위임 결과가 먼저이고 그 뒤로 결과를 낸 쪽의 순서대로다.
     * 저장한 알림 줄마다 {@code system} 사건을 낸다. 위임 결과는 알림 줄이 없다.
     *
     * <p><b>한 결과는 한 묶음에만 든다.</b> 결과마다 전했다는 표시가 아직 전하지 않은 그 결과의 줄 하나를 바꿔야 한다. 바꾼 줄
     * 수가 다르면 그 사이 다른 쪽이 먼저 전한 것이라 {@link ResultAlreadyDeliveredException} 으로 알림 줄까지 함께 되돌린다(ADR-075).
     *
     * <p>다른 출처의 결과마다 그 결과의 알림 줄 번호를 같은 트랜잭션에서 출처에 알린다({@link AutoTurnResultSource#noticesSaved}). 알림 줄은
     * {@code deliveries} 의 출처 순서, 결과 순서로 쌓였다. {@code extras} 도 같은 순서다.
     *
     * @param extras 다른 출처의 결과. {@code deliveries} 의 출처 순서와 결과 순서대로다
     */
    DeliveryAttemptRef recordDelivery(
        Conversation conversation,
        List<AgentExecution> results,
        List<String> notices,
        List<AutoTurnDelivery> deliveries,
        List<AutoTurnResult> extras,
        Long workId,
        Consumer<ChatEvent> onEvent) {
        List<DeliveryItemRef> items = itemsOf(results, deliveries);
        record Saved(List<ChatMessage> lines, DeliveryAttemptRef attempt) {
        }
        Saved saved = transactions.execute(status -> {
            Instant deliveredAt = Instant.now(clock);
            List<ChatMessage> lines = notices.stream()
                .map(notice -> messages.save(ChatMessage.fromSystem(conversation.id(), notice, deliveredAt)))
                .toList();
            for (AgentExecution result : results) {
                requireMarked(deliveryWriter.markResultDelivered(result.id(), deliveredAt), 1, ResultDeliveryRecorder.DELEGATION_SOURCE);
            }
            for (AutoTurnDelivery delivery : deliveries) {
                int expected = (int)delivery.keys().stream().distinct().count();
                requireMarked(delivery.source().markDelivered(delivery.keys(), deliveredAt), expected, delivery.source().source());
            }
            reportNotices(lines, deliveries, extras);
            conversationWriter.incrementAutoTurns(conversation.id());
            // 위임 결과와 일의 결과 답처럼 알림 줄을 만들지 않는 결과만 전하면 마지막 알림 줄이 없다. 다시 전달 단추는 결과 답이나 대화 끝으로 간다.
            Long lastNotice = lines.isEmpty() ? null : lines.getLast().id();
            DeliveryAttemptRef attempt = workId == null
                ? resultDeliveries.open(conversation.id(), items, lastNotice, null, deliveredAt)
                : resultDeliveries.openForWork(conversation.id(), items, lastNotice, workId, deliveredAt);
            return new Saved(lines, attempt);
        });
        List<AutoTurnResult> noticed = extras.stream().filter(extra -> extra.notice() != null).toList();
        for (int i = 0; i < saved.lines().size(); i++) {
            ChatMessage line = saved.lines().get(i);
            NativeResultView status = NativeResultView.of(noticed.get(i).noticeStatus());
            onEvent.accept(ChatEvent.system(conversation.publicId(), line.id(), line.content(), null, status));
        }
        return saved.attempt();
    }


    /**
     * 출처마다 결과 key 와 그 결과의 알림 줄 번호를 알린다. 알림 줄이 없는 결과는 줄을 차지하지 않고 알리지 않는다. {@code extras} 는
     * {@code deliveries} 의 출처 순서, 결과 순서대로다.
     */
    private static void reportNotices(List<ChatMessage> lines, List<AutoTurnDelivery> deliveries, List<AutoTurnResult> extras) {
        int line = 0;
        int extra = 0;
        for (AutoTurnDelivery delivery : deliveries) {
            Map<String, Long> messageIdByKey = new LinkedHashMap<>();
            for (String key : delivery.keys()) {
                if (extras.get(extra).notice() != null) {
                    messageIdByKey.putIfAbsent(key, lines.get(line).id());
                    line++;
                }
                extra++;
            }
            if (!messageIdByKey.isEmpty()) {
                delivery.source().noticesSaved(messageIdByKey);
            }
        }
    }


    /** 전했다는 표시가 바꾼 줄 수가 기대와 다르면 던져 그 트랜잭션을 되돌린다. */
    private static void requireMarked(int changed, int expected, String source) {
        if (changed != expected) {
            throw new ResultAlreadyDeliveredException(source, changed, expected);
        }
    }


    /**
     * 전달 시도 하나로 부모 turn 을 돌리고, 그 turn 이 끝난 방식으로 시도를 닫은 뒤 끝 사건을 낸다(ADR-075).
     *
     * <p>답을 남기면 {@code SUCCEEDED}, 중지로 끝나면 {@code STOPPED} 다. 예외로 끝났어도 사용자가 중지를 확정했으면
     * {@code STOPPED} 다. 그 밖의 예외는 {@code FAILED} 와 그 예외의 오류 코드이고, 원래 예외를 다시 던진다.
     * {@code Error} 로 끝나도 시도가 {@code RUNNING} 으로 남지 않게 {@code finally} 에서 닫는다.
     *
     * <p>끝 사건은 시도를 닫은 뒤에 낸다. 화면이 끝 사건을 받고 이력을 다시 읽을 때 묶음 상태가 이미 바뀌어 있어야 한다.
     */
    ChatTurn runDeliveryTurn(
        CurrentUser owner,
        Routed routed,
        String input,
        TurnIntent.DelegationResults intent,
        TurnHandle handle,
        Consumer<ChatEvent> onEvent) {
        DeliveryAttemptRef attempt = intent.attempt();
        boolean closed = false;
        ChatTurn turn;
        try {
            turn = chatTurnRunner.runTurn(owner, routed, input, intent, onEvent, true, handle);
            closed = true;
            closeAttempt(
                attempt,
                turn.cancelled() ? DeliveryAttemptStatus.STOPPED : DeliveryAttemptStatus.SUCCEEDED,
                null);
        } catch (RuntimeException ex) {
            closed = true;
            if (turns.isStopConfirmed(handle)) {
                closeAttempt(attempt, DeliveryAttemptStatus.STOPPED, null);
            } else {
                String code = ex instanceof ApiException api ? api.code().name() : ErrorCode.INTERNAL_ERROR.name();
                closeAttempt(attempt, DeliveryAttemptStatus.FAILED, code);
            }
            throw ex;
        } finally {
            if (!closed) {
                closeAttempt(attempt, DeliveryAttemptStatus.FAILED, ErrorCode.INTERNAL_ERROR.name());
            }
        }
        onEvent.accept(
            turn.cancelled()
                ? ChatEvent.stopped(turn.conversationPublicId(), turn.messageId(), turn.executionId())
                : ChatEvent.done(turn.conversationPublicId(), turn.messageId(), turn.executionId()));
        return turn;
    }


    /**
     * 전달 시도를 닫는다. 닫다 실패해도 turn 의 결과나 원래 예외를 바꾸지 않고 경고 로그만 남긴다.
     *
     * <p>그렇게 남은 시도는 다음 기동의 정리가 닫는다.
     */
    void closeAttempt(DeliveryAttemptRef attempt, DeliveryAttemptStatus status, String errorCode) {
        try {
            resultDeliveries.finish(attempt, status, errorCode);
        } catch (RuntimeException ex) {
            log.warn("전달 시도를 닫지 못했다 attempt={} status={}", attempt, status, ex);
        }
    }
}
