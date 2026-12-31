package com.bifos.assistant.testsupport;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.List;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 브라우저와 e2e 검사가 대화를 준비하게 돕는다.
 *
 * <p>대화 번호는 주소와 API 에 나오지 않아 브라우저 검사가 얻을 길이 없다. 사람이 보낼 수 있는 대화는 기본 대화 하나라
 * (docs/features/chat/single-chat-ui/spec.md 의 REQ2) 다른 에이전트의 실행을 보는 검사는 그 에이전트를 잠시 기본 비서로 두고 그 에이전트의
 * 기본 대화를 여기서 만든다. 검사가 끝나면 {@link PrimaryAgentTestSupportController#restore} 로 되돌린다.
 *
 * <p>브라우저 검사는 사용자 하나를 함께 쓰므로, 검사마다 {@link #resetRoom} 으로 앞 검사의 기본 대화를 지워 새 기본 대화로 시작한다.
 */
@RestController
@RequestMapping("/api/v1/test-support/chat")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "assistant.test-support.enabled", havingValue = "true")
public class ChatTestSupportController {

    private final EntityManager entityManager;
    private final CurrentUserProvider currentUser;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final Clock clock;
    private final PrimaryAgentTestSupportController primaries;

    private final AgentExecutionRepository executions;
    private final ConnectorActionRepository connectorActions;
    private final ConnectorActionBodies connectorActionBodies;
    private final ConversationAccess access;
    private final HandoffLoginContinuation continuations;
    private final WorkLogWriter workLogWriter;
    private final WorkLogResults workLogResults;
    private final ExecutionEventRepository executionEvents;
    private final AgentDelegationService delegations;


    /** Runs the real delegation service for an isolated synthetic account while its root is running. */
    @PostMapping("/conversations/{conversationId}/synthetic-delegation")
    public ResponseEntity<Long> syntheticDelegation(@PathVariable UUID conversationId, @RequestBody SyntheticDelegationRequest request) {
        CurrentUser user = currentUser.require();
        if (!evidenceUser(user)) {
            return ResponseEntity.notFound().build();
        }
        Long roomId = access.requireOwnId(user, conversationId);
        AgentExecution origin = executions.findById(request.rootExecutionId()).orElse(null);
        if (origin == null || !Objects.equals(origin.userId(), user.id()) || !Objects.equals(origin.conversationId(), roomId)
            || !Objects.equals(origin.id(), origin.treeRootId()) || origin.status() != ExecutionStatus.RUNNING) {
            return ResponseEntity.notFound().build();
        }
        Agent agent = agents.requireReadable(user, request.agentCode());
        if (!Objects.equals(agent.ownerUserId(), user.id())) {
            return ResponseEntity.notFound().build();
        }
        var key = new DelegationKey(Sha256.hex("synthetic-evidence:" + origin.id() + ":" + agent.id()));
        var delegated = delegations.delegate(user, origin, key, request.agentCode(), "검사용 하위 작업을 확인해 줘", null);
        return delegated.accepted() ? ResponseEntity.ok(delegated.executionId()) : ResponseEntity.status(409).build();
    }


    /** Reads actual persisted provenance independently of FinishedWorkService. */
    @GetMapping("/conversations/{conversationId}/synthetic-origin/{executionId}")
    @Transactional(readOnly = true)
    public ResponseEntity<SyntheticOrigin> syntheticOrigin(@PathVariable UUID conversationId, @PathVariable Long executionId) {
        CurrentUser user = currentUser.require();
        if (!evidenceUser(user)) {
            return ResponseEntity.notFound().build();
        }
        Long roomId = access.requireOwnId(user, conversationId);
        AgentExecution run = executions.findById(executionId).orElse(null);
        if (run == null || !Objects.equals(run.userId(), user.id()) || !Objects.equals(run.conversationId(), roomId)) {
            return ResponseEntity.notFound().build();
        }
        List<String> origins = executionEvents.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(
            List.of(run.id()), ExecutionEventType.CONTINUED_FROM).stream().map(event -> event.detail()).toList();
        return ResponseEntity.ok(new SyntheticOrigin(run.id(), run.parentExecutionId(), run.treeRootId(), run.subtaskId(),
            run.questionMessageId(), run.status(), origins));
    }


    /** Invokes the real continuation service and returns the actual started execution id, not an inferred message. */
    @PostMapping("/conversations/{conversationId}/synthetic-continuation")
    public ResponseEntity<Long> syntheticContinuation(@PathVariable UUID conversationId, @RequestBody ContinuationRequest request) throws Exception {
        CurrentUser user = currentUser.require();
        if (!evidenceUser(user)) {
            return ResponseEntity.notFound().build();
        }
        Long roomId = access.requireOwnId(user, conversationId);
        AgentExecution origin = executions.findById(request.originExecutionId()).orElse(null);
        if (origin == null || !Objects.equals(origin.userId(), user.id()) || !Objects.equals(origin.conversationId(), roomId)
            || origin.status() == ExecutionStatus.RUNNING || origin.subtaskId() != null) {
            return ResponseEntity.notFound().build();
        }
        CompletableFuture<Long> started = new CompletableFuture<>();
        boolean accepted = continuations.continueQuietly(user, roomId, origin.id(), request.text(), () -> true, started::complete);
        return accepted ? ResponseEntity.ok(started.get(20, TimeUnit.SECONDS)) : ResponseEntity.status(409).build();
    }


    private static boolean evidenceUser(CurrentUser user) {
        return user.email().matches("finished-continuation-[0-9a-f]{16}@example[.]com");
    }


    public record SyntheticDelegationRequest(Long rootExecutionId, String agentCode) {
    }

    public record SyntheticOrigin(Long executionId, Long parentId, Long treeRootId, Long subtaskId,
        Long questionId, ExecutionStatus status, List<String> continuationOrigins) {
    }


    /** Seeds only an owned, completed run in the isolated browser fixture. No external action is performed. */
    @PostMapping("/conversations/{conversationId}/synthetic-work-log")
    @Transactional
    public ResponseEntity<SyntheticWrite> syntheticWorkLog(@PathVariable UUID conversationId, @RequestBody SyntheticWriteRequest request) {
        CurrentUser user = currentUser.require();
        if (!evidenceUser(user)) {
            return ResponseEntity.notFound().build();
        }
        Long roomId = access.requireOwnId(user, conversationId);
        AgentExecution run = executions.findById(request.executionId()).orElse(null);
        if (run == null || !Objects.equals(run.userId(), user.id()) || !Objects.equals(run.conversationId(), roomId)
            || !Objects.equals(run.id(), run.treeRootId()) || run.status() == ExecutionStatus.RUNNING) {
            return ResponseEntity.notFound().build();
        }
        var row = workLogWriter.record(new WorkLogEntry(
            new WorkLogContext(user.id(), run.agentId(), "검사 비서", conversationId, run.id()),
            WorkLogKind.BROWSER, "fixture.example", "화면을 눌렀다", "synthetic-work-log:" + run.id(), null));
        workLogResults.settle(row.id(), request.result());
        List<String> origins = executionEvents.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(
            List.of(run.id()), ExecutionEventType.CONTINUED_FROM).stream()
            .map(event -> event.detail()).toList();
        return ResponseEntity.ok(new SyntheticWrite(row.publicId(), run.questionMessageId(), origins));
    }


    public record SyntheticWriteRequest(Long executionId, WorkLogResult result) {
    }

    public record SyntheticWrite(UUID publicId, Long questionId, List<String> continuationOrigins) {
    }


    /** 일반 쓰기를 바로 실행하기 전부터 기본 대화에 남아 있던 승인 카드의 상태를 준비한다. */
    @PostMapping("/legacy-connector-approval")
    @Transactional
    public ResponseEntity<LegacyApproval> legacyConnectorApproval(@RequestBody LegacyApprovalRequest request) {
        CurrentUser user = currentUser.require();
        AgentExecution origin = executions.findById(request.executionId()).orElse(null);
        if (origin == null || !Objects.equals(origin.userId(), user.id()) || origin.conversationId() == null) {
            return ResponseEntity.notFound().build();
        }
        Instant now = clock.instant();
        var decision = new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, ToolApproval.REQUIRED);
        var action = ConnectorAction.decided(user.id(), request.connectorId(), origin.agentId(), origin,
            request.hermesTool(), request.toolName(), decision, false, Sha256.hex(UUID.randomUUID().toString()),
            Sha256.hex(request.argsJson()), now);
        action.awaitApproval(now.plusSeconds(60));
        connectorActions.saveAndFlush(action);
        connectorActionBodies.sealArgs(action, request.argsJson());
        return ResponseEntity.ok(new LegacyApproval(action.publicId()));
    }


    public record LegacyApprovalRequest(
        Long executionId, String connectorId, String hermesTool, String toolName, String argsJson) {
    }

    public record LegacyApproval(UUID actionId) {
    }


    /**
     * 카드를 마친 뒤 서버가 하는 이어 가기를 연다. 닫기 API 를 가로챈 브라우저 검사는 Control Plane 에 닫을 카드가 없어 이 길로 부른다. 사용자 메시지를 남기지 않는
     * 운영의 이어 가기를 그대로 탄다.
     */
    @PostMapping("/conversations/{conversationId}/continuations")
    public ResponseEntity<Void> continueByServer(@PathVariable UUID conversationId, @RequestBody ContinuationRequest request) {
        CurrentUser user = currentUser.require();
        Long id = access.requireOwnId(user, conversationId);
        continuations.continueQuietly(user, id, request.originExecutionId(), request.text());
        return ResponseEntity.accepted().build();
    }


    /**
     * @param text Hermes 입력으로만 보내는 글
     * @param originExecutionId 카드를 띄운 실행. 이어 간 답이 그 실행의 답에 붙는다. 없으면 null
     */
    public record ContinuationRequest(String text, Long originExecutionId) {
    }


    /** E2E 가 승인 요청의 알림 대상과 대조할 점검 자리의 공개 번호를 준다. */
    @GetMapping("/connector-approvals/{actionId}/conversation")
    public ResponseEntity<StartedConversation> approvalConversation(@PathVariable UUID actionId) {
        CurrentUser user = currentUser.require();
        return connectorActions.findByPublicId(actionId)
            .filter(action -> Objects.equals(action.userId(), user.id()) && action.conversationId() != null)
            .flatMap(action -> conversations.findById(action.conversationId()))
            .map(conversation -> ResponseEntity.ok(new StartedConversation(conversation.publicId())))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }


    /**
     * 공개 식별자로 대화 번호를 찾는다.
     *
     * <p>부르는 사람의 대화인지 보지 않는다. 남의 대화로 옛 주소를 여는 검사도 이 번호를 쓴다.
     * 운영 저장소에는 사용자를 함께 받는 조회만 있어, 운영 코드에 조회를 더하지 않고 여기서 JPQL 로 찾는다.
     */
    @GetMapping("/conversations/{conversationId}/number")
    public ResponseEntity<ConversationNumber> number(@PathVariable UUID conversationId) {
        return entityManager
            .createQuery("select c.id from Conversation c where c.publicId = :id", Long.class)
            .setParameter("id", conversationId)
            .getResultList()
            .stream()
            .findFirst()
            .map(number -> ResponseEntity.ok(new ConversationNumber(number)))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }


    /**
     * 부르는 사람과 그 에이전트의 빈 대화를 만들고 그 에이전트를 잠시 기본 비서로 둔다.
     *
     * <p>쓸 수 없거나 꺼진 에이전트는 운영의 시작 판정과 같은 오류다.
     */
    @PostMapping("/conversations")
    public StartedConversation start(@RequestBody StartRequest request) {
        CurrentUser user = currentUser.require();
        Agent agent = agents.requireStartable(user, request.agentCode());
        // 비서가 아닌 대화는 읽기 전용이라(REQ5) 그 에이전트를 잠시 기본 비서로 둔다. 검사가 끝나면 restore 가 되돌린다.
        primaries.useTemporarily(user, agent);
        // 기본 대화는 번호가 가장 큰 것을 쓰므로 새로 만든 이 대화가 그 사용자의 기본 대화가 된다.
        Conversation saved = conversations.save(Conversation.startedForRoom(user.id(), "", agent.id(), clock.instant()));
        return new StartedConversation(saved.publicId());
    }


    /** 주소 이동과 삭제 검사용 대화를 만든다. 점검 자리는 {@code check} 를 참으로 준다. */
    @PostMapping("/non-room-conversations")
    public StartedConversation nonRoomConversation(@RequestBody NonRoomConversationRequest request) {
        CurrentUser user = currentUser.require();
        Agent agent = agents.requireReadable(user, request.agentCode());
        Conversation conversation = request.check()
            ? Conversation.startedForCheckRun(user.id(), request.title(), agent.id(), clock.instant())
            : Conversation.startedBy(user.id(), request.title(), agent.id(), clock.instant());
        return new StartedConversation(conversations.save(conversation).publicId());
    }


    /** 부르는 사람의 기본 대화를 모두 지운 것으로 적는다. 다음에 `/` 를 열면 빈 기본 대화가 새로 생긴다. */
    @DeleteMapping("/room")
    @Transactional
    public ResponseEntity<Void> resetRoom() {
        CurrentUser user = currentUser.require();
        entityManager
            .createQuery("update Conversation c set c.deletedAt = :now"
                + " where c.userId = :userId and c.purpose = :room and c.deletedAt is null")
            .setParameter("now", clock.instant())
            .setParameter("userId", user.id())
            .setParameter("room", ConversationPurpose.ROOM)
            .executeUpdate();
        return ResponseEntity.noContent().build();
    }


    /**
     * 부르는 사람의 실행 하나를 그 에이전트가 돈 것으로 바꾼다. {@code @} 맡기기를 없애기 전에 남은 맡김과 같은 꼴을 만든다
     * (docs/features/chat/assistant-hub/spec.md 의 REQ6). 대화의 에이전트가 아닌 루트 실행이 맡김이다.
     */
    @PutMapping("/executions/{executionId}/agent/{agentCode}")
    @Transactional
    public ResponseEntity<Void> relabel(@PathVariable Long executionId, @PathVariable String agentCode) {
        CurrentUser user = currentUser.require();
        Agent agent = agents.requireReadable(user, agentCode);
        int changed = entityManager
            .createQuery("update AgentExecution e set e.agentId = :agentId where e.id = :id and e.userId = :userId")
            .setParameter("agentId", agent.id())
            .setParameter("id", executionId)
            .setParameter("userId", user.id())
            .executeUpdate();
        return changed == 1 ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }


    /** 대화를 열 에이전트 코드다. */
    public record StartRequest(String agentCode) {
    }

    /** 검사 대화를 만들 에이전트 코드와 제목, 점검 자리 여부다. */
    public record NonRoomConversationRequest(String agentCode, String title, boolean check) {
    }

    /** 만든 대화의 공개 식별자다. */
    public record StartedConversation(UUID conversationId) {
    }

    /** 대화 표의 번호다. */
    public record ConversationNumber(Long number) {
    }
}
