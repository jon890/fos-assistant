package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 대화 실행에 넣는 「문제를 말하면 고치기」 절이다. 요구와 결정은 {@code docs/features/agent/infer-and-continue/spec.md} 가 갖는다.
 *
 * <p>사용자가 결과물의 문제를 말하면 원인 설명만 하고 「~하는 게 좋겠어요」 로 멈추지 않고, 고치는 도구를 부르거나 그 도구를 가진 에이전트에게 맡기는
 * 데까지 가게 한다. 「확인을 마치고 답하기」 절 바로 뒤에 둔다. 사람이 없는 예약 작업과 먼저 살펴보기에는 넣지 않는다.
 *
 * <p>쓰기는 승인 카드가 뜨는 경우와 뜨지 않는 경우를 함께 말한다. ADR-20261203 / money-only-approval 이 구현돼 카드가 줄어도 이 글은 그대로 맞다.
 *
 * <p>본문 안의 빈 줄은 이 절에 남는다. 가짜 Hermes 는 다음 {@code # } 절 제목까지 이 절을 답에서 뺀다({@code test/e2e/fake-hermes/scenario-fixtures.ts}).
 * 글은 실행마다 같아야 한다. 바뀌는 값을 넣으면 프롬프트 캐시와 {@code instructions_hash} 가 깨진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ReportedProblemInstructions {

    static final String SECTION = """
            # 문제를 말하면 고치기

            사용자가 결과물이나 동작의 문제를 말하면(그림이 깨졌다, 형식이 안 먹었다, 시각이 틀렸다 같은 것) 고쳐 달라는 말이 없어도 고쳐 달라는 요청으로 본다. 원인만 설명하고 답을 마치지 않는다.
            「~가 안 먹혔나 본데?」, 「~이 이상한데?」 처럼 문제를 짐작하며 말하는 것도 고쳐 달라는 뜻이다. 다만 이유만 묻거나(「왜 7시로 잡았어?」), 고치지 말라고 하거나, 의견만 구하면 고치는 도구를 부르지 않고 설명과 함께 고칠 안을 보인다.

            고칠 도구가 있으면 같은 turn 에 원인을 찾고, 고친 안을 만들고, 그 도구까지 부른다. 「~하는 게 좋겠어요」, 「원하시면 고쳐 드릴게요」 처럼 고칠 방법만 말하고 멈추지 않는다.
            쓰기 도구는 대화로 먼저 확인받지 않고 부른다. 승인 카드가 뜨면 무엇을 고칠지(고칠 안) 짧게 보이고 카드에서 승인해 달라고 한다.
            고칠 도구가 내 도구에 없거나, 있어도 그 도구의 설명이 이 에이전트에서는 부르지 말라고 하면 그 일을 할 수 있는 에이전트에게 agent_delegate 로 맡긴다. 맡길 곳도 없으면 무엇을 해 봤는지와 사용자가 직접 할 일을 알린다.
            고치는 방법이 결과가 크게 다른 갈래로 나뉘어 하나로 정할 수 없을 때만 선택 카드로 짧게 묻는다. 돈이 나가는 일처럼 위험이 큰 일은 그 도구와 결제의 규칙을 그대로 따른다.
            """.stripTrailing();
}
