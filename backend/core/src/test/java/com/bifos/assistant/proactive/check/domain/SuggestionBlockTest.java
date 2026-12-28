package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.SuggestionDropReason;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 비서 제안 결과 블록의 읽기와 카드 검사 표(docs/features/agent/task-catalog/design.md 의 「제안 결과 받기(PR3)」 와 「근거를 보이는 제안(PR5, PR6)」, 스펙 REQ11,
 * REQ13, REQ19, REQ20, REQ22)를 본다. 값은 합성이다.
 */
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
        assertThat(SuggestionBlock.read("<task-suggestions>{\"cards\":{}}</task-suggestions>", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.NOT_JSON);
        assertThat(SuggestionBlock.read("<task-suggestions>\"글\"</task-suggestions>", CATEGORIES).invalid()).isEqualTo(CheckInvalidReason.NOT_JSON);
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
        assertThat(dropped(read)).containsEntry("TITLE", 1).containsEntry("STEPS", 2).containsEntry("BASIS", 2)
            .containsEntry("DUPLICATE_BASIS", 1).containsEntry("NOT_OBJECT", 1);
    }


    @Test
    @DisplayName("받지 못한 카드는 틀린 칸마다 까닭을 모두 적고, 받은 값은 까닭에 옮기지 않는다")
    void tellsEveryWrongField() {
        String wrong = "{\"title\": \"" + "가".repeat(41) + "\", \"evidence\": \"관리비 12,000원이 나왔어요\", \"why\": \"\", \"offer\": \"someone@example.com 에 답할게요\","
            + " \"goal\": \"010-1234-5678 로 연락해 줘\", \"steps\": [\"주문 1234567 찾기\", \"" + "나".repeat(41) + "\"], \"basis\": \"web:x\"}";

        SuggestionBlock.Checked checked = SuggestionBlock.read(answer(wrong), CATEGORIES).checked().getFirst();

        assertThat(checked.card()).isNull();
        assertThat(checked.problems()).extracting(SuggestionProblem::field)
            .containsExactly("title", "why", "steps[1]", "basis", "evidence", "offer", "goal", "steps[0]");
        assertThat(checked.problems()).extracting(SuggestionProblem::message)
            .contains("지금 41자다. 40자까지 받는다.")
            .anySatisfy(message -> assertThat(message).contains("금액"))
            .anySatisfy(message -> assertThat(message).contains("메일 주소"))
            .anySatisfy(message -> assertThat(message).contains("전화번호"))
            .anySatisfy(message -> assertThat(message).contains("이어진 숫자"))
            .noneSatisfy(message -> assertThat(message).containsAnyOf("12,000", "someone", "1234"));
    }


    @Test
    @DisplayName("이웃한 두 칸에 나눠 적은 금액도 받지 않는다")
    void rejectsAmountSplitAcrossFields() {
        String split = threeParts("관리비 확인 카드", "이번 관리비는 12,000", "원 단위로 확인해요", "할 일", "mail:x2");

        SuggestionBlock.Checked checked = SuggestionBlock.read(answer(split), CATEGORIES).checked().getFirst();

        assertThat(checked.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.reason()).isEqualTo(SuggestionDropReason.SENSITIVE);
            assertThat(problem.message()).contains("이웃한 칸", "금액");
        });
    }


    @Test
    @DisplayName("금액, 이어진 숫자 7자리 이상, 메일 주소, 전화번호 꼴이 든 카드는 버리고 날짜와 짧은 숫자는 받는다")
    void dropsSensitiveText() {
        assertThat(SuggestionBlock.sensitive("관리비 12,000원 납부")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("보험료 3만 원 확인")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("주문 1234567 배송 확인")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("1,234,567 정리")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("someone@example.com 에 답장")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("010-1234-5678 로 연락")).isNotEmpty();
        assertThat(SuggestionBlock.sensitive("2027-01-15 마감 전에 서류 3개 정리")).isEmpty();
        assertThat(SuggestionBlock.sensitive("12월 원서 접수 준비")).isEmpty();

        SuggestionBlock.Read read = SuggestionBlock.read(answer(card("관리비 12,000원 납부해 드릴게요", "life", "mail:x1")), CATEGORIES);
        assertThat(read.cards()).isEmpty();
        assertThat(dropped(read)).containsEntry("SENSITIVE", 1);
    }


    @Test
    @DisplayName("8개를 넘는 카드는 받지 않고 수를 넘었다고 알린다")
    void readsAtMostEight() {
        StringBuilder cards = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            cards.append(i == 0 ? "" : ",").append(card("일 " + i, "life", "knowledge:k" + i));
        }

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards.toString()), CATEGORIES);

        assertThat(read.cards()).hasSize(SuggestionBlock.RECEIVED_MAX);
        assertThat(dropped(read)).containsOnly(Map.entry("TOO_MANY", 2));
    }


    @Test
    @DisplayName("객체 꼴 블록은 카드와 건너뛴 기록을 함께 읽고, 설명은 세 칸을 빈칸 하나로 붙이며 끝 부호가 없는 칸에만 마침표를 붙인다")
    void readsObjectBlockAndJoinsThreeParts() {
        String card = threeParts("교환 기한 챙겨 드릴게요", "가상몰에서 산 이어폰의 교환 기한이 금요일이에요", "기한이 지나면 교환을 못 해요!",
            "문제가 있나요?", "order:k1@2026-12-19");
        String answer = "<task-suggestions>{\"cards\": [" + card + "], \"skipped\": [\"execution:42\"]}</task-suggestions>";

        SuggestionBlock.Read read = SuggestionBlock.read(answer, CATEGORIES);

        assertThat(read.skipped()).containsExactly("execution:42");
        assertThat(read.cards()).singleElement().satisfies(read1 -> {
            assertThat(read1.description()).isEqualTo("가상몰에서 산 이어폰의 교환 기한이 금요일이에요. 기한이 지나면 교환을 못 해요! 문제가 있나요?");
            assertThat(read1.evidence()).isEqualTo("가상몰에서 산 이어폰의 교환 기한이 금요일이에요");
            assertThat(read1.why()).isEqualTo("기한이 지나면 교환을 못 해요!");
            assertThat(read1.offer()).isEqualTo("문제가 있나요?");
        });
    }


    @Test
    @DisplayName("세 칸 가운데 하나가 비거나 없으면 THREE_PARTS 로 버리고, 옛 배열 꼴의 description 한 칸 카드도 THREE_PARTS 다. 배열 꼴의 새 칸 카드는 읽는다")
    void dropsCardsWithoutThreeParts() {
        String oldCard = "{\"title\": \"옛 꼴 카드\", \"description\": \"마감이 다가온다\", \"goal\": \"서류를 정리해 줘\","
            + " \"steps\": [\"하나\", \"둘\"], \"category\": \"life\", \"basis\": \"knowledge:old\"}";
        String cards = String.join(",",
            oldCard,
            threeParts("근거가 빈 카드", " ", "까닭", "할 일", "knowledge:a"),
            card("새 칸 카드", "life", "knowledge:b"));

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("새 칸 카드");
        assertThat(dropped(read)).containsEntry("THREE_PARTS", 2);
        assertThat(read.skipped()).isEmpty();
    }


    @Test
    @DisplayName("세 칸 하나하나에는 상한이 없고, 붙인 설명이 160자 안이면 받고 넘으면 DESCRIPTION 으로 버린다")
    void limitsJoinedDescriptionOnly() {
        String longEvidence = "가".repeat(120);
        String fits = threeParts("긴 근거 카드", longEvidence, "나".repeat(18), "다".repeat(17), "knowledge:fits");
        String over = threeParts("넘는 카드", longEvidence, "나".repeat(19), "다".repeat(17), "knowledge:over");

        SuggestionBlock.Read read = SuggestionBlock.read(answer(fits + "," + over), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("긴 근거 카드");
        assertThat(read.cards().getFirst().description().codePointCount(0, read.cards().getFirst().description().length())).isEqualTo(160);
        assertThat(dropped(read)).containsEntry("DESCRIPTION", 1);
    }


    @Test
    @DisplayName("세 칸에 금액, 긴 숫자, 메일 주소 꼴이 들면 SENSITIVE 로 버리고, 물건 이름과 사이트 이름은 받는다")
    void checksThreePartsForSensitiveText() {
        String cards = String.join(",",
            threeParts("금액 카드", "가상몰 주문이 12,000원이에요", "까닭", "할 일", "order:a"),
            threeParts("번호 카드", "근거", "주문 1234567 이 늦어요", "할 일", "order:b"),
            threeParts("메일 카드", "근거", "까닭", "someone@example.com 에 답할게요", "mail:c"),
            threeParts("물건 카드", "가상몰에서 산 무선 이어폰의 교환 기한이 금요일이에요", "까닭", "할 일", "order:d"));

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("물건 카드");
        assertThat(dropped(read)).containsEntry("SENSITIVE", 3);
    }


    @Test
    @DisplayName("readIds 와 skipped 는 꼴이 달라도 그대로 남고 글이 아닌 원소만 빠지며 앞 몇 개와 60자로 잘린다. readFrom 은 없어도 카드가 남고 80자로 잘린다")
    void keepsReadRecordsWithoutChecking() {
        String withReads = card("읽은 기록 카드", "life", "knowledge:r").replace("}",
            ", \"readIds\": [\"execution:41\", 7, \"아무 글\", null, \"" + "x".repeat(70) + "\", \"memory:1\", \"memory:2\", \"memory:3\"],"
                + " \"readFrom\": \"" + "가".repeat(90) + "\"}");
        String noReads = card("기록 없는 카드", "life", "knowledge:n");
        StringBuilder skipped = new StringBuilder("[1, \"자유 글\"");
        for (int i = 0; i < 12; i++) {
            skipped.append(", \"execution:").append(i).append('"');
        }
        String answer = "<task-suggestions>{\"cards\": [" + withReads + "," + noReads + "], \"skipped\": " + skipped + "]}</task-suggestions>";

        SuggestionBlock.Read read = SuggestionBlock.read(answer, CATEGORIES);

        assertThat(read.cards()).hasSize(2);
        SuggestionBlock.Card first = read.cards().getFirst();
        assertThat(first.readIds()).containsExactly("execution:41", "아무 글", "x".repeat(60), "memory:1", "memory:2");
        assertThat(first.readFrom()).isEqualTo("가".repeat(80));
        assertThat(read.cards().get(1).readIds()).isEmpty();
        assertThat(read.cards().get(1).readFrom()).isNull();
        assertThat(read.skipped()).hasSize(10).startsWith("자유 글", "execution:0");
    }


    @Test
    @DisplayName("부탁 번호가 있는 카드는 근거를 보지 않고 받아 근거 없이 두며, 여럿이어도 같은 근거로 보지 않는다. 번호가 없거나 비면 지금처럼 근거를 본다")
    void readsAskCardsWithoutBasis() {
        String cards = String.join(",",
            card("예약 카드", "life", "").replace("}", ", \"asks\": [\"a2\", \"a9\", 7, \"a16\"]}"),
            card("다른 예약 카드", "life", "knowledge:x").replace("}", ", \"asks\": [\"a1\"]}"),
            card("빈 번호 카드", "life", "").replace("}", ", \"asks\": []}"),
            card("근거 카드", "life", "knowledge:x"));

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("예약 카드", "다른 예약 카드", "근거 카드");
        assertThat(read.cards()).extracting(SuggestionBlock.Card::basis).containsExactly(null, null, "knowledge:x");
        assertThat(read.cards().getFirst().asks()).containsExactly("a2", "a9", "a16");
        assertThat(read.cards().getLast().asks()).isEmpty();
        assertThat(dropped(read)).containsOnly(Map.entry("BASIS", 1));
    }


    @Test
    @DisplayName("지난 부탁의 근거는 부탁 번호만, 공개 정보의 근거는 날짜나 달이 붙은 것만 받는다")
    void readsAskAndPublicBases() {
        String cards = String.join(",",
            card("부탁", "life", "ask:a3"),
            card("날짜", "life", "public:car-tax-prepay@2027-01-31"),
            card("달", "life", "public:winter-pipe-check@2026-12"),
            card("번호가 아닌 부탁", "life", "ask:자전거"),
            card("날짜를 붙인 부탁", "life", "ask:a3@2026-12-20"),
            card("날짜 없는 공개 정보", "life", "public:winter-pipe-check"));

        SuggestionBlock.Read read = SuggestionBlock.read(answer(cards), CATEGORIES);

        assertThat(read.cards()).extracting(SuggestionBlock.Card::title).containsExactly("부탁", "날짜", "달");
        assertThat(dropped(read)).containsOnly(Map.entry("BASIS", 3));
        assertThat(SuggestionBasis.askNumber(read.cards().getFirst().basis())).contains("a3");
        assertThat(SuggestionBasis.askNumber(read.cards().get(1).basis())).isEmpty();
    }


    /** 버린 카드의 첫 까닭과 수다. */
    private static Map<String, Integer> dropped(SuggestionBlock.Read read) {
        return read.checked().stream().filter(checked -> checked.card() == null)
            .collect(Collectors.toMap(checked -> checked.problems().getFirst().reason().name(), checked -> 1, Integer::sum));
    }


    private static String answer(String cards) {
        return "고른 제안이다.\n<task-suggestions>\n[" + cards + "]\n</task-suggestions>";
    }


    private static String card(String title, String category, String basis) {
        return "{\"title\": \"" + title + "\", \"evidence\": \"연말정산 서류 마감이 다가와요\", \"why\": \"서류를 모아야 해요\", \"offer\": \"알려 주면 정리할게요\","
            + " \"goal\": \"메일로 온 안내를 보고 서류를 정리해 줘\","
            + " \"steps\": [\"서류 목록 확인\", \"빠진 서류 정리\"], \"category\": \"" + category + "\", \"basis\": \"" + basis + "\"}";
    }


    private static String threeParts(String title, String evidence, String why, String offer, String basis) {
        return "{\"title\": \"" + title + "\", \"evidence\": \"" + evidence + "\", \"why\": \"" + why + "\", \"offer\": \"" + offer + "\","
            + " \"goal\": \"안내를 보고 정리해 줘\", \"steps\": [\"하나\", \"둘\"], \"category\": \"life\", \"basis\": \"" + basis + "\"}";
    }
}
