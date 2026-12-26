package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 일 카드의 하위 작업 줄 하나다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」). 화면은 큰 작업 카드 단계가 그린다.
 *
 * @param progress 진행 중이거나 확인 필요인 줄의 한 줄. 없으면 null
 * @param handoffIds 이 줄의 열린 넘기기 공개 번호
 * @param approvalIds 이 줄의 승인 카드 공개 번호
 * @param offerIds 이 줄의 하위 작업 실행이 띄운 상품 고르기 카드 공개 번호. 만든 차례다. 웹은 이 카드를 답 아래가 아니라 줄 안에 그린다
 * @param asks 이 줄의 하위 작업 실행(자신과 손자)이 올린 질문. 올린 순서다
 * @param report 맡은 에이전트가 {@code agent_report} 로 남긴 마지막 보고. 없거나 이어서 도는 줄에 새 보고가 아직 없으면 null
 * @param stepCount 이 하위 작업의 모든 실행(손자 포함)이 마친 도구 호출 수
 * @param lastStepAt 이 하위 작업의 모든 실행(손자 포함)이 마지막으로 도구 호출을 마친 시각. 화면의 진행 띠가 가장 최근에 움직인 일을 고른다. 마친 호출이 없으면 null
 * @param loginExpiredSubtaskId 로그인 기한이 지나 끝난 줄 또는 그 결과를 기다리다 못 한 줄의 최초 만료 작업 번호
 * @param timedOut 시간 지남 줄의 까닭. 브라우저 차례를 너무 오래 기다려 포기했으면 {@code BROWSER} 이고, 그 밖에는 null
 * (docs/features/browser/browser-lock/design.md 의 「기다림과 포기」)
 * @param expiredLogin 로그인 기한이 지나 끝난 줄의 카드. 그 밖의 줄이거나 카드를 찾지 못하면 null
 */
public record SubtaskLineView(
    Long subtaskId,
    String name,
    AgentLabel agent,
    SubtaskLineState state,
    TaskCardProgress progress,
    List<UUID> handoffIds,
    List<UUID> approvalIds,
    List<UUID> offerIds,
    List<WorkAskView> asks,
    SubtaskReportView report,
    long stepCount,
    Instant lastStepAt,
    Long loginExpiredSubtaskId,
    String timedOut,
    ExpiredLoginView expiredLogin) {


    /** 브라우저 차례를 너무 오래 기다려 시간 지남이 된 줄이다. */
    public static final String TIMED_OUT_BROWSER = "BROWSER";
    /** 로그인 기한이 지나 끝난 줄이다. */
    public static final String TIMED_OUT_LOGIN = "LOGIN";

    public SubtaskLineView {
        handoffIds = List.copyOf(handoffIds);
        approvalIds = List.copyOf(approvalIds);
        offerIds = offerIds == null ? List.of() : List.copyOf(offerIds);
        asks = asks == null ? List.of() : List.copyOf(asks);
    }
}
