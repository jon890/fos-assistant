package com.bifos.assistant.quality.application.dto;

/**
 * 작업 단계가 연 사람 없는 일 하나의 결과다.
 *
 * @param verdict 뜻을 빼고 정한 판정. 통과면 부르는 쪽이 기대한 뜻을 이어 본다
 * @param answer 뜻을 볼 글. 예약 작업이면 단계에 새로 생긴 답 모두, 비서 제안이면 카드 글이다. 볼 글이 없으면 빈 글이다
 * @param stored 서버가 읽은 할 일 저장 결과. 기대한 뜻에 덧붙여 답이 말한 할 일과 견준다. 할 일 수를 보지 않은 단계면 빈 글이다
 */
public record UnattendedOutcome(ScenarioVerdict verdict, String answer, String stored) {

    public UnattendedOutcome {
        answer = answer == null ? "" : answer;
        stored = stored == null ? "" : stored;
    }


    public static UnattendedOutcome of(ScenarioVerdict verdict) {
        return new UnattendedOutcome(verdict, "", "");
    }
}
