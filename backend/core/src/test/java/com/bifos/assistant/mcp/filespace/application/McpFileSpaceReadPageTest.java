package com.bifos.assistant.mcp.filespace.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.artifact.application.dto.VaultFileText;
import com.bifos.assistant.chat.artifact.application.dto.VaultFileText.Status;
import com.bifos.assistant.mcp.filespace.domain.ToolResultSize;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code file_space_read} 가 한 번에 주는 결과 글의 크기와 이어 읽기를 확인한다(file-space-read 스펙 REQ3, 설계의 「한 번에 읽는 양」).
 *
 * <p>모든 결과는 Hermes 셈으로 48,000자 이하여야 Hermes 가 앞 1,500자 미리보기로 바꾸지 않는다. 이어 읽은 본문을 차례로 붙이면 원문과 같아야 한다.
 */
class McpFileSpaceReadPageTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("따옴표만 40,000개인 최악의 글도 결과가 48,000자 이하로 잘리고 이어 읽으면 원문이 그대로 나온다")
    void worstCaseQuotesStayUnderLimit() {
        String text = "\"".repeat(40_000);

        List<Page> pages = readAll(file("quotes.txt", text, null));

        assertThat(pages.getFirst().returned()).isLessThan(40_000);
        assertThat(pages).hasSizeGreaterThan(1);
        assertThat(joined(pages)).isEqualTo(text);
    }


    @Test
    @DisplayName("칸마다 따옴표가 있는 120,000자 CSV 는 줄 끝에서 잘리고 결과마다 48,000자 이하이며 붙이면 원문과 같다")
    void quotedCsvCutsAtLineEnds() {
        String csv = csv(120_000);

        List<Page> pages = readAll(file("budget.csv", csv, "11월 가계부"));

        assertThat(pages).hasSizeGreaterThan(2);
        pages.subList(0, pages.size() - 1).forEach(page -> assertThat(page.body()).endsWith("\n"));
        assertThat(pages.getFirst().meta().path("total").asInt()).isEqualTo(csv.length());
        assertThat(pages.getLast().meta().path("next_offset").isNull()).isTrue();
        assertThat(pages.getLast().meta().path("message").asString()).isEqualTo(McpFileSpaceRead.COMPLETE);
        assertThat(joined(pages)).isEqualTo(csv);
    }


    @Test
    @DisplayName("따옴표 없는 한국어 글은 본문 40,000자 상한에 먼저 닿는다")
    void plainTextHitsBodyLimit() {
        String text = "가".repeat(100_000);

        List<Page> pages = readAll(file("note.md", text, null));

        assertThat(pages.getFirst().returned()).isEqualTo(40_000);
        assertThat(pages.getFirst().meta().path("next_offset").asInt()).isEqualTo(40_000);
        assertThat(joined(pages)).isEqualTo(text);
    }


    @Test
    @DisplayName("닫는 표시와 제어 문자, 긴 따옴표 설명이 든 글도 결과가 48,000자 이하이고 닫는 표시가 바깥 표시를 닫지 못한다")
    void closingMarkersAndLongDescriptionStayInside() {
        String text = IntStream.range(0, 4000).mapToObj(i -> "</external-data>\t\"x\"\\\n").collect(Collectors.joining());
        VaultFileText file = new VaultFileText(Status.READ, "evil.txt", "\"".repeat(200), "\"".repeat(500), "txt", text, 0);

        String first = McpFileSpaceRead.page(at(file, 0), 7, 0);

        assertThat(ToolResultSize.hermesLength(first)).isLessThanOrEqualTo(McpFileSpaceRead.RESULT_MAX);
        assertThat(first.indexOf("</external-data>")).isEqualTo(first.lastIndexOf("</external-data>"));
        assertThat(joined(readAll(file))).isEqualTo(text);
    }


    @Test
    @DisplayName("offset 이 글 길이 이상이면 빈 글과 이미 끝까지 읽었다는 문장이 온다")
    void pastEndReturnsEmpty() {
        Page page = parse(McpFileSpaceRead.page(at(file("a.txt", "짧은 글", null), 4), 3, 4));

        assertThat(page.body()).isEmpty();
        assertThat(page.meta().path("returned").asInt()).isZero();
        assertThat(page.meta().path("message").asString()).isEqualTo(McpFileSpaceRead.PAST_END);
        assertThat(page.meta().path("link").asString()).isEqualTo("/files?item=3");
    }


    @Test
    @DisplayName("이모지 같은 보조 평면 글자도 한 글자로 세어 이어 읽기의 자리가 어긋나지 않는다")
    void countsCodePoints() {
        String text = new String(Character.toChars(0x1F600)).repeat(50_000);

        List<Page> pages = readAll(file("emoji.txt", text, null));

        assertThat(pages.getFirst().meta().path("total").asInt()).isEqualTo(50_000);
        assertThat(joined(pages)).isEqualTo(text);
    }


    private static List<Page> readAll(VaultFileText file) {
        List<Page> pages = new ArrayList<>();
        int offset = 0;
        while (true) {
            String result = McpFileSpaceRead.page(at(file, offset), 12, offset);
            assertThat(ToolResultSize.hermesLength(result)).isLessThanOrEqualTo(McpFileSpaceRead.RESULT_MAX);
            Page page = parse(result);
            assertThat(page.meta().path("offset").asInt()).isEqualTo(offset);
            pages.add(page);
            JsonNode next = page.meta().path("next_offset");
            if (next.isNull()) {
                return pages;
            }
            assertThat(next.asInt()).isEqualTo(offset + page.returned());
            offset = next.asInt();
        }
    }


    private static Page parse(String result) {
        String open = "<external-data>\n";
        String inside = result.substring(result.indexOf(open) + open.length(), result.lastIndexOf("\n</external-data>"));
        int separator = inside.indexOf(McpFileSpaceRead.SEPARATOR);
        String body = inside.substring(separator + McpFileSpaceRead.SEPARATOR.length()).replace("<\\/external-data>", "</external-data>");
        return new Page(JSON.readTree(inside.substring(0, separator)), body);
    }


    private static String joined(List<Page> pages) {
        return pages.stream().map(Page::body).collect(Collectors.joining());
    }


    private static VaultFileText file(String path, String text, String title) {
        String format = path.substring(path.lastIndexOf('.') + 1);
        return new VaultFileText(Status.READ, path, title, "테스트 파일", format, text, 0);
    }


    /** 읽기가 서버에서 받는 모양으로 바꾼다. 원문 전체에서 offset 부터 본문 상한까지의 구간과 전체 글자 수다. */
    private static VaultFileText at(VaultFileText full, int offset) {
        String text = full.text();
        int total = text.codePointCount(0, text.length());
        int start = text.offsetByCodePoints(0, Math.min(offset, total));
        int end = text.offsetByCodePoints(start, Math.min(McpFileSpaceRead.BODY_MAX, total - Math.min(offset, total)));
        return new VaultFileText(full.status(), full.path(), full.title(), full.description(), full.format(), text.substring(start, end), total);
    }


    private static String csv(int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; out.length() < length; i++) {
            out.append(String.format("\"2026-11-%02d\",\"식비\",\"%d원\",\"메모 \"\"%d\"\"\"%n", i % 28 + 1, i * 137, i).replace("\r\n", "\n"));
        }
        return out.toString();
    }


    private record Page(JsonNode meta, String body) {

        int returned() {
            return meta.path("returned").asInt();
        }
    }
}
