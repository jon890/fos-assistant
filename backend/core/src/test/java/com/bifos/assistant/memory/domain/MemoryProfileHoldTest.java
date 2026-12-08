package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.profilehold.infra.MemoryProfileHoldCodec;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 가림 값의 판정과 JSON 모양을 본다(docs/features/memory/user-profile/design.md 의 「가린 글로 읽기(PR2)」). */
class MemoryProfileHoldTest {

    private static final MemoryProfileHold MIXED = MemoryProfileHold.split(3,
        List.of(new Segment("name", "지수라고 불러 줘."), new Segment(null, " 매운 건 못 먹어"), new Segment("work", " 지금 ○○회사 다녀.")),
        "음식", "매운 것을 못 먹는다");


    @Test
    @DisplayName("나머지 조각만 이어 실행 본문을 만들고 가린 칸은 조각 차례대로다")
    void visibleTextJoinsRestSegments() {
        assertThat(MIXED.visibleText()).isEqualTo(" 매운 건 못 먹어");
        assertThat(MIXED.heldFields()).containsExactly("name", "work");
        assertThat(MIXED.whole()).isFalse();
    }


    @Test
    @DisplayName("나머지에 공백과 문장 부호만 남으면 기억 전체가 칸 내용이고 unsplit 도 그렇다")
    void wholeWhenRestHasNoLetters() {
        MemoryProfileHold onlyName = MemoryProfileHold.split(1, List.of(new Segment("name", "지수라고 불러"), new Segment(null, ". ")), "", null);

        assertThat(onlyName.whole()).isTrue();
        assertThat(MemoryProfileHold.unsplitAt(1).whole()).isTrue();
    }


    @Test
    @DisplayName("revision 이 다르면 낡은 가림이고 한 칸을 빼면 그 칸 조각만 사라진다")
    void staleAndWithoutField() {
        assertThat(MIXED.stale(3)).isFalse();
        assertThat(MIXED.stale(4)).isTrue();

        MemoryProfileHold next = MIXED.withResolved("name").withoutField("name", 4);

        assertThat(next.heldFields()).containsExactly("work");
        assertThat(next.resolved()).isEmpty();
        assertThat(next.revision()).isEqualTo(4);
        assertThat(next.visibleText()).isEqualTo(" 매운 건 못 먹어");
    }


    @Test
    @DisplayName("칸을 풀어 주면 그 조각은 나머지 조각이 되어 실행 본문에 들어간다")
    void releasingTurnsFieldIntoRest() {
        assertThat(MIXED.releasing("work").visibleText()).isEqualTo(" 매운 건 못 먹어 지금 ○○회사 다녀.");
    }


    @Test
    @DisplayName("JSON 으로 쓰고 다시 읽으면 같은 가림이고 모르는 버전은 오류다")
    void codecRoundTrip() {
        assertThat(MemoryProfileHoldCodec.decode(MemoryProfileHoldCodec.encode(MIXED.withResolved("work")))).isEqualTo(MIXED.withResolved("work"));
        assertThat(MemoryProfileHoldCodec.decode(MemoryProfileHoldCodec.encode(MemoryProfileHold.unsplitAt(2))))
            .isEqualTo(MemoryProfileHold.unsplitAt(2));
        assertThatThrownBy(() -> MemoryProfileHoldCodec.decode("{\"version\":9,\"revision\":1}")).isInstanceOf(IllegalStateException.class);
    }
}
