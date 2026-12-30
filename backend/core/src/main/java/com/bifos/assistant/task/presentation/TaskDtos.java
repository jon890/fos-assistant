package com.bifos.assistant.task.presentation;

import com.bifos.assistant.connector.action.application.dto.RunWrite;
import com.bifos.assistant.connector.action.domain.type.RunWriteUndo;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteScope;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.proactive.check.application.dto.CheckBlocker;
import com.bifos.assistant.task.application.dto.EventWatchView;
import com.bifos.assistant.task.application.dto.ProactiveSchedule;
import com.bifos.assistant.task.application.dto.ProactiveSchedule.LastCheck;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.application.dto.TaskRunDetail;
import com.bifos.assistant.task.application.dto.LastSeen;
import com.bifos.assistant.task.application.dto.TaskOverview;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.WriteTarget;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 예약 작업 경로의 요청과 응답 모양이다. 계약은 {@code docs/features/proactive/schedule/flow.md} 의 「API(예약 작업)」 가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskDtos {

    /** 이 연결을 아침 브리핑에 넣을지 바꾼다. */
    public record BriefingConnectorRequest(@NotNull Boolean enabled) {
    }

    /** 아침 브리핑의 전체 지침이나 서비스 지침을 바꾼다. 빈 글과 null 은 비우기다. 상한은 서비스가 앞뒤 빈칸을 뺀 글로 본다. */
    public record BriefingInstructionRequest(String instruction) {
    }

    /** 아침 브리핑에 웹 서비스를 더한다. {@code site} 는 저장한 로그인 사이트, {@code url} 은 바로 열 주소이고 둘 가운데 하나는 준다. 검사는 서비스가 한다. */
    public record BriefingWebServiceRequest(String site, String url, String read) {
    }

    /** 아침 브리핑 웹 서비스의 켜짐이나 읽을 것을 바꾼다. null 인 칸은 그대로 둔다. */
    public record BriefingWebServicePatch(Boolean enabled, String read) {
    }

    /** 아침 브리핑 설정 바꾸기다. {@code time} 은 {@code HH:mm} 이다. */
    public record BriefingRequest(boolean enabled, @NotBlank String time) {
    }

    /** 매일 깨우기를 켜거나 끄는 요청이다. */
    public record ProactiveScheduleRequest(
        boolean enabled,
        @NotBlank String time,
        String timezone) {
    }

    /** 에이전트별 매일 깨우기 설정이다. */
    public record ProactiveScheduleView(
        boolean enabled,
        String time,
        Instant nextRunAt,
        LastCheckView lastCheck,
        boolean schedulingAvailable,
        List<ProactiveBlockerView> blockers) {

        public static ProactiveScheduleView from(ProactiveSchedule schedule) {
            return new ProactiveScheduleView(
                schedule.enabled(),
                schedule.time(),
                schedule.nextRunAt(),
                schedule.lastCheck() == null ? null : LastCheckView.from(schedule.lastCheck()),
                schedule.schedulingAvailable(),
                schedule.blockers().stream().map(ProactiveBlockerView::from).toList());
        }
    }

    /** 매일 깨우기와 사건 감지를 막는 까닭이다. */
    public record ProactiveBlockerView(String code, List<String> toolsets) {

        static ProactiveBlockerView from(CheckBlocker blocker) {
            return new ProactiveBlockerView(blocker.code().name(), blocker.toolsets());
        }
    }

    /** 사건 감지를 켜거나 끄는 요청이다. 옛 화면의 {@code timezone} 을 받는다. */
    public record EventWatchRequest(@NotNull Boolean enabled, String timezone) {
    }

    /** 에이전트 상세의 연결 하나의 사건 감지다. 계약은 {@code docs/features/proactive/proactive/design.md} 의 「Control Plane API(PR2)」 가 갖는다. */
    public record EventWatchResponse(
        String connectorId,
        String title,
        String noun,
        boolean enabled,
        boolean available,
        List<ProactiveBlockerView> blockers,
        Instant lastCheckedAt,
        String lastResult,
        int lastNewCount,
        boolean dailyLimitReached,
        boolean failing) {

        public static EventWatchResponse from(EventWatchView view) {
            return new EventWatchResponse(
                view.connectorId(),
                view.title(),
                view.noun(),
                view.enabled(),
                view.available(),
                view.blockers().stream().map(each -> new ProactiveBlockerView(each.code(), each.toolsets())).toList(),
                view.lastCheckedAt(),
                view.lastResult() == null ? null : view.lastResult().name(),
                view.lastNewCount(),
                view.dailyLimitReached(),
                view.failing());
        }
    }

    /** 매일 깨우기가 마지막으로 연 살펴보기다. */
    public record LastCheckView(
        String status,
        String outcome,
        String invalidReason,
        String skippedReason,
        Instant startedAt,
        Instant finishedAt) {

        static LastCheckView from(LastCheck check) {
            return new LastCheckView(
                check.status().name(),
                check.outcome() == null ? null : check.outcome().name(),
                check.invalidReason() == null ? null : check.invalidReason().name(),
                check.skippedReason() == null ? null : check.skippedReason().name(),
                check.startedAt(),
                check.finishedAt());
        }
    }

    /**
     * 작업을 만드는 요청이다. {@code conversationMode}, {@code missedPolicy}, {@code notify} 는 비우면 기본값이다. 에이전트는
     * 받지 않고 요청자의 기본 비서로 정한다(비서 중심 대화 스펙 REQ7). 옛 화면이 보내는 {@code agentCode} 는 모르는 칸이라 버린다.
     *
     * @param title 앞뒤 공백을 떼고 저장한다
     * @param notifyPolicy JSON 이름은 {@code notify} 다. {@code Object.notify()} 와 겹쳐 record 이름을 달리한다
     * @param modelTier 발화하는 대화를 고를 모델 단계. 비우면 작업의 단계를 지운다
     */
    public record TaskRequest(
        @NotBlank @Size(max = Task.TITLE_MAX) String title,
        @NotBlank @Size(max = Task.INSTRUCTION_MAX) String instruction,
        @NotNull @Valid ScheduleRequest schedule,
        ConversationMode conversationMode,
        MissedPolicy missedPolicy,
        @JsonProperty("notify") NotifyPolicy notifyPolicy,
        ModelTier modelTier) {

        public TaskInput toInput() {
            return new TaskInput(
                title,
                instruction,
                schedule.toInput(),
                conversationMode,
                missedPolicy,
                notifyPolicy,
                modelTier);
        }
    }

    /**
     * 작업을 고치는 요청이다. {@code baseHash} 밖의 칸은 {@link TaskRequest} 와 같다.
     *
     * @param baseHash 화면이 읽은 {@link TaskView#contentHash()}. 그사이 내용이 바뀌었으면 저장하지 않는다
     * @param confirmInstruction 비서가 적은 지시를 보고 맞다고 확인했으면 참. 비우면 확인하지 않은 것이다
     */
    public record UpdateTaskRequest(
        @NotBlank @Size(max = Task.TITLE_MAX) String title,
        @NotBlank @Size(max = Task.INSTRUCTION_MAX) String instruction,
        @NotNull @Valid ScheduleRequest schedule,
        ConversationMode conversationMode,
        MissedPolicy missedPolicy,
        @JsonProperty("notify") NotifyPolicy notifyPolicy,
        ModelTier modelTier,
        @NotBlank String baseHash,
        Boolean confirmInstruction) {

        public TaskInput toInput() {
            return new TaskInput(
                title,
                instruction,
                schedule.toInput(),
                conversationMode,
                missedPolicy,
                notifyPolicy,
                modelTier);
        }
    }

    /**
     * 작업의 시각이다. {@code CRON} 은 {@code cron} 을, {@code ONCE} 는 {@code fireAt} 을 채운다.
     *
     * @param fireAt 서비스 시간대의 날짜와 시각
     * @param endDate {@code CRON} 을 끝내는 날. 비우면 끝없이 되풀이한다
     * @param timeZone 옛 화면의 호환을 위해 받는 시간대 이름
     */
    public record ScheduleRequest(@NotNull TriggerType type, String cron, LocalDateTime fireAt, LocalDate endDate, String timeZone) {

        ScheduleInput toInput() {
            return new ScheduleInput(type, cron, fireAt, endDate, timeZone);
        }
    }

    /**
     * 저장된 시각을 서비스 시간대로 표시한다.
     *
     * @param fireAt 저장한 UTC 시각을 서비스 시간대로 바꾼 값. {@code CRON} 이면 null
     * @param endDate {@code CRON} 을 끝내는 날. 끝이 없으면 null
     */
    public record ScheduleView(TriggerType type, String cron, LocalDateTime fireAt, LocalDate endDate) {

        static ScheduleView from(Task task, ZoneId zone) {
            return new ScheduleView(
                task.type(),
                task.cronExpr(),
                task.fireAt() == null ? null : LocalDateTime.ofInstant(task.fireAt(), zone),
                task.endDate());
        }
    }

    /**
     * 작업 목록과 하루 합계다.
     *
     * @param dailyUsed 켜진 되풀이 작업(아침 브리핑 제외)이 가장 많이 도는 하루의 횟수
     * @param dailyLimit 하루 발화 상한
     */
    public record TaskListView(List<TaskView> tasks, int dailyUsed, int dailyLimit) {

        public static TaskListView from(TaskOverview overview, ZoneId zone) {
            return new TaskListView(overview.tasks().stream().map(task -> TaskView.from(task, zone)).toList(), overview.dailyUsed(), overview.dailyLimit());
        }
    }

    /**
     * 지켜보기의 마지막 확인이다.
     *
     * @param state 그때 본 상태나 막힌 까닭. 확인하지 못했으면 null
     * @param blocked 사이트가 막아 멈춘 채인가
     */
    public record WatchCheckView(Instant checkedAt, String state, boolean blocked) {
    }

    /**
     * 작업이 묻지 않고 써도 되는 곳이다. 비서가 대화에서 정하고 화면은 보이기만 한다.
     *
     * @param id 문서 번호. 서버는 이 번호와 같은 곳에만 쓴다
     * @param link 그 문서를 여는 주소. 만들지 못했으면 null
     */
    public record WriteTargetView(String id, String tab, String title, String link) {

        static WriteTargetView from(WriteTarget target) {
            return target == null ? null : new WriteTargetView(target.id(), target.tab(), target.title(), target.link());
        }
    }

    /**
     * 작업 한 줄이다.
     *
     * @param id 작업의 공개 식별자
     * @param agentCode 에이전트 행이 없으면 null
     * @param agentName 에이전트 행이 없으면 null
     * @param ended 종료일까지 다 돌아 더 실행하지 않는가
     * @param nextFireAt 다음 예정 시각. 없거나 끝났으면 null
     * @param lastFiredAt 마지막으로 처리한 예정 시각. 없으면 null
     * @param notifyPolicy JSON 이름은 {@code notify} 다
     * @param modelTier 발화하는 대화를 고를 모델 단계. 비었으면 null
     * @param contentHash 고칠 수 있는 내용의 지문. 고칠 때 {@code baseHash} 로 돌려받는다
     * @param kind {@code TURN} 보통 작업, {@code WATCH} 조건 지켜보기
     * @param dailyRuns 가장 많이 도는 하루의 횟수. 한 번 도는 작업은 null
     * @param lastCheck 지켜보기의 마지막 확인. 보통 작업이거나 아직 확인하지 않았으면 null
     * @param instructionUnconfirmed 비서가 적은 지시를 사용자가 화면에서 아직 확인하지 않았고, 확인하면 지시대로 바깥 서비스에 쓸 수 있는 작업인가. 사용자가 대화에서 쓴 글을 근거로 이미 열린 작업도 참이다
     * @param instructionFromRequest {@code instructionUnconfirmed} 인 작업에 사용자가 대화에서 직접 쓴 글이 근거로 있는가. 그 글이 시킨 일은 확인하기 전에도 한다
     * @param writeTarget 묻지 않고 써도 되는 곳. 정하지 않았으면 null
     */
    public record TaskView(
        UUID id,
        String title,
        String agentCode,
        String agentName,
        String instruction,
        TaskState state,
        ScheduleView schedule,
        boolean ended,
        Instant nextFireAt,
        Instant lastFiredAt,
        ConversationMode conversationMode,
        MissedPolicy missedPolicy,
        @JsonProperty("notify") NotifyPolicy notifyPolicy,
        ModelTier modelTier,
        Instant createdAt,
        String contentHash,
        TaskKind kind,
        Integer dailyRuns,
        WatchCheckView lastCheck,
        boolean instructionUnconfirmed,
        boolean instructionFromRequest,
        WriteTargetView writeTarget) {

        public static TaskView from(TaskDetail detail, ZoneId zone) {
            Task task = detail.task();
            Agent agent = detail.agent();
            LastSeen seen = detail.lastSeen();
            DirectedWriteScope scope = DirectedWriteScope.of(task);
            return new TaskView(
                task.publicId(),
                task.title(),
                agent == null ? null : agent.code(),
                agent == null ? null : agent.name(),
                task.instruction(),
                task.state(),
                ScheduleView.from(task, zone),
                detail.ended(),
                detail.ended() ? null : task.nextFireAt(),
                task.lastFiredAt(),
                task.conversationMode(),
                task.missedPolicy(),
                task.notifyPolicy(),
                task.modelTier(),
                task.createdAt(),
                task.contentHash(),
                task.kind(),
                detail.dailyRuns(),
                seen == null ? null : new WatchCheckView(seen.at(), seen.state(), seen.blocked()),
                scope.awaitsConfirmation(),
                scope.directedByRequest(),
                WriteTargetView.from(task.writeTarget()));
        }
    }

    /**
     * 발화 한 번이다.
     *
     * @param id 발화의 공개 식별자
     * @param reason {@code SKIPPED} 와 {@code FAILED} 의 까닭. enum 이름 그대로 싣고 화면이 문구로 바꾼다. 없으면 null
     * @param conversationId 결과를 남긴 대화의 공개 식별자. 없으면 null
     */
    public record TaskRunView(
        UUID id,
        Instant scheduledFor,
        TaskRunStatus status,
        String reason,
        UUID conversationId,
        Instant startedAt,
        Instant finishedAt) {

        public static TaskRunView from(TaskRunDetail detail) {
            TaskRun run = detail.run();
            return new TaskRunView(
                run.publicId(),
                run.scheduledFor(),
                run.status(),
                run.reason() == null ? null : run.reason().name(),
                detail.conversationId(),
                run.startedAt(),
                run.finishedAt());
        }
    }

    /** 발화 하나가 바깥 서비스에 한 일이다. 부른 순이다. */
    public record TaskRunWriteList(List<TaskRunWriteView> writes) {

        public static TaskRunWriteList from(List<RunWrite> writes) {
            return new TaskRunWriteList(writes.stream().map(TaskRunWriteView::from).toList());
        }
    }

    /**
     * 바깥 서비스에 한 일 하나다.
     *
     * @param service 플러그인 이름
     * @param title 무엇을 했는지. 도구 이름이 아니라 사람이 읽는 제목이다
     * @param items 대상 이름. 대화를 지워 원문이 없으면 비어 있다
     */
    public record TaskRunWriteView(
        String service, String title, List<String> items, WorkLogResult result, RunWriteUndo undo, Instant occurredAt) {

        static TaskRunWriteView from(RunWrite write) {
            return new TaskRunWriteView(write.service(), write.title(), write.items(), write.result(), write.undo(), write.occurredAt());
        }
    }
}
