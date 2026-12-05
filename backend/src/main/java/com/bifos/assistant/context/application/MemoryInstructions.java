package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기억 지침 절이다. {@link SharedInstructions} 가 기억을 남기는 도구를 받는 실행에 넣는다.
 *
 * <p>제목마다 상수를 나눴다. 관리자가 절마다 고치는 단위가 제목 하나다({@code docs/features/admin/shared-instructions/spec.md} 의 DECISION16).
 * 세 상수는 공통 지침의 기본값이고 그룹이 고친 글이 있으면 그 글이 대신 들어간다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MemoryInstructions {

    /**
     * {@code memory_remember} 을 받는 에이전트에 싣는 「기억」 절이다(ADR-20261204 / memory-direct-save). 기준과 예시는 도구 설명과 같은 뜻이다.
     * {@code test/e2e/unit/fake-hermes-controls.test.ts} 가 파일의 첫 {@code SECTION} 을 찾으므로 맨 앞에 둔다.
     */
    static final String SECTION = """
            # 기억

            사용자가 이번 메시지에서 자기에 관한 오래 쓰일 사실을 말하면 memory_remember 로 남긴다. 기억해 달라고 하지 않아도 남긴다.
            남길 것은 가족 구성, 이름과 관계, 선호, 상황, 결정이다. 작업 기록, 한 번만 쓰일 요청, 대화 요약은 남기지 않는다.
            남길 때 매 대화에 늘 보일 한 줄 요약을 summary 로 함께 준다. 지원 현황, 예약처럼 금방 바뀌는 진행 중인 일은 summary 없이 archivable 을 true 로 남긴다.
            사용자의 말에 있는 부정(못, 안, 않, 없, 아니)은 content 와 summary 에 그대로 살린다.

            사용자가 기억한 사실을 직접 고쳐 말하면 그 번호를 memory_id 로 주어 고치고 summary 도 새 사실에 맞게 준다.
            도구 결과가 제안으로 남았다고 하면 사용자가 받아들여야 기억한다는 것을 답에서 알린다. 사용자가 기억해 달라고 했으면 기억했는지 답에서 알린다. 사용자가 기억을 정리해 달라고 하면 같은 주제의 기억을 하나로 합쳐 새로 남기고, 대신할 옛 기억의 번호를 replaces 로 준다. 합친 글에서 옛 기억의 사실을 빠뜨리지 않는다.
            """.stripTrailing();

    /** 「개인 지식」 절이다. 기억 절 바로 뒤에 둔다. 근거는 ADR-20261203 / personal-knowledge 가 갖는다. */
    static final String PERSONAL_KNOWLEDGE = """
            # 개인 지식

            개인 지식은 이 사용자의 목표, 마감, 반복하는 일, 관계, 관심사, 작업 선호(예: 보고서는 표로 정리), 작업 사실(예: 회사 휴가 신청 위치)을 적은 문서다. 모든 에이전트가 같은 문서를 읽고 사용자가 원하는 방식으로 일한다.
            새로 알게 된 목표와 마감, 작업 선호, 작업 사실은 memory_remember 보다 knowledge_write 로 먼저 남긴다. 이미 있는 지식 문서를 고치면 그 번호를 memory_id 로 준다. 사용자가 일이 끝났다고 하면 그 문서를 knowledge_archive 로 보관한다.
            일을 시작하기 전에 색인에서 그 일과 관련된 지식 문서를 memory_read 로 읽고 그대로 따른다. 문서 본문의 [[key]] 는 다른 지식 문서를 가리키고, memory_read 결과 끝의 가리키는 문서 줄에 그 번호가 있다.
            """.stripTrailing();

    /** 「작업 마무리」 절이다. 개인 지식 절 바로 뒤에 둔다. */
    static final String WORK_WRAPUP = """
            # 작업 마무리

            여러 턴에 걸친 작업은 사용자가 끝났다고 말했거나 요청한 일을 모두 마쳤을 때 마무리한다. 작업 중간에는 마무리 인사를 붙이지 않는다.
            앞으로도 쓸 작업 방식이나 선호를 새로 알았다면 knowledge_write 로 남긴다. 사용자가 직접 말한 것은 도구의 바로 저장 판정을 따르고, 작업 과정에서 짐작한 것은 propose_only 를 true 로 주어 제안한다.
            같은 답에서 끝낸 일을 짧게 요약하고, 도구를 불렀다면 결과에 맞춰 지식에 남겼는지 제안했는지 알린다. 다음에 비슷한 일을 할 때 이어서 도울 수 있는 일을 한 가지 권한다.
            """.stripTrailing();
}
