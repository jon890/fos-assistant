package com.bifos.assistant.memory.userprofile.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.domain.UserProfileSeedBlock.Quote;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 나누기 결과 블록의 구절로 본문을 자르는 규칙을 본다(docs/features/memory/user-profile/design.md 의 「처음 나누기(PR2)」). */
class UserProfileSeedBlockTest {

    private static final String FAMILY = "👨\u200D👩\u200D👧";
    private static final String NAME = "지수\u200D라고 불러 줘.";
    private static final String CONTENT = "우리 집 " + FAMILY + " 셋이다. " + NAME + " 매운 건 못 먹어";


    @Test
    @DisplayName("본문의 ZWJ 가 든 구절을 모델이 그대로 옮겼으면, 블록을 읽으며 ZWJ 가 지워져도 그 구절을 찾아 원문 그대로 자르고 조각을 이으면 본문이다")
    void findsQuoteWhoseZwjWasStrippedOnRead() {
        String answer = "<profile-seed>[{\"id\":1,\"revision\":1,\"quotes\":[{\"field\":\"name\",\"text\":\"" + NAME
            + "\"}],\"values\":{\"name\":\"지수\"},\"title\":\"음식\",\"summary\":\"\"}]</profile-seed>";
        Quote quote = UserProfileSeedBlock.read(answer).items().getFirst().quotes().getFirst();
        assertThat(quote.text()).as("읽을 때 서식 문자를 지운다").isEqualTo("지수라고 불러 줘.");

        List<Segment> segments = UserProfileSeedBlock.cut(CONTENT, List.of(quote));

        assertThat(segments).isNotNull();
        assertThat(segments).filteredOn(segment -> "name".equals(segment.field())).extracting(Segment::text).containsExactly(NAME);
        assertThat(joined(segments)).isEqualTo(CONTENT);
    }


    @Test
    @DisplayName("모델이 ZWJ 를 빼고 이모지 구절을 옮겨도 찾아 원문의 ZWJ 까지 자르고, ZWJ 가 그대로인 구절은 그대로 찾는다")
    void findsQuoteWithOrWithoutZwj() {
        List<Segment> without = UserProfileSeedBlock.cut(CONTENT,
            List.of(new Quote("dates", "👨👩👧 셋이다."), new Quote("name", "지수라고 불러 줘.")));
        List<Segment> with = UserProfileSeedBlock.cut(CONTENT, List.of(new Quote("dates", FAMILY + " 셋이다."), new Quote("name", NAME)));

        assertThat(without).isNotNull();
        assertThat(without).filteredOn(segment -> segment.field() != null).extracting(Segment::text)
            .containsExactly(FAMILY + " 셋이다.", NAME);
        assertThat(joined(without)).isEqualTo(CONTENT);
        assertThat(with).isEqualTo(without);
    }


    @Test
    @DisplayName("서식 문자만 있는 구절과 본문에 없는 구절은 찾지 못한 것으로 null 이다")
    void rejectsFormatOnlyOrMissingQuote() {
        assertThat(UserProfileSeedBlock.cut(CONTENT, List.of(new Quote("name", "\u200D")))).isNull();
        assertThat(UserProfileSeedBlock.cut(CONTENT, List.of(new Quote("name", "철수라고 불러")))).isNull();
    }


    private static String joined(List<Segment> segments) {
        return segments.stream().map(Segment::text).collect(Collectors.joining());
    }
}
