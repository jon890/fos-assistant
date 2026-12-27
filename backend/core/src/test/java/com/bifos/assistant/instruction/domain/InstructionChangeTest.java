package com.bifos.assistant.instruction.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 변경 파일이 앞 모양 번호의 글에 꼭 적힌 짝만 적용하는지 본다. */
class InstructionChangeTest {

    private static final String KEEP = "읽기만 한다.";

    private static final InstructionDocument PREVIOUS = InstructionDocument.parse("""
        ---
        key: sample
        contract: 1
        guards:
          - text: 읽기만 한다.
            keeps: 부탁 없는 쓰기를 막는다
          - text: 확인하고 뺀 문장.
            keeps: 다른 규칙
        accepted-guards:
          - 확인하고 뺀 문장.
        later: 뒤 이미지가 더한 칸
        ---
        첫 문장.
        관리자가 고친 문장.
        읽기만 한다.
        """);


    @Test
    @DisplayName("짝에 적힌 문장만 바꾸고 관리자가 고친 문장, 보호 문장, 모르는 머리 칸은 그대로 둔다")
    void replacesOnlyListedSentences() {
        InstructionChange change = change("<<< 앞\n첫 문장.\n=== 뒤\n새 첫 문장.\n둘째 줄.\n>>>");
        InstructionDocument next = change.apply(PREVIOUS, 7);

        assertThat(next.render()).isEqualTo("""
            ---
            key: sample
            contract: 2
            from: 1@r7
            from-hash: %s
            change-hash: %s
            guards:
              - text: 읽기만 한다.
                keeps: 부탁 없는 쓰기를 막는다
              - text: 확인하고 뺀 문장.
                keeps: 다른 규칙
            accepted-guards:
              - 확인하고 뺀 문장.
            later: 뒤 이미지가 더한 칸
            ---
            새 첫 문장.
            둘째 줄.
            관리자가 고친 문장.
            읽기만 한다.""".formatted(PREVIOUS.bodyHash(), change.hash()));
        assertThat(InstructionDocument.parse(next.render())).isEqualTo(next);
    }


    @Test
    @DisplayName("변경 파일의 머리에 영어 요지가 있으면 앞 글의 요지를 바꾸고, 없으면 앞 요지를 그대로 둔다")
    void replacesLeadOnlyWhenGiven() {
        InstructionDocument previous = PREVIOUS.withLead("Old lead.");
        String pair = "<<< 앞\n첫 문장.\n=== 뒤\n새 첫 문장.\n>>>";

        InstructionDocument changed = InstructionChange.parse("---\nkey: sample\ncontract: 2\nlead: New lead.\n---\n" + pair).apply(previous, 7);

        assertThat(changed.lead()).contains("New lead.");
        assertThat(changed.others()).containsExactly("later: 뒤 이미지가 더한 칸", "lead: New lead.");
        assertThat(change(pair).apply(previous, 7).lead()).contains("Old lead.");
    }


    @Test
    @DisplayName("보호 문장의 짝은 본문과 머리의 보호 문장, 지키는 것을 함께 바꾼다")
    void replacesGuardWithItsKeeps() {
        InstructionDocument next = change("""
            <<< 앞
            첫 문장.
            === 뒤
            >>>

            <<< 앞 guard
            keeps: 부탁 없는 쓰기와 보내기를 막는다
            읽기만 한다.
            === 뒤
            읽기와 찾기만 한다.
            >>>
            """).apply(PREVIOUS, 1);

        assertThat(next.guards()).contains(new InstructionGuard("읽기와 찾기만 한다.", "부탁 없는 쓰기와 보내기를 막는다"));
        assertThat(next.body()).isEqualTo("\n관리자가 고친 문장.\n읽기와 찾기만 한다.");
    }


    @Test
    @DisplayName("머리에 적은 보호 문장은 짝이 없어도 지금 글의 보호 문장에 더하고, 이미 보호하는 문장은 그대로 두며, 본문은 바꾸지 않는다")
    void addsGuardsFromHeader() {
        InstructionDocument next = guards("관리자가 고친 문장.", KEEP).apply(PREVIOUS, 1);

        assertThat(next.body()).isEqualTo(PREVIOUS.body());
        assertThat(next.guards()).containsExactly(PREVIOUS.guards().get(0), PREVIOUS.guards().get(1), new InstructionGuard("관리자가 고친 문장.", "새로 지키는 것"));
    }


    @Test
    @DisplayName("더할 보호 문장이 지금 글에 없으면 거절하고 메시지에 본문을 담지 않는다")
    void rejectsGuardMissingFromBody() {
        assertThatThrownBy(() -> guards("없는 문장.").apply(PREVIOUS, 1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("1번째 보호 문장")
            .hasMessageNotContaining("없는 문장.");
    }


    @Test
    @DisplayName("보호 문장을 보통 짝으로 바꾸거나, 앞 문장이 없거나 두 번 나오거나, 지키는 것이 빠지면 거절하고 메시지에 본문을 담지 않는다")
    void rejectsUnsafeOrAmbiguousPairs() {
        for (String body : List.of(
            "<<< 앞\n" + KEEP + "\n=== 뒤\n마음대로 한다.\n>>>",
            "<<< 앞\n없는 문장.\n=== 뒤\n새 문장.\n>>>",
            "<<< 앞\n문장\n=== 뒤\n새 문장.\n>>>",
            "<<< 앞 guard\n" + KEEP + "\n=== 뒤\n새 문장.\n>>>",
            "<<< 앞 guard\nkeeps: 무엇\n첫 문장.\n=== 뒤\n새 문장.\n>>>",
            "<<< 앞\n첫 문장.\n=== 뒤\n새 문장.\n>>>\n짝이 아닌 줄",
            "짝이 없다")) {
            assertThatThrownBy(() -> change(body).apply(PREVIOUS, 1))
                .as(body)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContainingAny("문장.", KEEP, "마음대로");
        }
    }


    @Test
    @DisplayName("새 지시문의 변경 파일은 전체 글을 갖고 머리의 create 표시는 저장할 글에 남지 않는다")
    void createsWholeDocument() {
        InstructionChange created = InstructionChange.parse("---\n# 안내\nkey: sample\ncontract: 1\ncreate: true\n---\n새 글.\n");

        assertThat(created.creates()).isTrue();
        assertThat(created.created().render()).isEqualTo("---\nkey: sample\ncontract: 1\nchange-hash: " + created.hash() + "\n---\n새 글.");
        assertThat(change("<<< 앞\n가\n=== 뒤\n나\n>>>").creates()).isFalse();
    }


    @Test
    @DisplayName("확인하고 뺀 보호 문장이 본문에 다시 들어오면 그 확인을 지운다")
    void forgetsAcceptanceWhenGuardReturns() {
        assertThat(PREVIOUS.withBody("다른 글.").acceptedGuards()).containsExactly("확인하고 뺀 문장.");
        assertThat(PREVIOUS.withBody("앞.\n확인하고\n뺀 문장.").acceptedGuards()).as("줄바꿈의 차이는 보지 않는다").isEmpty();
    }


    private static InstructionChange guards(String... texts) {
        String header = Stream.of(texts).map(text -> "  - text: " + text + "\n    keeps: 새로 지키는 것\n").collect(Collectors.joining());
        return InstructionChange.parse("---\nkey: sample\ncontract: 2\nguards:\n" + header + "---\n");
    }


    private static InstructionChange change(String body) {
        return InstructionChange.parse("---\nkey: sample\ncontract: 2\n---\n" + body);
    }
}
