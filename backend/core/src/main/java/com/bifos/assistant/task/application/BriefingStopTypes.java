package com.bifos.assistant.task.application;

import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** {@link BriefingStops} 가 멈춘 일을 모으는 동안 쓰는 값이다. 그 파일이 길이 상한을 넘지 않게 따로 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingStopTypes {

    private static final int PLACE_LIMIT = 20;


    /** 이름 후보에 쓰는 글의 첫 줄을 코드 포인트 수로 자른다. */
    static String firstLine(String text, int limit) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String line = text.strip().lines().findFirst().orElse("").strip();
        return line.codePointCount(0, line.length()) <= limit ? line : line.substring(0, line.offsetByCodePoints(0, limit));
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
     * @param expiredAt 만료 승인이 만료된 시각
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
