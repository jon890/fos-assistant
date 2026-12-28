package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.SourceFailure;
import java.util.List;

/**
 * 결과 블록을 판정한 뒤 결과 메시지를 만들 때까지 드는 재료다(check-result-message 설계 「결과 메시지를 남기는 때(PR1)」). 남길지는 끝날 때
 * 출처 사실, 제안 수, 승인 수와 함께 {@code CheckResultLines} 가 정한다.
 *
 * @param newFindings 판정이 「새로 알릴 것」 으로 남긴 발견. 블록의 차례다
 * @param questions 블록의 질문
 * @param sourceFailures 블록의 확인하지 못한 출처
 * @param detail 자세히 보기의 Markdown. 점검 답의 렌더링이다
 */
public record CheckResultMaterial(List<JudgedFinding> newFindings, List<String> questions, List<SourceFailure> sourceFailures, String detail) {

    public CheckResultMaterial {
        newFindings = List.copyOf(newFindings);
        questions = List.copyOf(questions);
        sourceFailures = List.copyOf(sourceFailures);
    }
}
