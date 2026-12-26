package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.Random;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 상한 바로 아래까지 채운 SVG 를 라이브러리까지 거쳐 그리는 비용을 잰다.
 *
 * <p>벽시계 대신 이 스레드가 쓴 CPU 시간과 힙 할당량을 재서, 다른 테스트와 함께 도는 느린 컴퓨터에서도 결과가 흔들리지 않게 한다.
 */
class SiteIconSvgLoadTest {

    /** 재 본 값은 가장 무거운 문서가 0.9초쯤이다. 느린 CI 를 생각해 다섯 배 넘게 여유를 둔다. */
    private static final Duration MAX_CPU = Duration.ofSeconds(5);
    /** 재 본 값은 가장 많이 잡은 문서가 22MB 다. */
    private static final long MAX_ALLOCATED_BYTES = 64L * 1024 * 1024;
    private static final String PAINT = " fill='red' stroke='blue' stroke-linejoin='round' stroke-linecap='round'";


    static Stream<Arguments> heavyDocuments() {
        String gradient = "<radialGradient id='g'><stop offset='0' stop-color='red'/><stop offset='1' stop-color='blue'/></radialGradient>";
        String box = "<rect width='16' height='16' rx='3' fill='url(#g)' stroke='url(#g)' stroke-width='9' opacity='.5'/>";
        String longNumbers = SiteIconSvgTest.svg(path(3_900, "L%s.12345 16.1234L%s.12345 .12345", PAINT));
        return Stream.of(
            Arguments.of("입력 128 KiB", longNumbers + " ".repeat(SiteIconPng.MAX_INPUT_BYTES - longNumbers.length())),
            Arguments.of("그러데이션과 획이 있는 도형으로 채운 요소 500개", SiteIconSvgTest.svg(gradient + box.repeat(496))),
            Arguments.of("변환과 투명도를 겹친 깊이 20",
                SiteIconSvgTest.svg("<g transform='rotate(1)' opacity='.9'>".repeat(18) + path(4_900, "L%s 16L%s 0", PAINT) + "</g>".repeat(18))),
            Arguments.of("use 로 늘린 도형 500개", SiteIconSvgTest.svg("<defs><g id='a'>" + ("<path d='M0 0C1 40 9 -24 16 16S9 -24 0 9'" + PAINT + "/>").repeat(20)
                + "</g></defs>" + "<use href='#a'/>".repeat(25))),
            Arguments.of("한 변 4096", "<svg xmlns='http://www.w3.org/2000/svg' width='4096' height='4096'><g transform='scale(256)'>"
                + path(3_700, "S%s 40 %s 16S%s -24 %s 0", PAINT) + "</g></svg>"),
            Arguments.of("픽셀 좌표 10000 까지 뻗는 곡선", SiteIconSvgTest.svg(path(2_450, "C%1$s 2500 %2$s -2500 %1$s 2500C%1$s -2500 %2$s 2500 %1$s 0", PAINT))),
            Arguments.of("획의 굵기 1250", SiteIconSvgTest.svg(path(2_450, "C%s 40 %s -24 %s 16C%s -24 %s 40 %s 0", PAINT + " stroke-width='1250'"))),
            Arguments.of("위아래를 오가는 path 명령 10000개", SiteIconSvgTest.svg(path(4_999, "L%s 16L%s 0", PAINT))),
            Arguments.of("세 번씩 꺾이는 곡선으로 채운 숫자 30000개",
                SiteIconSvgTest.svg(path(2_499, "C%s 40 %s -24 %s 16C%s -24 %s 40 %s 0", PAINT))),
            Arguments.of("원호로 채운 숫자 30000개", SiteIconSvgTest.svg(path(2_140, "A2 %s 0 1 1 %s 16A2 %s 0 1 1 %s 0", PAINT))),
            Arguments.of("점 목록으로 채운 숫자 30000개",
                SiteIconSvgTest.svg("<polygon points='0 0" + lines(7_490, " %s 16 %s 0") + "'" + PAINT + "/>")));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("heavyDocuments")
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("상한 바로 아래까지 채운 무거운 SVG 도 정한 시간과 메모리 안에서 그린다")
    void drawsHeavyDocumentWithinBudget(String name, String svg) {
        // 결과가 컴퓨터의 빠르기에 따라 달라지지 않게 시간 상한의 시계만 멈춘다. 쓴 시간은 CPU 시간으로 본다.
        assertThat(convertedWithinBudget(svg, () -> 0)).isPresent();
    }


    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("가장 무거운 도형을 use 로 되풀이하면 실제 시계의 1초 상한에서 멈추고 버린다")
    void stopsHeaviestDocumentAtDeadline() {
        String shape = path(2_400, "C%s 40 %s -24 %s 16C%s -24 %s 40 %s 0", " id='p'" + PAINT);
        String svg = SiteIconSvgTest.svg("<defs>" + shape + "</defs>" + "<use href='#p'/>".repeat(490));

        // 다 그리면 수 분이 걸린다. 도형 하나를 그리는 동안은 멈추지 못해 1초를 그만큼 넘긴다.
        assertThat(convertedWithinBudget(svg, System::nanoTime)).isEmpty();
    }


    private static Optional<byte[]> convertedWithinBudget(String svg, LongSupplier nanoTime) {
        byte[] body = svg.getBytes(StandardCharsets.UTF_8);
        var thread = (ThreadMXBean)ManagementFactory.getThreadMXBean();
        long allocated = thread.getCurrentThreadAllocatedBytes();
        long cpu = thread.getCurrentThreadCpuTime();

        Optional<byte[]> png = SiteIconPng.convert(body, nanoTime);

        assertThat(Duration.ofNanos(thread.getCurrentThreadCpuTime() - cpu)).isLessThan(MAX_CPU);
        assertThat(thread.getCurrentThreadAllocatedBytes() - allocated).isPositive().isLessThan(MAX_ALLOCATED_BYTES);
        return png;
    }


    private static String path(int times, String commands, String attributes) {
        return "<path d='M0 0" + lines(times, commands) + "'" + attributes + "/>";
    }


    /** {@code %s} 자리마다 16칸 안의 가로 자리를 넣는다. 위아래를 끝까지 오가므로 픽셀 줄마다 모든 선을 지난다. */
    private static String lines(int times, String commands) {
        var random = new Random(1);
        var text = new StringBuilder();
        for (int i = 0; i < times; i++) {
            text.append(commands.formatted(random.ints(6, 1, 16).boxed().toArray()));
        }
        return text.toString();
    }
}
