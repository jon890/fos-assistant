package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import java.util.List;

/**
 * 살펴보기 답 끝의 {@code <fos-check-result>} 블록을 읽은 결과다. 칸의 뜻과 상한은 {@code docs/features/proactive/proactive/flow.md} 의
 * 「결과 계약」 이 갖는다.
 *
 * <p>모델이 쓴 글이라 신뢰하지 않는다. 시각은 글 그대로 두고 그릴 때 읽는다. 읽지 못한 값 때문에 블록 전체가 실패하지 않게 하기
 * 위해서다.
 *
 * @param outcome {@link CheckOutcome#FINDINGS} 나 {@link CheckOutcome#NOTHING_NEW} 만 온다
 * @param problemCandidates 버전 3의 문제 후보다. 버전 1과 2는 비어 있다
 * @param suggestions 제안 항목이다. 기능 스위치가 켜졌을 때만 저장 경로가 읽는다. 버전과 상관없이 없으면 비어 있다
 */
public record CheckResultBlock(
    int version,
    CheckOutcome outcome,
    String summary,
    List<Finding> findings,
    List<String> questions,
    List<String> followUpCandidates,
    List<SourceFailure> sourceFailures,
    ReportDraft report,
    List<ProblemCandidate> problemCandidates,
    List<Suggestion> suggestions) {

    /** 제안 항목이 없는 블록이다. */
    public CheckResultBlock(
        int version,
        CheckOutcome outcome,
        String summary,
        List<Finding> findings,
        List<String> questions,
        List<String> followUpCandidates,
        List<SourceFailure> sourceFailures,
        ReportDraft report,
        List<ProblemCandidate> problemCandidates) {
        this(
            version,
            outcome,
            summary,
            findings,
            questions,
            followUpCandidates,
            sourceFailures,
            report,
            problemCandidates,
            List.of());
    }


    /**
     * 모델이 새로 알리기로 고른 발견 하나다.
     *
     * @param factsCut 상한을 넘어 {@code facts} 의 글을 잘랐거나 칸을 버렸으면 참이다
     */
    public record Finding(
        String area,
        String topicKey,
        String title,
        String sourceUrl,
        String checkedAt,
        String publishedAt,
        String whyItMatters,
        List<String> facts,
        boolean factsCut,
        List<String> inferences,
        List<String> unknowns,
        Next next,
        String changeSinceLast) {
    }

    /**
     * 모델이 읽지 못했다고 적은 출처 하나다.
     *
     * @param connectorId 실패한 플러그인의 id. 플러그인이 아니면 null 이다
     * @param text 읽지 못한 출처와 까닭
     */
    public record SourceFailure(String connectorId, String text) {
    }

    /** 발견의 다음 행동이나 논의할 질문이다. {@code type} 은 {@code ACTION} 이나 {@code QUESTION} 이다. */
    public record Next(String type, String text) {
    }

    /**
     * 버전 3의 문제 후보 하나다. 칸의 뜻은 {@code docs/features/proactive/proactive/flow.md} 의 「문제 후보」 가 갖는다.
     *
     * <p>목표, 근거, 달라진 점은 모델이 판단을 적는 칸이다. 서버는 그 값으로 후보를 버리지 않는다.
     *
     * @param evidence 근거가 된 같은 블록 발견의 주제 키다
     */
    public record ProblemCandidate(
        String problemKey,
        String problem,
        String relatedGoal,
        List<String> evidence,
        Next proposedAction,
        String confidence,
        String expectedBenefit,
        String sideEffect,
        String risk,
        String changeSinceLast) {
    }

    /**
     * 모델이 낸 제안 항목 하나다. 빠진 칸과 길이는 저장하는 쪽이 {@link ProposalText#problem} 으로 본다.
     *
     * @param id 모델이 준 항목 식별자. 없으면 비어 있고 저장할 때 블록 안의 순번을 쓴다
     * @param text 카드에 보일 글과 시작 글. 빠진 칸은 빈 글이다
     */
    public record Suggestion(String id, String title, ProposalText text) {
    }

    /** 결과 블록 v2에서 모델이 제안한 보고 글이다. 근거와 승인 항목은 Control Plane 이 채운다. */
    public record ReportDraft(List<String> changed, List<String> done, List<String> next) {
    }
}
