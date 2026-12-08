package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 제안 결과 블록의 읽기와 카드 검사 표(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」, 스펙 REQ11, REQ13)를 본다. 값은 합성이다. */
class SuggestionBlockTest {

    private static final Set<String> CATEGORIES = Set.of("life", "mail", "other");


    @Test
    @DisplayName("맞는 카드는 앞뒤 빈칸을 떼고 근거를 소문자로 바꿔 받고, 모르는 범주는 그 밖으로 바꾼다")
    void acceptsCardAndNormalizes() {
        SuggestionBlock.Read read = SuggestionBlock.read(answer(card(" 연말정산 서류 정리해 드릴게요 ", "unknown", " Knowledge:Year-End-Tax@2027-01-15 ")),
            CATEGORIES);

        assertThat(read.invalid()).isNull();
        assertThat(read.cards()).singleElement().satisfies(card -> {
            assertThat(card.title()).isEqualTo("연말정산 서류 정리해 드릴게요");
            assertThat(card.category()).isEqualTo("other");
            assertThat(card.basis()).isEqualTo("knowledge:year-end-tax@2027-01-15");
            assertThat(card.steps()).containsExactly("서류 목록 확인", "빠진 서류 정리");
        });
    }


    @Test
    @DisplayName("빈 답, 블록 없음, 배열이 아닌 JSON 은 각각 읽지 못한 까닭을 낸다")
    void invalidAnswers() {
        assertThat(SuggestionBlock.read("  ", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.EMPTY_ANSWER);
        assertThat(SuggestionBlock.read("고를 것이 없다", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.NO_BLOCK);
        assertThat(SuggestionBlock.read("<task-suggestions>{\"a\":1}</task-suggestions>", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.NOT_JSON);
        assertThat(SuggestionBlock.read("<task-suggestions>[ 깨짐</task-suggestions>", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.NOT_JSON);
    }


    @Test
    @DisplayName("빈 배열과 코드 펜스로 감싼 배열도 읽는다. 태그 사이에 낀 서식 문자는 무시한다")
    void emptyAndFencedArrays() {
        assertThat(SuggestionBlock.read("<task-suggestions>[]</task-suggestions>", CATEGORIES).cards()).isEmpty();
        String fenced = "끝\n<task-\uFEFFsuggestions>\n```json\n[" + card("메일 정리해 드릴게요", "mail", "mail:abc") + "]\n```\n</task-suggestions>";
        assertThat(SuggestionBlock.read(fenced, CATEGORIES).cards()).hasSize(1);
    }


    @Test
    @DisplayName("칸 상한, 단계 수, 근거 꼴, 같은 근거 두 번째 카드는 버리고 까닭 분류만 센다")
    void dropsInvalidCards() {
        String longTitle = "가".repeat(41);
        String cards = String.join(",",
            card(longTitle, "life", "knowledge:a"),
            card("단계가 하나인 일", "life", "knowledge:b").replace("[\"서류 목록 확인\", \"빠진 서류 정리\"]", "[\"하나\"]"),
            card("단계가 다섯인 일", "life", "knowledge:c").replace("[\"서류 목록 확인\", \"빠진 서류 정리\"]", "[\"1\",\"2\",\"3\",\"4\",\"5\"]"),
            card("근거 종류가 틀린 일", "life", "web:https://example.com"),
            card("근거가 없는 일", "life", ""),
            card("첫 카드", "life", "knowledge:same"),
            card("같은 근거 카드", "life", "KNOWLEDGE:same"),
            "\"카드가 아니다\"");

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("첫 카드");
        assertThat(read.dropped()).containsEntry("TITLE", 1).containsEntry("STEPS", 2).containsEntry("BASIS", 2)
            .containsEntry("DUPLICATE_BASIS", 1).containsEntry("NOT_OBJECT", 1);
    }


    @Test
    @DisplayName("금액, 이어진 숫자 7자리 이상, 메일 주소, 전화번호 꼴이 든 카드는 버리고 날짜와 짧은 숫자는 받는다")
    void dropsSensitiveText() {
        assertThat(SuggestionBlock.sensitive("관리비 12,000원 납부")).isTrue();
        assertThat(SuggestionBlock.sensitive("보험료 3만 원 확인")).isTrue();
        assertThat(SuggestionBlock.sensitive("주문 1234567 배송 확인")).isTrue();
        assertThat(SuggestionBlock.sensitive("1,234,567 정리")).isTrue();
        assertThat(SuggestionBlock.sensitive("someone@example.com 에 답장")).isTrue();
        assertThat(SuggestionBlock.sensitive("010-1234-5678 로 연락")).isTrue();
        assertThat(SuggestionBlock.sensitive("2027-01-15 마감 전에 서류 3개 정리")).isFalse();
        assertThat(SuggestionBlock.sensitive("12월 원서 접수 준비")).isFalse();

        SuggestionBlock.Read read = SuggestionBlock.read(answer(card("관리비 12,000원 납부해 드릴게요", "life", "mail:x1")), CATEGORIES);
        assertThat(read.cards()).isEmpty();
        assertThat(read.dropped()).containsEntry("SENSITIVE", 1);
    }


    @Test
    @DisplayName("8개를 넘는 카드는 읽지 않는다")
    void readsAtMostEight() {
        StringBuilder cards = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            cards.append(i == 0 ? "" : ",").append(card("일 " + i, "life", "knowledge:k" + i));
        }

        assertThat(SuggestionBlock.read(answer(cards.toString()), CATEGORIES).cards()).hasSize(SuggestionBlock.RECEIVED_MAX);
    }


    private static String answer(String cards) {
        return "고른 제안이다.\n<task-suggestions>\n[" + cards + "]\n</task-suggestions>";
    }


    private static String card(String title, String category, String basis) {
        return "{\"title\": \"" + title + "\", \"description\": \"마감이 다가와 서류를 모아야 한다\", \"goal\": \"메일로 온 안내를 보고 서류를 정리해 줘\","
            + " \"steps\": [\"서류 목록 확인\", \"빠진 서류 정리\"], \"category\": \"" + category + "\", \"basis\": \"" + basis + "\"}";
    }
}
