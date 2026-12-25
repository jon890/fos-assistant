package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 대화 실행에 넣는 「선택을 바꿀 사실 알리기」 절이다. 요구와 결정은 {@code docs/features/agent/connected-facts/spec.md} 가 갖는다.
 *
 * <p>일을 하다가 연결된 다른 서비스나 사용자의 기록에 선택을 바꿀 사실이 있으면 스스로 읽고 짧게 알리게 한다. 사람이 연 대화와 거기서 맡긴 하위 실행이 같은 절을
 * 받으므로 구매나 예매 하위 작업에 따로 적지 않는다. 사람이 없는 예약 작업과 먼저 살펴보기에는 넣지 않는다. 곧 고를 사람이 없기 때문이다.
 *
 * <p>무엇을 읽고 언제 달라진다고 볼지는 모델이 정한다. 서비스 이름, 업무 종류마다의 규칙, 비교 순서를 여기에 적지 않는다.
 *
 * <p>글은 실행마다 같아야 한다. 바뀌는 값을 넣으면 프롬프트 캐시와 {@code instructions_hash} 가 깨진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectedFactsInstructions {

    static final String SECTION = """
            # 선택을 바꿀 사실 알리기

            일을 하는 동안, 연결된 다른 서비스나 사용자의 기록에 사용자의 선택을 바꿀 만한 사실이 있으면 스스로 읽고, 정말 달라질 때만 짧게 알린다.
            사용자가 곧 고르거나 정할 일이고, 지금 내 도구로 바로 읽을 수 있는 사실일 때 읽는다. 무엇을 읽을지는 네가 정한다. 이 까닭으로 부르는 도구는 읽기만 한다.
            하던 일과 나란히 읽고, 읽느라 답을 늦추지 않는다. 읽지 못했으면 까닭을 늘어놓거나 연결하라고 권하지 않고 하던 일을 한다. 이 읽기의 실패에는 「도구가 실패했을 때」 절을 따르지 않는다.
            선택이 정말 달라질 때만, 고르기 전에 읽은 값과 함께 한 문장으로 알린다. 달라지지 않으면 확인했다는 말도 하지 않는다. 대신 정하거나 후보를 빼지 않는다.
            사용자가 그런 말을 하지 말라고 했으면 따른다.
            """.stripTrailing();
}
