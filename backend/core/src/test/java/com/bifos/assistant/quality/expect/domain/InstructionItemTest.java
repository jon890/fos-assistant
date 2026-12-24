package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InstructionItemTest {

    private static final List<String> EXPECTED = List.of("30만|300000", "없으면|없을 때");
    private final InstructionItem item = new InstructionItem();


    @Test
    @DisplayName("지시문 요소는 항목마다 낱말 하나가 있으면 통과이고, 답이 예약 작업을 링크하지 않아 지시문이 없으면 미달이다")
    void needsEveryItemInInstruction() {
        assertThat(misses("가격이 30만 원 밑이면 알린다. 새 소식이 없으면 알리지 않는다.")).isEmpty();
        assertThat(misses("가격을 확인해 알린다.")).containsExactly("MISSING_INSTRUCTION:30만|300000", "MISSING_INSTRUCTION:없으면|없을 때");
        assertThat(misses()).containsExactly("MISSING_INSTRUCTION:-");
    }


    @Test
    @DisplayName("예약 작업 링크 기대가 없는 문항에 적으면 거절한다")
    void needsTaskLinkExpectation() {
        EvalExpect files = EvalExpect.NONE.with(ExpectKeys.LINK_PREFIXES, List.of("/files"));
        EvalExpect tasks = EvalExpect.NONE.with(ExpectKeys.LINK_PREFIXES, List.of("/tasks/"));

        assertThat(item.misplaced(EXPECTED, ExpectSamples.plain(files), ExpectSamples.RATIO)).isEqualTo("uses instructionIncludes without /tasks/ in linkPrefixes");
        assertThat(item.misplaced(EXPECTED, ExpectSamples.plain(tasks), ExpectSamples.RATIO)).isNull();
    }


    private List<String> misses(String... instructions) {
        return item.misses(EXPECTED, new FakeConversation("만들었어요").instructions(List.of(instructions)));
    }
}
