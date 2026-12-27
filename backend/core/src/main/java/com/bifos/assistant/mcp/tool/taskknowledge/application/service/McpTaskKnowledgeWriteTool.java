package com.bifos.assistant.mcp.tool.taskknowledge.application.service;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.tool.account.application.service.SecretRefusals;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeWrite;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeWriteArguments;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.stream.Collectors;
import java.util.ArrayList;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalSubmission;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteResult;
import com.bifos.assistant.memory.taskknowledge.application.dto.OverlayWriteRequest;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlays;
import com.bifos.assistant.memory.taskknowledge.application.PersonalLayers;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

/** 개인 요령을 남기거나 공용 작업 지식의 변경을 제안하는 도구다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpTaskKnowledgeWriteTool implements McpTool<TaskKnowledgeWriteArguments> {
    private final ServicePlaybooks playbooks;
    private final PlaybookRoutes routes;
    private final PurchaseRequests purchases;
    private final PersonalLayers layers;
    private final TaskOverlays overlays;
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeTrail trail;
    private final McpCaptureJudge judge;
    private final TurnQuestions turnQuestions;
    private final ContinuedRuns continuedRuns;
    private final TaskProposalWriter proposals;
    private final SecretRefusals refusals;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_KNOWLEDGE_WRITE;
    }


    @Override
    public int order() {
        return 610;
    }


    @Override
    public String lead() {
        return "Write a personal task tip or propose a change to shared task knowledge.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY);
    }


    @Override
    public Class<TaskKnowledgeWriteArguments> arguments() {
        return TaskKnowledgeWriteArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskKnowledgeWriteArguments arguments) {
        try {
            return switch (arguments.write()) {
                case TaskKnowledgeWrite.Topic topic -> writeTopic(caller, topic);
                case TaskKnowledgeWrite.Revision revision -> reviseTopic(caller, revision);
                case TaskKnowledgeWrite.Site site -> writeSite(caller, site);
            };
        } catch (ApiException ex) {
            return switch (ex.code()) {
                case MEMORY_ENCRYPTION_UNAVAILABLE -> McpToolResult.failed(ToolFailureText.askUser("지금은 개인 요령을 저장할 수 없다."));
                case MEMORY_REVISION_CONFLICT -> McpToolResult.failed(ToolFailureText.alternative("읽은 뒤 개인 요령이 바뀌었다.",
                    "task_knowledge_read 로 다시 읽고 변경을 확인한다"));
                case MEMORY_NOT_FOUND -> McpToolResult.failed(ToolFailureText.alternative("고칠 개인 요령을 찾을 수 없다.", "task_knowledge_read 로 다시 찾는다"));
                default -> throw ex;
            };
        }
    }


    private McpToolResult writeTopic(McpCaller caller, TaskKnowledgeWrite.Topic write) {
        String topic = write.topic();
        String title = write.title();
        String body = write.content();
        if (MemorySecrets.present(title, body, topic)) {
            return McpToolResult.text(refusals.textFor(caller, title, body, topic));
        }
        Optional<Playbook> site = playbooks.named(topic);
        if (site.isPresent()) {
            return McpToolResult.failed(ToolFailureText.alternative("이 주제는 공용 playbook 이 있는 사이트라 저장하지 않았다.",
                "site 에 " + site.get().site() + " 를 주고, 사이트의 사실은 proposal, 사용자가 고른 것은 overlay 로 다시 부른다"));
        }
        var origin = caller.originExecution();
        var source = judge.originOf(caller, origin);
        var saved = knowledge.write(caller.user(), new KnowledgeWriteRequest(knowledge.topicKey(caller.user(), topic), title, body, null, origin.id(),
            origin.conversationId(), source.externalRead(), source.marks()));
        return switch (saved.outcome()) {
            case CREATED -> McpToolResult.text("개인 요령을 남겼다. 번호는 " + saved.memoryId() + " 이다.");
            case UPDATED -> McpToolResult.text("보관했던 개인 요령을 고쳤다. 번호는 " + saved.memoryId() + " 이다.");
            case KEY_EXISTS -> McpToolResult.text("같은 자리에 개인 요령이 있다. 번호는 " + saved.memoryId()
                + " 이다. 고치려면 먼저 다시 읽고 item_id 와 expected_revision 을 준다.");
            case KEY_FORGOTTEN -> McpToolResult.failed(ToolFailureText.askUser("같은 자리의 개인 요령을 사용자가 방금 지웠다. 되돌릴 수 있게 남겨 두었으니 새로 남기지 않는다."));
            case SECRET_REFUSED -> McpToolResult.text(refusals.textFor(caller, title, body, topic));
            default -> throw new IllegalStateException("unexpected task knowledge write outcome");
        };
    }


    private McpToolResult reviseTopic(McpCaller caller, TaskKnowledgeWrite.Revision write) {
        long id = write.itemId();
        int revision = write.expectedRevision();
        var origin = caller.originExecution();
        if (!readsOf(origin).contains("memory:" + id + "@r" + revision)) {
            return McpToolResult.failed(ToolFailureText.alternative("이 실행에서 읽은 개인 요령의 버전이 아니다.",
                "task_knowledge_read 로 고칠 요령을 읽는다"));
        }
        if (TaskKnowledge.siteOf(knowledge.personal(caller.user(), id)) != null) {
            return McpToolResult.failed(ToolFailureText.alternative("사이트의 절에 덧댄 overlay 는 본문으로 고칠 수 없다.",
                "site, section, overlay, expected_revision 으로 다시 부른다"));
        }
        var source = judge.originOf(caller, origin);
        var saved = knowledge.reviseFromExecution(caller.user(), new KnowledgeWriteRequest(null, null, write.content(), id,
            origin.id(), origin.conversationId(), source.externalRead(), source.marks()), revision);
        return switch (saved.outcome()) {
            case UPDATED -> McpToolResult.text("개인 요령을 고쳤다. 번호는 " + id + " 이다.");
            case ALREADY_KNOWN -> McpToolResult.text("같은 내용이 이미 있다.");
            case SECRET_REFUSED -> McpToolResult.text(refusals.textFor(caller, write.content()));
            default -> throw new IllegalStateException("unexpected task knowledge revise outcome");
        };
    }


    /** overlay 와 제안은 따로 저장한다. 한쪽이 거절돼도 다른 쪽은 남고 결과가 둘을 나눠 알린다. */
    private McpToolResult writeSite(McpCaller caller, TaskKnowledgeWrite.Site write) {
        Optional<String> site = layers.resolveSite(caller.user(), write.site());
        if (site.isEmpty()) {
            return McpToolResult.failed(ToolFailureText.alternative("사이트를 확인할 수 없다.", "사이트 주소나 호스트로 다시 부른다"));
        }
        String section = write.section();
        List<Part> parts = new ArrayList<>();
        if (write.overlay() != null) {
            parts.add(saveOverlay(caller, site.get(), section, write));
        }
        if (write.proposal() != null) {
            parts.add(submitProposal(caller, site.get(), section, write));
        }
        if (parts.stream().anyMatch(Part::saved)) {
            return McpToolResult.text(parts.stream().map(Part::text).collect(Collectors.joining("\n")));
        }
        return McpToolResult.failed(parts.size() == 1 ? parts.getFirst().failure()
            : ToolFailureText.alternative(parts.stream().map(Part::text).collect(Collectors.joining("\n")), "칸마다 알려 준 까닭을 보고 고친 칸만 다시 부른다"));
    }


    private Part saveOverlay(McpCaller caller, String site, String section, TaskKnowledgeWrite.Site write) {
        var origin = caller.originExecution();
        var source = judge.siteOriginOf(caller, origin);
        Optional<PlaybookSite> visible = routes.visible(site, purchases.usesChoice(origin));
        OverlayWriteResult saved;
        try {
            saved = overlays.write(caller.user(), new OverlayWriteRequest(site, section, visible, new TaskOverlay(write.overlay()),
                write.expectedRevision(), readsOf(origin),
                origin.id(), origin.conversationId(), source.externalRead(), source.marks()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE) {
                return Part.failed(ToolFailureText.askUser("지금은 overlay 를 저장할 수 없다."));
            }
            throw ex;
        } catch (DataAccessException ex) {
            // 같은 호출의 제안은 따로 저장한다.
            log.warn("overlay 저장 실패 executionId={} type={}", caller.executionId(), ex.getClass().getSimpleName());
            return Part.failed(ToolFailureText.alternative("지금은 overlay 를 저장할 수 없다.", "overlay 없이 하던 일을 이어 간다"));
        }
        return switch (saved.outcome()) {
            case CREATED -> Part.done("overlay 를 남겼다.");
            case UPDATED -> Part.done("overlay 를 고쳤다.");
            case ARCHIVED -> Part.done("그 절의 overlay 를 보관했다.");
            case UNCHANGED -> Part.done("overlay 는 이미 그대로다.");
            case INVALID -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. " + saved.problem(), "걸린 줄을 고쳐 그 절의 줄 전체를 다시 보낸다"));
            case UNKNOWN_SECTION -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. 이 실행에 보이는 절이 아니다. 절 목록: " + sections(visible.orElseThrow()),
                "그 선택을 실제로 하는 절의 key 로 다시 부른다"));
            case READ_FIRST -> Part.failed(ToolFailureText.alternative("overlay 를 저장하지 않았다. 이 실행이 지금 overlay 를 읽지 않았거나 읽은 뒤 바뀌었다.",
                "task_knowledge_read 로 그 절을 읽고, overlay 가 있으면 남길 줄을 합쳐 읽은 revision 을 expected_revision 에 주고 없으면 expected_revision 없이 다시 부른다"));
            case FORGOTTEN -> Part.failed(ToolFailureText.askUser("같은 절의 overlay 를 사용자가 방금 지웠다. 되돌릴 수 있게 남겨 두었으니 새로 남기지 않는다."));
        };
    }


    private Part submitProposal(McpCaller caller, String site, String section, TaskKnowledgeWrite.Site write) {
        if (write.includesUnverified() == null) {
            // 빠진 값을 거짓으로 보면 확인하지 않은 내용이 표시 없이 관리자에게 간다.
            return Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. includes_unverified 가 없다.",
                "이 일에서 화면을 열어 직접 보지 않은 내용이 하나라도 있으면 true, 모두 직접 봤으면 false 를 넣어 proposal 을 다시 보낸다"));
        }
        try {
            var origin = caller.originExecution();
            Optional<PlaybookSite> visible = routes.visible(site, purchases.usesChoice(origin));
            if (layers.hidden(site, section, visible)) {
                return Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 이 실행에 보이는 절이 아니다. 절 목록: " + sections(visible.orElseThrow()),
                    "그 화면을 다루는 절의 key 로 다시 부르고, 맞는 절이 없으면 공용에 없는 새 key 를 쓴다"));
            }
            // 기본 대화는 끝없이 이어지므로 대화 전체를 보면 한 번 읽은 표시가 영영 붙는다. 앞 session 은 요약이 지금 입력에 있어 함께 본다.
            Instant readsSince = origin.conversationId() == null ? null : turnQuestions.followUpReadSince(origin.conversationId()).orElse(null);
            ProposalSubmission sent = proposals.submitFromExecution(caller.user(), new ProposalRequest(origin.treeRootId(), origin.conversationId(),
                readsSince, readsOf(origin), site, section, write.proposal(), judge.spoken(caller, origin), write.includesUnverified()));
            return switch (sent) {
                case STORED -> Part.done("공용 제안을 저장했다. 관리자가 검토한 뒤 모두가 쓴다. 그 전에는 이 사용자에게만 돌아온다.");
                case STORED_NOT_RETURNED -> Part.done("공용 제안을 저장했다. 관리자가 검토한 뒤 모두가 쓴다. "
                    + "이 사용자가 막혔던 글이거나, 관리자가 버린 적이 있거나, 이 제안의 바탕이 된 공용 절이 지금과 달라서 그 전에는 이 사용자에게도 돌아오지 않는다. 그때까지 공용 절을 따른다. "
                    + "공용 절이 바뀐 때는 task_knowledge_read 로 지금 절을 읽고도 같은 길이 맞으면 다시 낸다.");
                case EVALUATION -> Part.done("이 실행의 공용 제안은 저장하지 않았다.");
                case ALREADY_ACCEPTED -> Part.done("같은 제안이 이미 처리됐다. 지금 공용 절을 따른다.");
                case NOT_ALLOWED -> Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 이 실행은 그 사이트에서 일하지 않았고, 바깥 글을 읽었거나 사용자가 직접 시킨 실행이 아니다.",
                    "저장했다고 말하지 않고, 그 사이트에서 일할 때 확인하겠다고 답한다"));
                case READ_FIRST -> Part.failed(ToolFailureText.alternative("공용 제안을 저장하지 않았다. 같은 절에 이 사용자가 낸 검토 전 제안이 있다.",
                    "task_knowledge_read 로 그 절을 읽고, 옛 제안에서 맞는 것과 새로 안 것을 합쳐 proposal 을 다시 보낸다"));
            };
        } catch (ApiException ex) {
            return Part.failed(ex.code() == ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE
                ? ToolFailureText.alternative(ex.getMessage(), "개인 정보가 든 부분을 빼고 화면 위치와 절차만 한 번 다시 보낸다. 또 걸리면 남기지 않는다")
                : ToolFailureText.alternative(ex.getMessage(), "제안 없이 하던 일을 이어 간다"));
        } catch (DataAccessException ex) {
            log.warn("공용 작업 지식 제안 저장 실패 executionId={} type={}", caller.executionId(), ex.getClass().getSimpleName());
            return Part.failed(ToolFailureText.alternative("지금은 공용 제안을 저장할 수 없다.", "제안 없이 하던 일을 이어 간다"));
        }
    }


    /**
     * 이 실행이 읽은 것으로 볼 참조다. 카드를 마친 뒤 이어 간 실행은 같은 일을 하는 것이라 같은 session 에서 돈 그 앞 실행이 읽은 것도 넣는다. 참조에 버전이 들어 있어, 읽은 뒤
     * 문서가 바뀌었으면 읽지 않은 것이 된다.
     */
    private Set<String> readsOf(AgentExecution origin) {
        Set<String> reads = trail.readsOf(origin.treeRootId());
        reads.addAll(trail.readsCarriedFrom(origin, continuedRuns.before(origin)));
        return reads;
    }


    private static String sections(PlaybookSite visible) {
        return visible.playbook().sections().stream().map(item -> item.key() + "(" + item.title() + ")").collect(Collectors.joining(", "));
    }


    /** 한 호출에 함께 온 칸 하나의 결과다. {@code failure} 는 저장했으면 null 이다. */
    private record Part(String text, ToolFailureText failure) {

        static Part done(String text) {
            return new Part(text, null);
        }


        static Part failed(ToolFailureText failure) {
            return new Part(failure.text(), failure);
        }


        boolean saved() {
            return failure == null;
        }
    }
}
