package com.bifos.assistant.instruction.domain;

import java.util.List;
import java.util.Set;

/** 이 코드가 쓰는 지시문의 선언 목록이다. 여기 없는 지시문은 읽지 않고, 여기 있는데 DB 에 없는 지시문이 있으면 서버가 뜨지 않는다. */
public record InstructionCatalog(List<InstructionDeclaration> declarations) {

    /**
     * 대화 실행에 넣는 「선택을 바꿀 사실 알리기」 절이다. 요구와 결정은 {@code docs/features/agent/connected-facts/spec.md} 가 갖는다.
     *
     * <p>사람이 연 대화와 거기서 맡긴 하위 실행이 같은 절을 받으므로 구매나 예매 하위 작업에 따로 적지 않는다. 무엇을 읽고 언제 달라진다고 볼지는 모델이 정한다. 서비스 이름,
     * 업무 종류마다의 규칙, 비교 순서를 글에 적지 않는다.
     */
    public static final InstructionDeclaration CONNECTED_FACTS = new InstructionDeclaration(
        new InstructionId("connected-facts", 1),
        "선택을 바꿀 사실 알리기",
        Set.of(),
        Set.of(),
        Set.of("agent_report", "connection_not_needed"));


    public InstructionCatalog {
        declarations = List.copyOf(declarations);
        if (declarations.stream().map(declaration -> declaration.id().key()).distinct().count() != declarations.size()) {
            throw new IllegalArgumentException("같은 열쇠의 지시문 선언이 둘이다");
        }
    }


    /** 지금 코드의 선언 전부다. */
    public static InstructionCatalog current() {
        return new InstructionCatalog(List.of(CONNECTED_FACTS));
    }
}
