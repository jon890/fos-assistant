package com.bifos.assistant.task.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** {@link BriefingStops} 가 멈춘 일을 모으는 동안 쓰는 값이다. 그 파일이 길이 상한을 넘지 않게 따로 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingStopTypes {

    private static final int PLACE_LIMIT = 20;
    private static final int NAME_LIMIT = 30;


    /** 이름 후보에 쓰는 글의 첫 줄을 코드 포인트 수로 자른다. 비서의 제안으로 시작한 글은 목표 글의 첫 줄이다. */
    static String firstLine(String text, int limit) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String line = SuggestionStartText.withoutHead(text.strip()).lines().findFirst().orElse("").strip();
        return line.codePointCount(0, line.length()) <= limit ? line : line.substring(0, line.offsetByCodePoints(0, limit));
    }


    /** 묶은 일 하나를 {@code r<번호>} 의 멈춘 일로 바꾼다. */
    static Stop stop(int number, Picked work, String place) {
        Found lead = work.lead();
        return new Stop("r" + number, work.name(), place, lead.at(), work.defaultChat(), work.keys(), lead.key(), lead.conversationId(),
            lead.work());
    }


    /**
     * 바로 다음 내 글로 돈 turn 이 같은 플러그인을 썼거나 둘 다 「내 브라우저」 로 같은 사이트(등록 도메인)를 썼는가. 그러면 선택 카드가 이어진 것으로 뺀다.
     * 다른 사이트로 넘어갔거나 어느 쪽이든 사이트가 적히지 않았으면 이어진 것으로 보지 않는다(resume-yesterday 스펙 DECISION20).
     */
    static boolean continued(Set<Long> roots, List<AgentExecution> nextTurns, Map<Long, Set<String>> plugins, Map<Long, Set<String>> browserSites) {
        Set<String> used = roots.stream().flatMap(root -> plugins.getOrDefault(root, Set.of()).stream()).collect(Collectors.toSet());
        Set<String> usedSites = roots.stream().flatMap(root -> browserSites.getOrDefault(root, Set.of()).stream()).collect(Collectors.toSet());
        return nextTurns.stream().map(AgentExecution::treeRootId).anyMatch(next -> browserSites.getOrDefault(next, Set.of()).stream().anyMatch(usedSites::contains)
            || plugins.getOrDefault(next, Set.of()).stream().anyMatch(used::contains));
    }


    /**
     * 만료된 로그인 뒤 바로 다음 내 글로 돈 turn 이 그 일을 이어 갔는가. {@link #continued} 와 같되 비서가 낸 카드의 플러그인 번호는 사이트와 상관없이 같으므로 세지
     * 않는다.
     */
    static boolean loginContinued(Set<Long> roots, List<AgentExecution> nextTurns, Map<Long, Set<String>> plugins, Map<Long, Set<String>> browserSites) {
        Map<Long, Set<String>> sitePlugins = new HashMap<>();
        plugins.forEach((root, ids) -> sitePlugins.put(root,
            ids.stream().filter(id -> !ControlPlaneActions.CONNECTOR_ID.equals(id)).collect(Collectors.toSet())));
        return continued(roots, nextTurns, sitePlugins, browserSites);
    }


    /**
     * 브라우저 도구 끝 줄의 {@code detail} 에서 사이트(등록 도메인)를 꺼낸다. 탭 닫기는 호스트 여럿을 쉼표로 잇는다. 호스트가 아닌 글(차례 기다림의 안내)과
     * 공개 접미사 아래가 아닌 호스트는 버린다.
     */
    static Set<String> sites(String detail) {
        if (detail == null || detail.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(detail.split(",")).map(String::strip).map(LoginSites::site).flatMap(Optional::stream).collect(Collectors.toSet());
    }


    /** 일의 마지막에 시작한 실행이 실패했으면 비운다. 아직 도는 실행이 있으면 선택 카드를 뺀다. */
    static List<Found> live(List<Found> stops, Collection<AgentExecution> runs) {
        return switch (workRun(stops, runs)) {
            case FAILED -> List.of();
            case RUNNING -> stops.stream().filter(stop -> !stop.ask()).toList();
            case IDLE -> stops;
        };
    }


    /** 그 일의 실행 상태다. 읽은 실행 가운데 그 일의 루트에 든 것과 카드의 하위 작업을 본다. */
    static WorkRun workRun(List<Found> stops, Collection<AgentExecution> runs) {
        Set<Long> roots = stops.stream().flatMap(stop -> stop.roots().stream()).collect(Collectors.toSet());
        List<AgentExecution> workRuns = Stream.concat(
            runs.stream().filter(run -> roots.contains(run.treeRootId())),
            stops.stream().map(Found::card).filter(Objects::nonNull).flatMap(card -> card.members().stream())).toList();
        boolean failed = workRuns.stream()
            .max(Comparator.comparing(AgentExecution::startedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(AgentExecution::id))
            .filter(run -> run.status() == ExecutionStatus.FAILED)
            .isPresent();
        if (failed) {
            return WorkRun.FAILED;
        }
        return workRuns.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING) ? WorkRun.RUNNING : WorkRun.IDLE;
    }


    /** 이름 후보로 쓰는 내 질문의 첫 줄이다. 대표 멈춤의 루트가 사람 질문에서 시작하지 않았으면 비어 있다. */
    static Optional<String> question(Found lead, Map<Long, AgentExecution> runs, AnswerTexts texts) {
        AgentExecution root = lead.nameRoot() == null ? null : runs.get(lead.nameRoot());
        if (root == null || root.questionMessageId() == null || root.conversationId() == null) {
            return Optional.empty();
        }
        String text = texts.ofMessages(root.conversationId(), List.of(root.questionMessageId())).get(root.questionMessageId());
        return Optional.ofNullable(firstLine(text, NAME_LIMIT));
    }


    static String questionPlace(List<AskContent.Question> questions) {
        if (questions.isEmpty()) {
            return "";
        }
        AskContent.Question first = questions.getFirst();
        return first.header() != null && !first.header().isBlank() ? first.header() : firstLine(first.text(), PLACE_LIMIT);
    }


    /**
     * 카드 하나다.
     *
     * @param work 일 열쇠
     * @param name 일 카드의 큰 작업 이름(없으면 첫 하위 작업 이름)이나 맡긴 일의 작업 이름. 없으면 null
     */
    record Card(String work, TaskCardState state, String name, List<AgentExecution> members) {

        static Card of(TaskCardBundle bundle) {
            TaskCardView view = bundle.view();
            String work = view.answerExecutionId() != null ? "answer:" + view.answerExecutionId()
                : view.taskId() != null ? "task:" + view.taskId() : "work:" + view.workId();
            String name = view.taskId() == null && view.workId() != null
                ? Optional.ofNullable(view.workTitle()).filter(title -> !title.isBlank())
                    .or(() -> view.subtasks().stream().map(SubtaskLineView::name).filter(Objects::nonNull).findFirst())
                    .orElse(null)
                : view.title();
            return new Card(work, view.state(), name, bundle.members());
        }
    }

    /**
     * 멈춤 하나다.
     *
     * @param roots 이 멈춤을 낸 실행 트리의 루트. 결과를 전한 답이면 원래 루트도 든다
     * @param nameRoot 이름 후보로 질문을 읽을 루트
     * @param actionId 승인과 넘기기 줄의 공개 번호. 멈춘 자리를 트랜잭션 밖에서 읽는다
     * @param place 선택 카드와 질문의 멈춘 자리
     * @param expiredAt 만료 승인이나 비서의 만료된 로그인 카드가 만료된 시각. 하위 작업의 로그인 카드는 그 하위 작업의 상태로 보므로 null
     * @param askIndex 선택 카드의 답하지 않은 첫 카드 순번. 선택 카드가 아니면 null
     */
    record Found(String key, Instant at, Long conversationId, String work, Card card, Set<Long> roots, Long nameRoot, UUID actionId,
        String place, Instant expiredAt, Integer askIndex) {

        boolean ask() {
            return askIndex != null;
        }
    }

    record Picked(Found lead, List<String> keys, String name, boolean defaultChat) {
    }

    /**
     * 후보 하나를 넣었는지와 뺀 까닭이다. 로그에만 쓴다.
     *
     * @param result {@code KEPT}, 아니면 뺀 까닭의 분류(예: {@code HANDOFF_CLOSED_PLUGIN_SUCCEEDED}, {@code CONTINUED}, {@code WORK_FAILED})
     */
    record Verdict(String key, String work, String result) {
    }

    /** 일의 마지막 실행 상태다. 실패했으면 그 일의 멈춤이 모두 풀리고, 아직 돌면 선택 카드가 풀린다. */
    enum WorkRun {
        FAILED,
        RUNNING,
        IDLE
    }
}
