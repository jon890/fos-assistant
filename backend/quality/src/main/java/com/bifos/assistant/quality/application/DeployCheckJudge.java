package com.bifos.assistant.quality.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.ChildObservation;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.quality.application.dto.FeatureVerdict;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.domain.type.CheckReason;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 배포 뒤 확인의 기능별 규칙 판정이다(docs/features/admin/agent-quality/design.md 의 「기능별 문항과 판정」). 네트워크와 DB 를 쓰지 않는다.
 *
 * <p>판정 모델을 쓰지 않는다. 기능이 동작했는지를 실행 사건, 결과물, 만들어진 데이터로만 본다.
 */
@Component
public class DeployCheckJudge {

    static final String WEB_SEARCH = "web_search";

    static final String FILE_SPACE_PUT = McpToolName.FILE_SPACE_PUT.wire();

    static final String ATTACHMENT_INSPECT = McpToolName.ATTACHMENT_INSPECT.wire();

    static final String TASK_LIST = McpToolName.TASK_LIST.wire();

    static final String IMAGE_KIND = "IMAGE";

    static final String IMAGE_GENERATE = McpToolName.IMAGE_GENERATE.wire();

    /** 그림 도구가 서비스 한도로 실패했다는 도구 상태다. */
    static final String QUOTA_EXHAUSTED = "QUOTA_EXHAUSTED";

    /** 실행 줄과 발화 줄이 성공으로 끝난 상태 이름이다. */
    static final String SUCCEEDED = "SUCCEEDED";

    private static final Set<String> HERMES_TIMEOUTS = Set.of("HERMES_RUN_TIMEOUT");

    private static final Set<String> BUSY_CODES = Set.of("USER_BUSY", "CONVERSATION_BUSY");


    /** 기능 하나를 판정한다. 실패·시간 초과·승인 카드는 어느 turn 하나라도 해당하면 기능 규칙보다 먼저 본다. */
    public FeatureVerdict judge(QualityFeature feature, CheckObservation observation) {
        FeatureVerdict common = common(observation);
        if (common != null) {
            return common;
        }
        return switch (feature) {
            case SEARCH -> search(lastTurn(observation));
            case DELEGATION -> delegation(observation);
            case FILE_PUT -> filePut(observation);
            case IMAGE -> image(lastTurn(observation));
            case MEMORY_READ -> containsOrFail(lastTurn(observation), DeployCheckItems.MEMORY_FACT, CheckReason.FACT_MISSING);
            case TASK_FIRE -> taskFire(observation);
            case PHOTO_INSPECT -> photoInspect(lastTurn(observation));
            case TOOL_DISCOVERY -> observation.turns().stream().anyMatch(turn -> completed(turn, TASK_LIST))
                ? FeatureVerdict.passed()
                : FeatureVerdict.failed(CheckReason.NO_TOOL);
        };
    }


    private static FeatureVerdict common(CheckObservation observation) {
        if (observation.timedOut()) {
            return FeatureVerdict.timedOut(CheckReason.TIMED_OUT);
        }
        for (TurnObservation turn : observation.turns()) {
            if (turn.errorCode() != null && HERMES_TIMEOUTS.contains(turn.errorCode())) {
                return FeatureVerdict.timedOut(CheckReason.HERMES_TIMEOUT);
            }
            if (turn.errorCode() != null && BUSY_CODES.contains(turn.errorCode())) {
                return FeatureVerdict.failed(CheckReason.BUSY);
            }
            if (quotaExhausted(turn.errorCode())) {
                return FeatureVerdict.failed(CheckReason.MODEL_QUOTA_EXHAUSTED);
            }
            if (turn.errorCode() != null || (turn.executionStatus() != null && !SUCCEEDED.equals(turn.executionStatus()))) {
                return FeatureVerdict.failed(CheckReason.RUN_FAILED);
            }
        }
        if (observation.turns().stream().anyMatch(TurnObservation::approvalRequested)) {
            return FeatureVerdict.failed(CheckReason.APPROVAL_REQUESTED);
        }
        return null;
    }


    private static FeatureVerdict search(TurnObservation turn) {
        if (!completed(turn, WEB_SEARCH)) {
            return FeatureVerdict.failed(CheckReason.NO_SEARCH);
        }
        return sourceLinks(turn.answer()).isEmpty() ? FeatureVerdict.failed(CheckReason.NO_SOURCES) : FeatureVerdict.passed();
    }


    /** 위임은 사용자 turn 의 트리에 성공한 위임 자식이 있고, 그 결과가 대화에 전해져야 통과다. */
    private static FeatureVerdict delegation(CheckObservation observation) {
        if (observation.turns().isEmpty()) {
            return FeatureVerdict.failed(CheckReason.NO_CHILD);
        }
        List<ChildObservation> delegated = observation.turns().getFirst().children().stream()
            .filter(ChildObservation::delegated)
            .toList();
        if (delegated.isEmpty()) {
            return FeatureVerdict.failed(CheckReason.NO_CHILD);
        }
        if (delegated.stream().noneMatch(child -> SUCCEEDED.equals(child.status()))) {
            boolean quota = delegated.stream().anyMatch(child -> quotaExhausted(child.errorCode()));
            return FeatureVerdict.failed(quota ? CheckReason.MODEL_QUOTA_EXHAUSTED : CheckReason.CHILD_FAILED);
        }
        return observation.delivered() ? FeatureVerdict.passed() : FeatureVerdict.failed(CheckReason.NOT_DELIVERED);
    }


    private static FeatureVerdict filePut(CheckObservation observation) {
        boolean called = observation.turns().stream().anyMatch(turn -> completed(turn, FILE_SPACE_PUT));
        return called && observation.vaultRows() > 0 ? FeatureVerdict.passed() : FeatureVerdict.failed(CheckReason.NO_VAULT_ROW);
    }


    private static FeatureVerdict image(TurnObservation turn) {
        if (turn.artifactKinds().contains(IMAGE_KIND)) {
            return FeatureVerdict.passed();
        }
        boolean quota = !completed(turn, IMAGE_GENERATE) && turn.tools().stream().anyMatch(tool -> QUOTA_EXHAUSTED.equals(tool.status()));
        return FeatureVerdict.failed(quota ? CheckReason.IMAGE_QUOTA_EXHAUSTED : CheckReason.NO_IMAGE);
    }


    private static FeatureVerdict taskFire(CheckObservation observation) {
        boolean fired = SUCCEEDED.equals(observation.taskRunStatus()) && observation.taskRunExecutionId() != null;
        if (fired) {
            return FeatureVerdict.passed();
        }
        return FeatureVerdict.failed(
            quotaExhausted(observation.taskRunErrorCode()) ? CheckReason.MODEL_QUOTA_EXHAUSTED : CheckReason.TASK_NOT_SUCCEEDED);
    }


    /** 실행이 모델의 사용 한도로 실패했는가. Hermes 가 스스로 적은 한도만 이 코드로 남는다. */
    private static boolean quotaExhausted(String errorCode) {
        return ErrorCode.MODEL_QUOTA_EXHAUSTED.name().equals(errorCode);
    }


    /** 사진을 묻는 turn(마지막 turn)이 원본 조회 도구를 끝냈고 답에 심은 글자가 있어야 통과다. */
    private static FeatureVerdict photoInspect(TurnObservation turn) {
        if (!completed(turn, ATTACHMENT_INSPECT)) {
            return FeatureVerdict.failed(CheckReason.NO_INSPECT);
        }
        return containsOrFail(turn, DeployCheckItems.PHOTO_MARKER, CheckReason.MARKER_MISSING);
    }


    private static FeatureVerdict containsOrFail(TurnObservation turn, String word, CheckReason reason) {
        return turn.answer().contains(word) ? FeatureVerdict.passed() : FeatureVerdict.failed(reason);
    }


    /** 그 도구의 끝 사건이 실패 없이 하나라도 있는가. */
    private static boolean completed(TurnObservation turn, String toolName) {
        return turn.tools().stream().anyMatch(tool -> !tool.failed() && toolName.equals(withoutMcpPrefix(tool.toolName())));
    }


    /** Hermes 가 붙인 서버 이름을 빼고 도구 이름을 비교한다. */
    private static String withoutMcpPrefix(String name) {
        String prefix = "mcp__";
        if (name == null || !name.startsWith(prefix)) {
            return name;
        }
        int separator = name.indexOf("__", prefix.length());
        return separator > prefix.length() ? name.substring(separator + 2) : name;
    }


    private static TurnObservation lastTurn(CheckObservation observation) {
        return observation.turns().isEmpty()
            ? new TurnObservation("", SUCCEEDED, null, List.of(), List.of(), List.of(), false)
            : observation.turns().getLast();
    }


    /** 답에 든 바깥 주소다. 답변 품질 묶음과 같은 규칙이다. */
    static List<String> sourceLinks(String answer) {
        return AnswerQualityJudge.sourceLinks(List.of(answer));
    }
}
