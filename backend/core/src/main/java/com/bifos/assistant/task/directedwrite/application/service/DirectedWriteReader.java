package com.bifos.assistant.task.directedwrite.application.service;

import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.context.domain.DirectedWriting;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.application.dto.ScheduledWriteTool;
import com.bifos.assistant.connector.site.config.OwnServiceProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteQuestion;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.WriteTarget;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발화가 바깥 글을 읽기 전에, 사용자가 정한 지시가 시킨 쓰기를 읽어 발화 줄에 적는다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기
 * 읽기」).
 *
 * <p>하나라도 확인하지 못하면 그 발화는 읽기만 하며 계속한다. 시켰는지 판단하지 못한 때는 시키지 않은 것과 나눠 답한다. 던지지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DirectedWriteReader {

    private final PrimaryAgents primaryAgents;
    private final ConnectorBindingLookup connectors;
    private final LiveProperties<OwnServiceProperties> ownService;
    private final DirectedWriteJudge judge;
    private final TypedMessages typed;
    private final TaskRunRepository runs;
    private final TaskRepository tasks;
    private final TransactionTemplate transactions;


    /** 설정을 틀리게 적어 시킨 쓰기가 닫힌 것을 기동 때 알린다. 운영 값이라 주소는 남기지 않는다. */
    @EventListener(ApplicationReadyEvent.class)
    public void warnMalformedHosts() {
        long malformed = ownService.current().malformed();
        if (malformed > 0) {
            log.warn("assistant.own-service.hosts 에 호스트 이름이 아닌 값이 {}개 있어 예약 작업의 시킨 쓰기를 열지 않는다. 소문자 호스트 이름만 적고 https://, 포트, 경로, 끝의 점은 뺀다", malformed);
        }
    }


    /**
     * 그 사용자의 기본 비서에 붙은 도구 가운데 예약 작업에 열어도 된다고 선언한 것이다. 이 서비스의 화면을 막을 수 없으면(설정이 비었거나 호스트 이름이 아닌 값이 있음) 사용자가 정한 지시를 믿을 수 없어 비어 있다.
     */
    public List<ScheduledWriteTool> openTools(CurrentUser user) {
        try {
            return lookUpTools(user);
        } catch (RuntimeException ex) {
            log.warn("예약 작업에 연 도구를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return List.of();
        }
    }


    private List<ScheduledWriteTool> lookUpTools(CurrentUser user) {
        return ownService.current().known()
            ? primaryAgents.of(user).map(Agent::id).map(connectors::scheduledWriteTools).orElse(List.of())
            : List.of();
    }


    /**
     * 도는 발화의 지시가 시킨 쓰기를 읽고 줄에 적는다.
     *
     * @param instruction 이 발화가 받은 지시
     * @param evaluation 품질 평가가 연 발화인가
     * @return 줄에 적은 도구. 없으면 읽기만 한다
     */
    public DirectedWriting read(CurrentUser owner, Long runId, String instruction, boolean evaluation) {
        try {
            // 근거 글을 모두 지웠으면 근거가 없다. 도구 목록을 읽지 못한 것은 시키지 않은 것이 아니므로 던진 채 아래에서 받는다
            Basis basis = transactions.execute(status -> directing(runId, instruction).map(run -> basis(owner, run)).orElse(null));
            // 쓸 곳을 정해야 하는 도구는 정하지 않은 작업에서 닫혀 있다
            List<ScheduledWriteTool> open = basis == null ? List.of()
                : lookUpTools(owner).stream().filter(tool -> basis.target() != null || !tool.targeted()).toList();
            if (open.isEmpty()) {
                return DirectedWriting.NONE;
            }
            Agent agent = primaryAgents.of(owner).orElseThrow();
            Optional<List<String>> judged = judge.judge(owner, agent.id(), new DirectedWriteQuestion(instruction, basis.requests(), basis.target(), open), evaluation);
            if (judged.isEmpty()) {
                return DirectedWriting.UNDECIDED;
            }
            List<String> directed = judged.get();
            if (directed.isEmpty()) {
                return DirectedWriting.NONE;
            }
            // 판단하는 사이에 멈췄거나 지시가 바뀌었으면 적지 않는다
            return transactions.execute(status -> directing(runId, instruction).map(run -> {
                run.directWrites(directed);
                List<ScheduledWriteTool> chosen = open.stream().filter(tool -> directed.contains(tool.name())).toList();
                return new DirectedWriting(chosen.stream().map(tool -> new DirectedWriting.Tool(tool.name(), tool.title())).toList(), false,
                    chosen.stream().anyMatch(ScheduledWriteTool::targeted) ? shown(basis.target()) : null);
            }).orElse(DirectedWriting.NONE));
        } catch (RuntimeException ex) {
            log.warn("예약 발화가 시킨 쓰기를 읽지 못해 읽기만 한다 taskRunId={} kind={}", runId, ex.getClass().getSimpleName());
            return DirectedWriting.UNDECIDED;
        }
    }


    private static DirectedWriting.Target shown(WriteTarget target) {
        return new DirectedWriting.Target(target.id(), target.tab(), target.title());
    }


    /**
     * 판단에 함께 넣을 것이다.
     *
     * @param requests 대화에서 적은 지시면 근거가 된 사용자의 글, 사용자가 화면에서 정한 지시면 빈 목록
     * @param target 묻지 않고 써도 되는 곳. 정하지 않았으면 null
     */
    private record Basis(List<String> requests, WriteTarget target) {
    }


    /** 근거 글을 하나도 읽지 못하면 null 이다. */
    private Basis basis(CurrentUser owner, TaskRun run) {
        Task task = tasks.findById(run.taskId()).orElseThrow();
        if (!task.instructionConfirmable()) {
            return new Basis(List.of(), task.writeTarget());
        }
        List<String> said = List.copyOf(typed.originals(owner.id(), task.requestMessageIds()).values());
        return said.isEmpty() ? null : new Basis(said, task.writeTarget());
    }


    /** 줄을 잠그고 읽어, 도는 발화이고 사용자가 정한 지시가 그대로면 그 줄이다. */
    private Optional<TaskRun> directing(Long runId, String instruction) {
        return runs.findByIdForUpdate(runId)
            .filter(run -> run.status() == TaskRunStatus.RUNNING)
            .filter(run -> {
                Task task = tasks.findById(run.taskId()).orElseThrow();
                return DirectedWriteChecks.stillDirects(task, run) && instruction.equals(task.instruction());
            });
    }
}
