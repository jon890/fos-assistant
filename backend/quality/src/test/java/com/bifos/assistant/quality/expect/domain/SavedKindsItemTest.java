package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SavedKindsItemTest {

    private static final String UNSUPPORTED = "has an unsupported savedKinds";

    private final SavedKindsItem item = new SavedKindsItem();


    @Test
    @DisplayName("대화가 저장한 기억을 보아, 있어야 할 종류가 없거나 없어야 할 종류가 있으면 그 종류를 적는다")
    void readsSaved() {
        SavedKinds kinds = new SavedKinds(List.of(), List.of(of(MemoryKind.INTERVIEW), of(MemoryKind.CAREER)));

        assertThat(misses(expect(List.of(MemoryKind.INTERVIEW, MemoryKind.CAREER), List.of(MemoryKind.APPLICATION), null), kinds)).isEmpty();
        assertThat(misses(expect(List.of(MemoryKind.APPLICATION), List.of(MemoryKind.CAREER), null), kinds))
            .containsExactly("SAVED_KINDS_MISSING:application", "SAVED_KINDS_PRESENT:career");
    }


    @Test
    @DisplayName("차례를 적으면 준비한 그 기억만 보아, 다른 기억에 이미 붙은 종류로 통과하지 않는다")
    void readsOnePreparedMemory() {
        SavedKinds kinds = new SavedKinds(List.of(Optional.of(of(MemoryKind.ROLE_PREFERENCE)), Optional.of(MemoryKinds.NONE)),
            List.of(of(MemoryKind.ROLE_PREFERENCE)));

        assertThat(misses(expect(List.of(MemoryKind.ROLE_PREFERENCE), null, 1), kinds)).isEmpty();
        assertThat(misses(expect(List.of(MemoryKind.ROLE_PREFERENCE), null, 2), kinds)).containsExactly("SAVED_KINDS_MISSING:role-preference");
    }


    @Test
    @DisplayName("준비한 기억이 지워졌거나 합쳐졌으면 종류 없음과 구분해, 없어야 할 종류만 적은 문항도 미달이다")
    void missesGoneMemory() {
        SavedKinds kinds = new SavedKinds(List.of(Optional.empty(), Optional.of(MemoryKinds.NONE)), List.of());

        assertThat(misses(expect(null, List.of(MemoryKind.CAREER), 1), kinds)).containsExactly("SAVED_KINDS_GONE");
        assertThat(misses(expect(null, List.of(MemoryKind.CAREER), 2), kinds)).isEmpty();
    }


    @Test
    @DisplayName("대화가 아무것도 저장하지 않았으면 준비한 기억이 있어도 없어야 할 종류만 적은 문항이 미달이다")
    void needsSavedMemory() {
        assertThat(misses(expect(null, List.of(MemoryKind.CAREER), null), new SavedKinds(List.of(Optional.of(MemoryKinds.NONE)), List.of())))
            .containsExactly("SAVED_KINDS_NO_MEMORY");
        assertThat(misses(expect(null, List.of(MemoryKind.CAREER), null), new SavedKinds(List.of(), List.of()))).containsExactly("SAVED_KINDS_NO_MEMORY");
        assertThat(misses(expect(null, List.of(MemoryKind.CAREER), null), new SavedKinds(List.of(), List.of(MemoryKinds.NONE)))).isEmpty();
    }


    @Test
    @DisplayName("종류를 적지 않았거나 같은 종류를 두 쪽에 적었거나 준비하지 않은 기억을 가리키거나 답변 품질 묶음에 적으면 거절한다")
    void rejectsUnusableExpectation() {
        List<MemoryKind> career = List.of(MemoryKind.CAREER);
        assertThat(item.problem(expect(null, null, null))).isEqualTo(UNSUPPORTED);
        assertThat(item.problem(expect(career, career, null))).isEqualTo(UNSUPPORTED);
        assertThat(item.problem(expect(career, null, 0))).isEqualTo(UNSUPPORTED);
        assertThat(item.problem(expect(career, null, 1))).isNull();

        EvalQuestion prepared = new EvalQuestion("q", "tag", List.of(), null, false, null, null,
            new EvalSetup(null, null, null, List.of(new EvalMemorySetup("제목", "본문", "career", null, false))));
        assertThat(item.misplaced(expect(career, null, 1), prepared, ExpectSamples.RATIO)).isNull();
        assertThat(item.misplaced(expect(career, null, 2), prepared, ExpectSamples.RATIO)).isEqualTo(UNSUPPORTED);
        assertThat(item.misplaced(expect(career, null, null), prepared, ExpectSamples.ANSWER_QUALITY)).isEqualTo(UNSUPPORTED);
    }


    private List<String> misses(SavedKindsExpect expected, SavedKinds kinds) {
        return item.misses(expected, new FakeConversation("답").savedKinds(kinds));
    }


    private static SavedKindsExpect expect(List<MemoryKind> has, List<MemoryKind> absent, Integer item) {
        return new SavedKindsExpect(has, absent, item);
    }


    private static MemoryKinds of(MemoryKind... kinds) {
        return new MemoryKinds(List.of(kinds));
    }
}
