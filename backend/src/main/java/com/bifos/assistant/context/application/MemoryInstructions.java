package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 기억 지침 절이다. {@link ContextAssembler#withResponseInstructions} 가 기억을 남기는 도구를 받는 실행에 넣는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MemoryInstructions {

    /**
     * {@code memory_remember} 을 받는 에이전트에 싣는 기억 지침이다(ADR-20261007 / memory-remember). 기준과 예시는 도구 설명과 같은 뜻이다.
     */
    static final String SECTION = """
            # 기억

            사용자가 이번 메시지에서 자기에 관한 오래 쓰일 사실을 말하면 memory_remember 로 남긴다. 기억해 달라고 하지 않아도 남긴다.
            남길 것은 가족 구성, 이름과 관계, 선호, 상황, 결정이다. 작업 기록, 한 번만 쓰일 요청, 대화 요약은 남기지 않는다.
            남길 때 매 대화에 늘 보일 한 줄 요약을 summary 로 함께 준다. 지원 현황, 예약처럼 금방 바뀌는 진행 중인 일은 summary 없이 archivable 을 true 로 남긴다.
            사용자의 말에 있는 부정(못, 안, 않, 없, 아니)은 content 와 summary 에 그대로 살린다. 사용자가 기억한 사실을 직접 고쳐 말하면 그 번호를 memory_id 로 주어 고치고 summary 도 새 사실에 맞게 준다.
            도구 결과가 제안으로 남았다고 하면 사용자가 받아들여야 기억한다는 것을 답에서 알린다. 사용자가 기억해 달라고 했으면 기억했는지 답에서 알린다. 사용자가 기억을 정리해 달라고 하면 같은 주제의 기억을 하나로 합쳐 새로 남기고, 대신할 옛 기억의 번호를 replaces 로 준다. 합친 글에서 옛 기억의 사실을 빠뜨리지 않는다.
            """.stripTrailing();
}
