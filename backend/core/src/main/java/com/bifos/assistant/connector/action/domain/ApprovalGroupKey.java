package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 승인 줄을 묶는 열쇠다. 대화의 묶음 카드(웹 {@code approval-grouping.ts})와 같은 규칙으로, 같은 답(트리 루트), 같은 플러그인, 같은 도구의 줄이 한 묶음이다.
 * 원고 저장, 금융과 구매, 도구 이름 없는 줄은 대화에서도 한 장씩이라 혼자 묶음이다. 금융 요약은 위험도 {@code FINANCIAL} 인 줄에만 붙으므로 위험도로 같은 줄을 뺀다.
 *
 * <p>완료한 일의 승인 묶음과 작업 보드의 대기 묶음이 이 한 벌을 쓴다. 그래서 대기에서 완료로 옮겨 가도 같은 줄은 같은 갈래에 든다
 * (docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」, 「실행하지 못한 승인」 끝 문단).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ApprovalGroupKey {
    /** 사람이 승인해 실행까지 간 줄의 갈래다. */
    public static final String EXECUTED = "executed";
    /** 사람이 그만뒀거나 기한이 지난 줄의 갈래다. */
    public static final String DROPPED = "dropped";
    /** 아직 끝나지 않은 줄(답을 기다림, 실행 중, 사람 기다림, 넘기기가 열림)의 갈래다. 작업 보드의 대기와 진행 중 묶음이 쓴다. */
    public static final String OPEN = "open";


    /**
     * @param root 승인 카드를 띄운 실행의 트리 루트. 찾지 못했으면 그 실행 번호
     * @param outcome 결과 갈래. 실행한 줄, 그만둔 줄, 열린 줄, 실행하지 못한 줄({@link #unexecuted})은 한 묶음에 섞지 않는다
     */
    public static String of(UUID publicId, Long root, String connectorId, String toolName, ToolRisk risk, boolean contentDraft,
        String outcome) {
        boolean single = contentDraft || toolName == null || risk == ToolRisk.FINANCIAL || risk == ToolRisk.PURCHASE;
        return single ? publicId.toString() : root + "\u0000" + connectorId + "\u0000" + toolName + "\u0000" + outcome;
    }


    /**
     * 실행하지 못한 줄의 갈래다. 묶음이 보이는 까닭이 하나이게 까닭 코드마다 나눈다. 실행하지 못한 줄이 아니면 null 이다.
     */
    public static String unexecuted(ActionStatus status, String errorCode) {
        return ConnectorAction.unexecuted(status, errorCode) ? "unexecuted:" + errorCode : null;
    }
}
