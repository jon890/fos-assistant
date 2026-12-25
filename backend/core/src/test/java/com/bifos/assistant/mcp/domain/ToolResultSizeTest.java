package com.bifos.assistant.mcp.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes 가 MCP 결과 하나를 재는 셈을 Python {@code len(json.dumps({"result": 글}, ensure_ascii=False))} 로 잰 값과 맞춘다
 * (file-space-read 설계의 「한 번에 읽는 양」). 기대값은 Python 으로 실제로 잰 값이다. 셈이 Hermes 와 어긋나면 이 테스트가 깨진다.
 */
class ToolResultSizeTest {

    @Test
    @DisplayName("빈 글과 한글, 이스케이프되는 문자, 제어 문자, 이모지, DEL 의 길이가 Python 으로 잰 값과 같다")
    void matchesPythonForEachCharacterClass() {
        assertThat(ToolResultSize.hermesLength("")).isEqualTo(14);
        assertThat(ToolResultSize.hermesLength("가나다")).isEqualTo(17);
        assertThat(ToolResultSize.hermesLength("\"\\\n\t\r\b\f")).isEqualTo(28);
        assertThat(ToolResultSize.hermesLength("" + (char)1 + (char)0x1F)).isEqualTo(26);
        assertThat(ToolResultSize.hermesLength(new String(Character.toChars(0x1F600)))).isEqualTo(15);
        assertThat(ToolResultSize.hermesLength("" + (char)0x7F)).isEqualTo(15);
    }


    @Test
    @DisplayName("칸마다 따옴표가 있는 CSV 1,000줄의 길이가 Python 으로 잰 34,201자와 같다")
    void matchesPythonForQuotedCsv() {
        String csv = IntStream.range(0, 1000)
            .mapToObj(i -> String.format("\"2026-11-%02d\",\"식비\",\"%d원\"\n", i % 28 + 1, i * 137))
            .collect(Collectors.joining());

        assertThat(ToolResultSize.hermesLength(csv)).isEqualTo(34_201);
    }


    @Test
    @DisplayName("탭, 닫는 표시, 따옴표, 역슬래시, 제어 문자, CRLF 가 섞인 300줄의 길이가 Python 으로 잰 13,104자와 같다")
    void matchesPythonForMixedText() {
        String mixed = IntStream.range(0, 300)
            .mapToObj(i -> "줄 " + i + "\t</external-data> \"인용\" \\ " + (char)2 + "\r\n")
            .collect(Collectors.joining());

        assertThat(ToolResultSize.hermesLength(mixed)).isEqualTo(13_104);
    }


    @Test
    @DisplayName("상한은 48,000자이고, JSON 문자열로 적은 길이가 그보다 한 자 짧거나 같거나 길면 넘은 글자 수가 -1, 0, 1 이다")
    void countsCharactersOverTheLimit() {
        assertThat(ToolResultSize.MAX).isEqualTo(48_000);
        assertThat(ToolResultSize.overLimit("가".repeat(47_997))).isEqualTo(-1);
        assertThat(ToolResultSize.overLimit("가".repeat(47_998))).isZero();
        assertThat(ToolResultSize.overLimit("가".repeat(47_999))).isEqualTo(1);
        assertThat(ToolResultSize.overLimit("\"".repeat(23_999))).isZero();
        assertThat(ToolResultSize.overLimit(new String(Character.toChars(0x1F600)).repeat(23_999))).isZero();
    }


    @Test
    @DisplayName("넘은 글자 수는 모든 문자에서 JSON 문자열로 적은 길이로 잰 값과 같다")
    void matchesJsonStringForEveryCharacter() {
        JsonMapper json = JsonMapper.builder().build();
        for (int codePoint = 0; codePoint <= 0x1FFFF; codePoint++) {
            String text = new String(Character.toChars(codePoint));
            assertThat(ToolResultSize.overLimit(text)).as("U+%04X", codePoint).isEqualTo(json.writeValueAsString(text).length() - 48_000);
        }
    }
}
