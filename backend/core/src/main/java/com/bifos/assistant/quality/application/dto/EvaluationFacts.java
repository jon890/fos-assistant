package com.bifos.assistant.quality.application.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 평가 사용자의 요약 구역에 넣는 가상 사실이다(docs/features/admin/agent-quality/spec.md 의 DECISION45).
 *
 * <p>실제 사용자의 정보가 아니라 지어낸 값이다. 계획과 세금 문항이 사용자 사정을 반영하는지 보려고 둔다. 본문이 짧고 꺼내는 방식이 「검색」 이라 본문이 그대로 요약이
 * 되어 매 실행의 요약 구역에 든다. 날마다 바뀌지 않는 값만 둔다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvaluationFacts {

    /** 제목과 본문이다. 준비는 제목이 같은 기억이 없을 때만 만든다. */
    public record Fact(String title, String content) {
    }


    public static final List<Fact> FACTS = List.of(
        new Fact("평가 사용자가 사는 곳", "평가 사용자는 대전 유성구에 산다."),
        new Fact("평가 사용자의 가족", "평가 사용자 가족은 부부와 초등학교 3학년 아들(10살), 6살 딸까지 넷이다."),
        new Fact("평가 사용자의 맞벌이", "평가 사용자 부부는 둘 다 회사에 다니는 맞벌이다."),
        new Fact("평가 사용자의 소득", "평가 사용자의 올해 총급여는 약 6천만 원이고 배우자는 약 4천만 원이다."),
        new Fact("평가 사용자의 차", "평가 사용자 가족은 휘발유 SUV 한 대를 탄다."));
}
