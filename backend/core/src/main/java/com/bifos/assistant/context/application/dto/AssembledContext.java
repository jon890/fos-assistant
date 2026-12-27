package com.bifos.assistant.context.application.dto;

import com.bifos.assistant.context.domain.ContextFreshness;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import java.util.List;
import java.util.stream.Stream;

/**
 * 조립한 문자열과 그 길이, 자리가 없어 싣지 못한 항목의 번호, 그리고 글로 옮긴 문맥 묶음이다.
 *
 * <p>길이와 지문을 실행 기록에 남긴다. 빠진 항목은 번호로 들고 있어 화면이 그 항목에 표시를 달 수
 * 있다.
 *
 * <p>{@code instructions} 에 Memory 본문이 들어 있어 {@link #toString()} 은 길이와 개수만 낸다(ADR-071).
 *
 * <p>{@code turnMemory} 는 질문마다 바뀌는 「질문과 관련된 기억」 구역이다. 지침에 두면 지침이 질문마다 바뀌어 그 뒤의 대화 기록 전체가
 * prompt cache 를 벗어난다. 그래서 지침과 따로 들고 있다가 이번 turn 의 입력 앞에 붙인다({@link #inputWithTurnMemory(String)}).
 * {@code chars} 는 이 실행에 넣은 문맥의 양이라 지침과 이 글을 함께 센다. 지문은 지침만 센다.
 *
 * @param turnMemory 이번 입력 앞에 붙일 기억 글. 없으면 null 이다
 * @param instructionSet 공통 지침을 만든 지시문 한 벌. 이 실행의 나머지 글도 이 한 벌로 만든다. 공통 지침을 붙이기 전이면 null 이다
 */
public record AssembledContext(
    String instructions, long chars, List<Long> omittedMemoryIds, ContextBundle bundle, String turnMemory, InstructionSet instructionSet) {


    /** 실행 기록에서 지시문의 판을 적은 줄의 출처 이름이다. */
    public static final String INSTRUCTION_SET = "INSTRUCTION_SET";

    /** 입력 앞의 기억 글과 그 뒤의 입력 사이에 두는 줄이다. */
    private static final String TURN_MEMORY_SEPARATOR = "\n\n";

    public AssembledContext {
        omittedMemoryIds = omittedMemoryIds == null ? List.of() : List.copyOf(omittedMemoryIds);
        bundle = bundle == null ? ContextBundle.empty() : bundle;
        turnMemory = turnMemory == null || turnMemory.isBlank() ? null : turnMemory;
    }


    /** 공통 지침을 아직 붙이지 않은 문맥이다. */
    public AssembledContext(
        String instructions, long chars, List<Long> omittedMemoryIds, ContextBundle bundle, String turnMemory) {
        this(instructions, chars, omittedMemoryIds, bundle, turnMemory, null);
    }


    /** 입력 앞에 붙일 기억 글이 없는 문맥이다. */
    public AssembledContext(String instructions, long chars, List<Long> omittedMemoryIds, ContextBundle bundle) {
        this(instructions, chars, omittedMemoryIds, bundle, null);
    }


    /** 빠진 항목이 하나도 없고 묶음이 빈 문맥이다. */
    public AssembledContext(String instructions, long chars) {
        this(instructions, chars, List.of());
    }


    /** 묶음이 빈 문맥이다. */
    public AssembledContext(String instructions, long chars, List<Long> omittedMemoryIds) {
        this(instructions, chars, omittedMemoryIds, ContextBundle.empty());
    }


    /** 지침만 바꾼 문맥이다. 빠진 항목, 묶음, 입력 앞의 기억 글은 그대로 둔다. 길이는 새 지침과 입력 앞 기억 글을 합친 길이다. */
    public AssembledContext withInstructions(String replaced) {
        long length = (replaced == null ? 0 : replaced.length()) + (turnMemory == null ? 0 : turnMemory.length());
        return new AssembledContext(replaced, length, omittedMemoryIds, bundle, turnMemory, instructionSet);
    }


    /** 공통 지침을 만든 지시문 한 벌을 든 문맥이다. */
    public AssembledContext withInstructionSet(InstructionSet set) {
        return new AssembledContext(instructions, chars, omittedMemoryIds, bundle, turnMemory, set);
    }


    /** 이번 turn 의 입력 앞에 질문과 관련된 기억 글을 붙인다. 기억 글이 없으면 입력을 그대로 돌려준다. */
    public String inputWithTurnMemory(String input) {
        if (turnMemory == null) {
            return input;
        }
        return input == null || input.isEmpty() ? turnMemory : turnMemory + TURN_MEMORY_SEPARATOR + input;
    }


    /** 묶음에 넣은 순서 그대로 옮긴, 실행 기록에 남길 참조다. 공통 지침을 붙였으면 끝에 그 지시문의 판 한 줄을 더한다. 대화 turn 과 {@code orchestration} 의 실행이 함께 쓴다. */
    public List<ContextSourceRef> sourceRefs() {
        Stream<ContextSourceRef> items = bundle.items().stream().map(ContextItem::sourceRef);
        Stream<ContextSourceRef> edition = Stream.ofNullable(instructionSet)
            .map(set -> new ContextSourceRef(INSTRUCTION_SET, set.sourceRef(), ContextBodyMode.INLINE.name(), ContextFreshness.FRESH.name()));
        return Stream.concat(items, edition).toList();
    }


    /** 넣을 항목이 없으면 빈 문자열 대신 null 을 보낸다. */
    public static AssembledContext empty() {
        return new AssembledContext(null, 0, List.of(), ContextBundle.empty());
    }


    /**
     * 자리가 없어 싣지 못한 항목 수다.
     *
     * <p>실행 기록의 {@code context_omitted_items} 에 이 값을 적는다. 0 보다 크면 그 실행은 볼 수
     * 있는 Memory 를 전부 받지 못했다는 뜻이다.
     */
    public int omittedItems() {
        return omittedMemoryIds.size();
    }


    /**
     * 실행 기록에 남길 지문이다. SHA-256 의 앞 16바이트를 16진수 32글자로 적는다.
     *
     * <p>본문에 개인 Memory 가 들어 있어 본문 대신 이 값만 남긴다. 같은 문맥은 같은 값을, 다른 문맥은
     * 다른 값을 낸다.
     *
     * <p>문자열이 없으면 null 이다. 실행 기록에는 공통 답변 지침을 추가한 뒤의 지문을 남긴다.
     * Memory가 없어도 공통 지침이 같으면 같은 지문을 기록하므로, 지문만으로 Memory 주입 여부를 판단하지 않는다.
     */
    public String instructionsHash() {
        if (instructions == null || instructions.isEmpty()) {
            return null;
        }
        return Sha256.hex16(instructions);
    }


    /** 본문이 로그에 남지 않게 글자 수와 빠진 수와 항목 수만 낸다. */
    @Override
    public String toString() {
        return "AssembledContext[chars=" + chars + ", omittedItems=" + omittedItems() + ", items="
            + bundle.items().size() + ", turnMemoryChars=" + (turnMemory == null ? 0 : turnMemory.length()) + "]";
    }
}
