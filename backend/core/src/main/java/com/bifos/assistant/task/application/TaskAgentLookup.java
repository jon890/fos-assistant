package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.task.application.dto.LastSeen;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.application.dto.TaskOverview;
import com.bifos.assistant.task.application.dto.TaskTarget;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트의 예약 작업 도구가 대상을 찾고 결과 칸을 만든다(서비스 개념 설계의 「PR2 예약 작업 도구」).
 *
 * <p>요청자의 지우지 않은 일반 예약 작업만 본다. 매일 깨우기와 남의 작업은 없는 것과 같다. 제목과 지시문은 암호문이라 읽는 트랜잭션
 * 안에서 결과 칸까지 만든다.
 */
@Component
@RequiredArgsConstructor
class TaskAgentLookup {
    private static final Pattern UUID_TEXT = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final TaskService service;
    private final TypedMessages typed;


    /** 번호가 맞으면 그 작업, 아니면 이름이 똑같은(앞뒤 공백과 대소문자 무시) 작업이다. */
    @Transactional(readOnly = true)
    TaskTarget find(CurrentUser user, String ref) {
        List<Task> owned = owned(user);
        String key = ref.strip();
        if (UUID_TEXT.matcher(key).matches()) {
            UUID id = UUID.fromString(key);
            List<Task> byId = owned.stream().filter(task -> task.publicId().equals(id)).toList();
            if (!byId.isEmpty()) {
                return new TaskTarget(id, List.of());
            }
        }
        List<Task> byTitle = owned.stream()
            .filter(task -> task.title().strip().toLowerCase(Locale.ROOT).equals(key.toLowerCase(Locale.ROOT)))
            .toList();
        if (byTitle.size() == 1) {
            return new TaskTarget(byTitle.getFirst().publicId(), List.of());
        }
        return new TaskTarget(null, byTitle.stream().map(this::candidate).toList());
    }


    /**
     * 이름(앞뒤 공백과 대소문자 무시)과 시각이 같은 작업이다. 에이전트가 같은 만들기를 다시 불러도 두 번 만들지 않으려고 본다.
     *
     * @param fireAt {@code 2026-11-21T07:00} 꼴. 작업의 시간대로 견준다
     * @param watch 조건 지켜보기를 만드는가. 같은 이름의 보통 작업과 섞지 않는다
     */
    @Transactional(readOnly = true)
    Optional<UUID> sameTask(CurrentUser user, String title, String cron, String fireAt, boolean watch) {
        String key = title.strip().toLowerCase(Locale.ROOT);
        return owned(user).stream()
            .filter(task -> (task.kind() == TaskKind.WATCH) == watch)
            .filter(task -> task.title().strip().toLowerCase(Locale.ROOT).equals(key))
            .filter(task -> cron != null
                ? task.type() == TriggerType.CRON && cron.strip().equals(task.cronExpr())
                : task.type() == TriggerType.ONCE && task.fireAt() != null
                    && LocalDateTime.ofInstant(task.fireAt(), serviceTime.zone()).toString().startsWith(fireAt.strip()))
            .map(Task::publicId)
            .findFirst();
    }


    /** 목록 도구의 결과 칸이다. 하루 합계는 화면과 같은 계산이다. */
    @Transactional(readOnly = true)
    Map<String, Object> list(CurrentUser user) {
        TaskOverview overview = service.overview(user);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("daily_used", overview.dailyUsed());
        body.put("daily_limit", overview.dailyLimit());
        SortedMap<Long, String> requests = typed.originals(user.id(),
            overview.tasks().stream().flatMap(detail -> detail.task().requestMessageIds().stream()).collect(Collectors.toSet()));
        body.put("tasks", overview.tasks().stream().map(detail -> withRequest(detail, requests)).toList());
        return body;
    }


    /**
     * 작업 하나를 읽는 결과 칸이다. 목록의 칸에 지시문과, 화면의 고치기가 쓰는 것과 같은 지문을 더한다. 지시문은 비서가 적었을 수 있어 바깥에서 읽은 글이 섞일 수 있고, 읽기만 한 비서가 그 일을 바로
     * 하지 않아야 해서 감싼다(rule-55).
     */
    @Transactional(readOnly = true)
    Map<String, Object> read(CurrentUser user, UUID taskId) {
        TaskDetail detail = service.get(user, taskId);
        Map<String, Object> item = withRequest(detail, typed.originals(user.id(), Set.copyOf(detail.task().requestMessageIds())));
        item.put("instruction", ExternalData.wrap(detail.task().instruction()));
        item.put("base_hash", detail.task().contentHash());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("task", item);
        return body;
    }


    /** 작업의 요약에 지켜보기면 저장한 부탁을 더한다. */
    private Map<String, Object> withRequest(TaskDetail detail, Map<Long, String> requests) {
        Map<String, Object> item = summary(detail);
        if (detail.task().kind() == TaskKind.WATCH) {
            item.put("request", detail.task().requestMessageIds().stream().map(id -> requestItem(id, requests.get(id))).toList());
        }
        return item;
    }


    /** 저장한 부탁 하나다. 사용자가 직접 쓴 글이라 감싸지 않는다. 지워졌거나 읽을 수 없으면 글 대신 그렇다고 적는다. */
    private static Map<String, Object> requestItem(Long id, String text) {
        return text == null ? Map.of("id", id, "deleted", true) : Map.of("id", id, "text", text);
    }


    /** 하루 한도로 거절할 때 사용자가 무엇을 멈출지 고를 재료다. */
    @Transactional(readOnly = true)
    Map<String, Object> dailyRoom(CurrentUser user, String message) {
        TaskOverview overview = service.overview(user);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "daily_limit");
        body.put("message", message);
        body.put("daily_limit", overview.dailyLimit());
        body.put("daily_used", overview.dailyUsed());
        body.put("daily_remaining", Math.max(0, overview.dailyLimit() - overview.dailyUsed()));
        body.put("watches", overview.tasks().stream()
            .filter(detail -> detail.task().kind() == TaskKind.WATCH && detail.task().state() == TaskState.ACTIVE)
            .map(this::summary)
            .toList());
        return body;
    }


    /** 바꾼 뒤 결과에 실을 칸이다. */
    @Transactional(readOnly = true)
    Map<String, Object> summary(CurrentUser user, UUID taskId) {
        return summary(service.get(user, taskId));
    }


    private List<Task> owned(CurrentUser user) {
        return tasks.findByOwnerUserIdAndKindInAndStateNotOrderByIdDesc(user.id(), TaskKind.USER_KINDS, TaskState.ARCHIVED);
    }


    private Map<String, Object> summary(TaskDetail detail) {
        Task task = detail.task();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", task.publicId().toString());
        item.put("title", task.title());
        item.put("state", task.state().name());
        item.put("schedule", task.type() == TriggerType.CRON
            ? "cron " + task.cronExpr() + " (" + serviceTime.zone().getId() + ")"
            : "once " + local(task.fireAt()));
        item.put("next_run", local(task.nextFireAt()));
        item.put("notify", task.notifyPolicy().name().toLowerCase(Locale.ROOT));
        if (detail.dailyRuns() != null) {
            item.put("daily_runs", detail.dailyRuns());
        }
        if (task.kind() == TaskKind.WATCH) {
            LastSeen seen = detail.lastSeen();
            item.put("watch", true);
            item.put("created", local(task.createdAt()));
            item.put("last_checked", seen == null ? null : local(seen.at()));
            // 바깥 화면에서 온 글이라 감싼다(rule-55)
            item.put("last_state", seen == null || seen.state() == null ? null : ExternalData.wrap(seen.state()));
            item.put("site_blocked", seen != null && seen.blocked());
        }
        item.put("link", link(task.publicId()));
        if (task.startText() != null) {
            item.put("start_text", task.startText());
        }
        return item;
    }


    private Map<String, Object> candidate(Task task) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", task.publicId().toString());
        item.put("title", task.title());
        item.put("next_run", local(task.nextFireAt()));
        return item;
    }


    /** 서비스 시간대로 적은 시각이다. 없으면 null 이다. */
    String local(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, serviceTime.zone()).format(LOCAL) + " (" + serviceTime.zone().getId() + ")";
    }


    static String link(UUID taskId) {
        return "/tasks/" + taskId;
    }
}
