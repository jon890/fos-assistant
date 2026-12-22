package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SiteIconPngTest {

    @Test
    @DisplayName("256픽셀의 정지 PNG와 JPEG는 비율을 유지해 작은 PNG가 된다")
    void convertsSupportedImages() throws IOException {
        for (String format : new String[] {"png", "jpeg"}) {
            byte[] converted = SiteIconPng.convert(image(256, 128, format)).orElseThrow();
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(converted));
            assertThat(decoded.getWidth()).isEqualTo(64);
            assertThat(decoded.getHeight()).isEqualTo(32);
            assertThat(converted.length).isLessThanOrEqualTo(24 * 1024);
        }
    }


    @Test
    @DisplayName("ICO의 비트맵 프레임은 건너뛰고 유효한 PNG를 읽는다")
    void readsPngFrame() throws IOException {
        byte[] bitmap = new byte[40];
        byte[] png = image(32, 32, "png");
        assertThat(SiteIconPng.convert(ico(bitmap, png))).isPresent();
        assertThat(SiteIconPng.convert(ico(bitmap))).isEmpty();
    }


    @Test
    @DisplayName("픽셀과 바이트 상한 초과 및 움직이는 PNG는 거절한다")
    void rejectsOversizedAndAnimatedImages() throws IOException {
        assertThat(SiteIconPng.convert(image(257, 16, "png"))).isEmpty();
        assertThat(SiteIconPng.convert(new byte[SiteIconPng.MAX_INPUT_BYTES + 1])).isEmpty();
        byte[] png = image(16, 16, "png");
        byte[] animation = ByteBuffer.allocate(png.length + 12)
            .put(png, 0, 33).putInt(0).putInt(0x6163544c).putInt(0).put(png, 33, png.length - 33).array();
        assertThat(SiteIconPng.convert(animation)).isEmpty();
        assertThat(SiteIconPng.convert(Arrays.copyOf(png, 24))).isEmpty();
    }


    private static byte[] image(int width, int height, String format) throws IOException {
        var bytes = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, bytes)).isTrue();
        return bytes.toByteArray();
    }


    private static byte[] ico(byte[]... frames) {
        int offset = 6 + frames.length * 16;
        int length = offset + Arrays.stream(frames).mapToInt(bytes -> bytes.length).sum();
        var buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putShort((short) 0).putShort((short) 1).putShort((short) frames.length);
        for (byte[] frame : frames) {
            buffer.put((byte) 32).put((byte) 32).putShort((short) 0)
                .putShort((short) 1).putShort((short) 32).putInt(frame.length).putInt(offset);
            offset += frame.length;
        }
        for (byte[] frame : frames) {
            buffer.put(frame);
        }
        return buffer.array();
    }
}
