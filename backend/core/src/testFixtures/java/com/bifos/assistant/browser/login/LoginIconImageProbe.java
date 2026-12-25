package com.bifos.assistant.browser.login;

import com.bifos.assistant.browser.login.domain.SiteIconPng;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** 실제 서버 이미지의 JRE에서 로그인 파비콘 변환을 네트워크와 파일 캐시 없이 확인한다. */
final class LoginIconImageProbe {

    public static void main(String[] args) throws IOException {
        if (!GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException("화면 없이 실행해야 한다");
        }
        byte[] png = fixture("PNG");
        requireSmallPng(SiteIconPng.convert(png).orElseThrow());
        requireSmallPng(SiteIconPng.convert(fixture("JPEG")).orElseThrow());
        requireSmallPng(SiteIconPng.convert(ico(png)).orElseThrow());
        if (SiteIconPng.convert(ico(new byte[40])).isPresent()) {
            throw new IllegalStateException("비트맵만 있는 ICO를 받았다");
        }
        requireSmallPng(SiteIconPng.convert(svg("<path d='M0 0h32v16H0z' fill='#0050a0'/>")).orElseThrow());
        if (SiteIconPng.convert(svg("<path d='M0 0h32v16H0z'/><text y='9'>글</text>")).isPresent()) {
            throw new IllegalStateException("글꼴이 필요한 SVG를 받았다");
        }
        System.out.println("읽기 전용 서버 이미지에서 파비콘 변환 통과");
    }


    private static byte[] fixture(String format) throws IOException {
        var image = new BufferedImage(256, 128, BufferedImage.TYPE_INT_RGB);
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName(format).next();
        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), writer.getDefaultWriteParam());
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }


    private static byte[] ico(byte[] frame) {
        return ByteBuffer.allocate(22 + frame.length).order(ByteOrder.LITTLE_ENDIAN)
            .putShort((short)0).putShort((short)1).putShort((short)1)
            .put((byte)0).put((byte)128).putShort((short)0).putShort((short)1).putShort((short)32)
            .putInt(frame.length).putInt(22).put(frame).array();
    }


    private static byte[] svg(String content) {
        return ("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 16'>" + content + "</svg>").getBytes(StandardCharsets.UTF_8);
    }


    private static void requireSmallPng(byte[] bytes) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var reader = ImageIO.getImageReaders(input).next();
            try {
                reader.setInput(input, true, true);
                if (!"PNG".equalsIgnoreCase(reader.getFormatName()) || reader.getWidth(0) != 64
                    || reader.getHeight(0) != 32 || bytes.length > 24 * 1024) {
                    throw new IllegalStateException("정한 범위의 PNG가 아니다");
                }
            } finally {
                reader.dispose();
            }
        }
    }
}
