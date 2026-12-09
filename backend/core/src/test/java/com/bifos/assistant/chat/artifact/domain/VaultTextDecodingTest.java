package com.bifos.assistant.chat.artifact.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 「내 파일」 글 파일의 바이트를 글로 푸는 규칙을 확인한다(file-space-read 설계의 「글 풀기」, 스펙 DECISION14). */
class VaultTextDecodingTest {
    private static final Charset CP949 = Charset.forName("x-windows-949");


    @Test
    @DisplayName("UTF-8 BOM 이 있으면 빼고 UTF-8 로 푼다")
    void stripsUtf8Bom() {
        byte[] body = concat(new byte[] {(byte)0xEF, (byte)0xBB, (byte)0xBF}, "날짜,금액".getBytes(StandardCharsets.UTF_8));

        assertThat(VaultTextDecoding.decode(body)).contains("날짜,금액");
    }


    @Test
    @DisplayName("한글 윈도우에서 만든 CP949 CSV 를 깨지지 않은 한글로 푼다")
    void decodesCp949Csv() {
        byte[] body = "날짜,항목,금액\r\n2026-11-01,식비,12000\r\n".getBytes(CP949);

        assertThat(VaultTextDecoding.decode(body)).contains("날짜,항목,금액\n2026-11-01,식비,12000\n");
    }


    @Test
    @DisplayName("UTF-8 로 풀리는 글은 CP949 로 풀지 않는다")
    void prefersUtf8() {
        assertThat(VaultTextDecoding.decode("가계부 메모".getBytes(StandardCharsets.UTF_8))).contains("가계부 메모");
    }


    @Test
    @DisplayName("UTF-8 로도 CP949 로도 풀리지 않는 바이트는 빈 값이다")
    void rejectsUndecodableBytes() {
        // 0xFF 는 UTF-8 에도 CP949 에도 없는 바이트다
        assertThat(VaultTextDecoding.decode(new byte[] {'a', (byte)0xFF, (byte)0xFF, 'b'})).isEmpty();
    }


    @Test
    @DisplayName("줄바꿈은 \\n 으로 맞추고 \\n 과 \\t 밖의 제어 문자는 지운다")
    void normalizesNewlinesAndDropsControls() {
        String text = "가\r\n나\r다\t라" + (char)1 + "마" + (char)0x1F + "\n";

        assertThat(VaultTextDecoding.decode(text.getBytes(StandardCharsets.UTF_8))).contains("가\n나\n다\t라마\n");
    }


    @Test
    @DisplayName("구간 풀기는 정리한 글의 offset 부터 limit 글자만 남기고 전체 글자 수는 정리한 글로 센다")
    void windowKeepsOnlyRequestedRangeAndCountsAll() {
        String text = "가\r\n나다" + (char)1 + "라마바";
        byte[] cp949 = text.getBytes(CP949);

        assertThat(VaultTextDecoding.window(cp949, 2, 3)).contains(new VaultTextDecoding.Window("나다라", 7));
        assertThat(VaultTextDecoding.window(cp949, 7, 3)).contains(new VaultTextDecoding.Window("", 7));
    }


    @Test
    @DisplayName("이모지 같은 보조 평면 글자는 한 글자로 세고 구간 경계에서 반쪽으로 갈리지 않는다")
    void windowKeepsSurrogatePairsWhole() {
        String smile = new String(Character.toChars(0x1F600));
        byte[] body = ("a" + smile + "b" + smile).getBytes(StandardCharsets.UTF_8);

        assertThat(VaultTextDecoding.window(body, 1, 2)).contains(new VaultTextDecoding.Window(smile + "b", 4));
        assertThat(VaultTextDecoding.window(body, 3, 5)).contains(new VaultTextDecoding.Window(smile, 4));
    }


    @Test
    @DisplayName("작은 버퍼 경계에 CRLF 와 한글이 걸려도 전체를 한 번에 푼 것과 같다")
    void chunkBoundariesDoNotChangeText() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            text.append("줄 ").append(i).append(",식비\r\n");
        }
        String expected = text.toString().replace("\r\n", "\n");

        assertThat(VaultTextDecoding.decode(text.toString().getBytes(CP949))).contains(expected);
        assertThat(VaultTextDecoding.window(text.toString().getBytes(StandardCharsets.UTF_8), 5000, 100).orElseThrow().text())
            .isEqualTo(expected.substring(5000, 5100));
    }


    private static byte[] concat(byte[] head, byte[] tail) {
        byte[] out = new byte[head.length + tail.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(tail, 0, out, head.length, tail.length);
        return out;
    }
}
