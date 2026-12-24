package com.bifos.assistant.usage.responsetime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions.Section;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 보낸 지침을 절별로 세고 본문 없이 나눠 저장했다가 되돌리는 것을 고정한다. */
class SentInstructionsTest {

    private static final Map<String, String> HEADINGS = Map.of("# 첫 절", "FIRST", "# 둘째 절", "SECOND");


    @Test
    @DisplayName("아는 제목에서만 절을 나누고 모르는 제목은 앞 절에 넣어 절 합이 전체 글자 수와 같다")
    void splitsAtKnownHeadingsOnly() {
        String first = "# 첫 절\n\n글\n\n# 사용자가 적은 제목\n\n글\n\n";
        String second = "# 둘째 절\n\n글";

        SentInstructions sent = SentInstructions.of("머리\n\n" + first + second, HEADINGS);

        assertThat(sent.sections()).containsExactly(
            new Section("OTHER", 4), new Section("FIRST", first.length()), new Section("SECOND", second.length()));
        assertThat(sent.sections().stream().mapToLong(Section::chars).sum()).isEqualTo(sent.chars());
        assertThat(sent.hash()).isEqualTo(Sha256.hex16("머리\n\n" + first + second));
    }


    @Test
    @DisplayName("문장 가운데의 제목과 빈 줄 없이 이어진 같은 줄은 절로 보지 않는다")
    void ignoresHeadingInsideParagraph() {
        SentInstructions sent = SentInstructions.of("# 첫 절\n\n글 # 둘째 절\n# 둘째 절\n끝", HEADINGS);

        assertThat(sent.sections()).extracting(Section::key).containsExactly("FIRST");
    }


    @Test
    @DisplayName("같은 절이 두 번 오면 한 줄로 더하고, 빈 지침은 절이 없다")
    void mergesRepeatedSections() {
        assertThat(SentInstructions.of("# 첫 절\n\n# 둘째 절\n\n# 첫 절", HEADINGS).sections())
            .containsExactly(new Section("FIRST", 12), new Section("SECOND", 8));
        assertThat(SentInstructions.of("", HEADINGS).sections()).isEmpty();
    }


    @Test
    @DisplayName("저장 글은 정한 길이 안으로 나뉘고, 본문과 모르는 제목 없이 순서대로 되돌아온다")
    void detailsRoundTripWithinLimit() {
        Map<String, String> headings = IntStream.range(0, 40).boxed()
            .collect(Collectors.toMap(index -> "# 절 " + index, index -> "SECTION_NUMBER_" + index, (a, b) -> a, LinkedHashMap::new));
        String text = headings.keySet().stream().map(heading -> heading + "\n\n비밀 글").collect(Collectors.joining("\n\n"));
        SentInstructions sent = SentInstructions.of(text, headings);

        List<String> details = sent.details(500);

        assertThat(details).hasSizeGreaterThan(1).allSatisfy(detail -> assertThat(detail).hasSizeLessThanOrEqualTo(500).doesNotContain("비밀", "절"));
        assertThat(SentInstructions.parse(details)).isEqualTo(sent);
        assertThat(SentInstructions.parse(List.of())).isNull();
    }
}
