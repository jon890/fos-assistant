package com.bifos.assistant.browser.login.domain;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.function.LongSupplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 공개로 받은 정지 이미지와 SVG 에서 저장할 작은 PNG를 만든다. 파일 캐시를 쓰지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SiteIconPng {

    public static final int MAX_INPUT_BYTES = 128 * 1024;
    private static final int MAX_INPUT_SIDE = 256;
    private static final int MAX_OUTPUT_SIDE = 64;
    private static final int MAX_OUTPUT_BYTES = 24 * 1024;
    private static final byte[] PNG = {(byte)0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final byte[] JPEG = {(byte)0xff, (byte)0xd8, (byte)0xff};
    private static final int ICO_HEADER = 6;
    private static final int ICO_ENTRY = 16;


    public static Optional<byte[]> convert(byte[] body) {
        return convert(body, System::nanoTime);
    }


    /** 시간 상한을 재는 시계를 받는다. 느린 컴퓨터에서도 같은 결과를 확인하는 테스트가 쓴다. */
    static Optional<byte[]> convert(byte[] body, LongSupplier nanoTime) {
        if (body.length == 0 || body.length > MAX_INPUT_BYTES) {
            return Optional.empty();
        }
        if (startsWith(body, PNG)) {
            return stillPng(body) ? decode(body, "PNG") : Optional.empty();
        }
        if (startsWith(body, JPEG)) {
            return decode(body, "JPEG");
        }
        if (SiteIconSvg.looksLikeXml(body)) {
            return SiteIconSvg.draw(body, MAX_OUTPUT_SIDE, nanoTime).flatMap(SiteIconPng::encode);
        }
        return ico(body);
    }


    private static Optional<byte[]> ico(byte[] body) {
        if (body.length < ICO_HEADER) {
            return Optional.empty();
        }
        ByteBuffer directory = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        int reserved = Short.toUnsignedInt(directory.getShort());
        int type = Short.toUnsignedInt(directory.getShort());
        int count = Short.toUnsignedInt(directory.getShort());
        int directoryEnd = ICO_HEADER + count * ICO_ENTRY;
        if (reserved != 0 || type != 1 || count == 0 || directoryEnd > body.length) {
            return Optional.empty();
        }
        var decoded = new HashSet<Long>();
        for (int i = 0; i < count && !Thread.currentThread().isInterrupted(); i++) {
            int entry = ICO_HEADER + i * ICO_ENTRY;
            long size = Integer.toUnsignedLong(directory.getInt(entry + 8));
            long offset = Integer.toUnsignedLong(directory.getInt(entry + 12));
            if (offset < directoryEnd || size < PNG.length || offset + size > body.length
                || !Arrays.equals(body, (int)offset, (int)offset + PNG.length, PNG, 0, PNG.length)
                || !decoded.add((offset << 32) | size)) {
                continue;
            }
            byte[] frame = Arrays.copyOfRange(body, (int)offset, (int)(offset + size));
            if (stillPng(frame)) {
                Optional<byte[]> png = decode(frame, "PNG");
                if (png.isPresent()) {
                    return png;
                }
            }
        }
        return Optional.empty();
    }


    private static boolean stillPng(byte[] body) {
        ByteBuffer input = ByteBuffer.wrap(body);
        for (int offset = PNG.length; offset <= body.length - 12;) {
            long length = Integer.toUnsignedLong(input.getInt(offset));
            long end = offset + 12L + length;
            int type = input.getInt(offset + 4);
            if (end > body.length || type == 0x6163544c || type == 0x6663544c || type == 0x66644154) {
                return false;
            }
            if (type == 0x49454e44) {
                return length == 0 && end == body.length;
            }
            offset = (int)end;
        }
        return false;
    }


    private static Optional<byte[]> decode(byte[] body, String format) {
        var readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) {
            return Optional.empty();
        }
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(body))) {
            reader.setInput(input, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width < 1 || height < 1 || width > MAX_INPUT_SIDE || height > MAX_INPUT_SIDE) {
                return Optional.empty();
            }
            boolean[] warned = {false};
            reader.addIIOReadWarningListener((source, warning) -> warned[0] = true);
            BufferedImage image = reader.read(0);
            return warned[0] || image == null ? Optional.empty() : encode(image);
        } catch (IOException | RuntimeException invalidImage) {
            return Optional.empty();
        } finally {
            reader.dispose();
        }
    }


    private static Optional<byte[]> encode(BufferedImage image) {
        double scale = Math.min(1.0, (double)MAX_OUTPUT_SIDE / Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, (int)Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int)Math.round(image.getHeight() * scale));
        var resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        var writers = ImageIO.getImageWritersByFormatName("PNG");
        if (!writers.hasNext()) {
            return Optional.empty();
        }
        var writer = writers.next();
        var bytes = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            writer.write(null, new IIOImage(resized, null, null), writer.getDefaultWriteParam());
        } catch (IOException unwritable) {
            return Optional.empty();
        } finally {
            writer.dispose();
        }
        return bytes.size() <= MAX_OUTPUT_BYTES ? Optional.of(bytes.toByteArray()) : Optional.empty();
    }


    private static boolean startsWith(byte[] body, byte[] signature) {
        return body.length >= signature.length && Arrays.equals(body, 0, signature.length, signature, 0, signature.length);
    }
}
