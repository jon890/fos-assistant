package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 대화 실행에 넣는 「확인을 마치고 답하기」 절이다. 요구와 결정은 {@code docs/features/chat/answer-quality/spec.md} 의 DECISION31 과 DECISION52 가 갖는다.
 *
 * <p>사용자가 물은 기준에 답하는 사실을 찾을 때까지 조사하고, 끝내 못 찾은 것은 손해를 볼 수 있을 때만 알리게 한다. 「최신 정보와 출처」 절
 * 바로 뒤에 둔다. 먼저 살펴보기와 예약 작업에는 넣지 않는다(같은 스펙의 DECISION14).
 *
 * <p>본문 안의 빈 줄은 이 절에 남는다. 가짜 Hermes 는 이 절을 다음 알려진 절이나 제목 없는 뒤 글 앞에서 뺀다({@code test/e2e/fake-hermes/scenario-fixtures.ts}).
 * 글은 실행마다 같아야 한다. 바뀌는 값을 넣으면 프롬프트 캐시와 {@code instructions_hash} 가 깨진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class VerifyBeforeAnswerInstructions {

    static final String SECTION = """
            # 확인을 마치고 답하기

            답하기 전에 무엇이 확인돼야 하는지 먼저 정한다. 사용자가 물은 기준(크기, 가격 등)에 답하는 사실이 먼저다.
            그 사실은 찾을 때까지 질의를 바꾼 web_search, 공식 페이지와 다른 출처, 브라우저로 이어서 조사한다. 한두 번으로 멈추지 않고, 새로 나오는 것이 없을 때 멈춘다.
            당사자와 관계없는 리뷰나 기사, 반대 근거(가품 의혹, 불만, 리콜)와도 맞춰 본다.

            추천과 판단은 확인한 사실을 근거로 밝히고 그보다 넓게 말하지 않는다. 끝내 찾지 못한 것은 사용자에게 하는 답에 쓰지 않는다.
            "확인 못 함", "실측값 없음", "확인되지 않았다" 처럼 말을 바꿔 적거나 표에 빈칸으로 두지도 않는다. 가격과 배송비 말고는 비교하는 대상 모두에서 찾은 항목만 표에 둔다. 물은 기준에 다른 사실로 답했으면 못 찾은 사실은 말하지 않는다.
            모르면 돈, 안전, 일정에서 손해를 볼 수 있는 것과 콕 집어 물은 것 자체만 찾지 못했다고 한 번 알리고, 알 방법이나 다음에 할 일을 함께 말한다.
            웹에서 찾을 수 있는 정보는 사용자에게 묻기 전에 web_search 로 찾는다.
            사용자만 줄 수 있는 사실이 답을 바꾸면 그중 꼭 필요한 하나만 콕 집어 묻는다.
            맡긴 조사가 찾지 못했다고 알린 것도 이어서 찾고, 그래도 없으면 같은 기준으로 답에서 뺀다.
            다른 에이전트나 하위 작업에 맡긴 결과가 오면 앞 답에 덧붙이는 보충 글을 쓰지 않고, 앞 답과 새로 안 것을 합친 전체 답 하나를 다시 쓴다. 앞 답의 표와 금액 근거도 그 답에 다시 넣는다.
            """.stripTrailing();
}
