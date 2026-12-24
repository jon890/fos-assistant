package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.application.dto.InspectedImage;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 원본 해상도를 유지하고 표시 좌표 영역만 먼저 디코딩한다. 사본 처리와 독립된 한 장의 decode 자리를 쓴다. */
@Component
@RequiredArgsConstructor
public class AttachmentInspection {
    /**
     * 돌려주는 이미지 한 장의 바이트 상한이다. 구독으로 부르는 Claude 는 base64 가 5MB 를 넘는 이미지가 한 장만 있어도 요청 전체를
     * 거절한다(hermes/docs/contract/runs-api.md). plugin 의 {@code image_conversion.py} 도 같은 값을 쓴다.
     */
    public static final int MAX_OUTPUT_BYTES = 3_000_000;
    private static final int MAX_SOURCE_BYTES = 20 * 1024 * 1024;
    private static final long MAX_RESULT_PIXELS = 16_000_000;
    /** 결과가 상한을 넘을 때 차례로 써 보는 JPEG 품질이다. 화소는 줄이지 않는다. 화소를 줄이면 작은 글자가 먼저 뭉개진다. */
    private static final float[] JPEG_QUALITIES = {0.92f, 0.85f, 0.75f, 0.6f};
    private final AttachmentStore store;
    private final Semaphore decoding = new Semaphore(1, true);


    /** 매 turn에 복원할 표시 크기다. 크기와 방향만 읽고 영상은 디코딩하지 않는다. */
    public String displaySize(ChatAttachment attachment) {
        if (!attachment.isVisible()) {
            return "보관 종료";
        }
        try (InputStream in = store.open(attachment)) {
            byte[] header = in.readNBytes(256 * 1024);
            int orientation = AgentImageResizer.isPng(header)
                ? AgentImageResizer.pngOrientation(
                    new SequenceInputStream(new ByteArrayInputStream(header), in), MAX_SOURCE_BYTES)
                : AgentImageResizer.orientation(header);
            return AgentImageResizer.dimensions(header)
                .map(size -> orientation >= 5 ? size.height + "x" + size.width : size.width + "x" + size.height)
                .orElse("확인 불가");
        } catch (IOException | RuntimeException ex) {
            return "확인 불가";
        }
    }


    /** 디코딩 없이 원본을 읽고 크기와 MIME magic을 확인한다. 권한과 상태 재검증은 서비스가 맡는다. */
    InspectedImage readRaw(ChatAttachment attachment) {
        int limit = 20 * 1024 * 1024;
        try (InputStream in = store.open(attachment)) {
            byte[] raw = in.readNBytes(limit + 1);
            boolean magic = switch (attachment.contentType()) {
                case "image/gif" ->
                    raw.length >= 6 && new String(raw, 0, 6, StandardCharsets.US_ASCII).matches("GIF8[79]a");
                case "image/webp" ->
                    raw.length >= 12
                        && raw[0] == 'R'
                        && raw[1] == 'I'
                        && raw[2] == 'F'
                        && raw[3] == 'F'
                        && raw[8] == 'W'
                        && raw[9] == 'E'
                        && raw[10] == 'B'
                        && raw[11] == 'P';
                case "image/jpeg" -> raw.length >= 2 && raw[0] == (byte)0xff && raw[1] == (byte)0xd8;
                case "image/png" ->
                    raw.length >= 8
                        && Arrays.equals(
                            Arrays.copyOf(raw, 8), new byte[] {(byte)0x89, 'P', 'N', 'G', 13, 10, 26, 10});
                default -> false;
            };
            if (raw.length == 0 || raw.length > limit || raw.length != attachment.byteSize() || !magic) {
                throw new ApiException(ErrorCode.ATTACHMENT_INSPECTION_FAILED, "invalid original image");
            }
            return new InspectedImage(attachment.contentType(), raw);
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.ATTACHMENT_INSPECTION_FAILED, "could not read original image", ex);
        }
    }


    public InspectedImage read(ChatAttachment attachment, List<Integer> region) {
        return read(attachment, region, () -> true);
    }


    public InspectedImage read(ChatAttachment attachment, List<Integer> region, BooleanSupplier active) {
        if (!List.of("image/jpeg", "image/png").contains(attachment.contentType())) {
            throw invalid("original format is unsupported");
        }
        acquire(active);
        try (InputStream in = store.open(attachment)) {
            byte[] original = in.readNBytes(MAX_SOURCE_BYTES + 1);
            if (original.length > MAX_SOURCE_BYTES) {
                throw invalid("original exceeds safe byte limit");
            }
            return inspect(original, attachment.contentType(), region);
        } catch (IOException ex) {
            throw invalid("could not read original image");
        } finally {
            decoding.release();
        }
    }


    private void acquire(BooleanSupplier active) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        try {
            while (System.nanoTime() < deadline) {
                if (!active.getAsBoolean()) {
                    throw new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "execution is no longer active");
                }
                if (decoding.tryAcquire(500, TimeUnit.MILLISECONDS)) {
                    try {
                        if (!active.getAsBoolean()) {
                            throw new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "execution is no longer active");
                        }
                        return;
                    } catch (RuntimeException ex) {
                        decoding.release();
                        throw ex;
                    }
                }
            }
            throw invalid("original decoding wait timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw invalid("original decoding was interrupted");
        }
    }


    static InspectedImage inspect(byte[] original, String mime, List<Integer> region) throws IOException {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(original))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalid("original image is corrupt");
            }
            ImageReader reader = readers.next();
            try {
                if (!("JPEG".equalsIgnoreCase(reader.getFormatName()) && "image/jpeg".equals(mime))
                    && !("PNG".equalsIgnoreCase(reader.getFormatName()) && "image/png".equals(mime))) {
                    throw invalid("original image format does not match its stored type");
                }
                boolean[] warning = {false};
                reader.addIIOReadWarningListener((source, message) -> warning[0] = true);
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (!AgentImageResizer.withinPixelLimit(width, height, AgentImageResizer.MAX_PIXELS)) {
                    throw invalid("original exceeds safe pixel limit");
                }
                int orientation = AgentImageResizer.orientation(original);
                Rectangle source = sourceRegion(width, height, orientation, region);
                if (!AgentImageResizer.withinPixelLimit(source.width, source.height, MAX_RESULT_PIXELS)) {
                    throw limit();
                }
                ImageReadParam parameters = reader.getDefaultReadParam();
                parameters.setSourceRegion(source);
                BufferedImage decoded = reader.read(0, parameters);
                if (decoded == null || warning[0]) {
                    throw invalid("original image is corrupt");
                }
                boolean upright = region == null && orientation == 1;
                if (upright && original.length <= MAX_OUTPUT_BYTES) {
                    return new InspectedImage(mime, original);
                }
                BufferedImage display = AgentImageResizer.draw(decoded, orientation, Integer.MAX_VALUE);
                Optional<byte[]> png = upright ? Optional.empty() : png(display);
                return png.isPresent() ? new InspectedImage("image/png", png.get()) : new InspectedImage("image/jpeg", jpeg(display));
            } catch (IOException ex) {
                throw invalid("original image is corrupt or region cannot be encoded");
            } finally {
                reader.dispose();
            }
        }
    }


    /** 화소를 그대로 담은 PNG 다. 결과 한도를 넘으면 다 만들지 않고 빈 값을 돌려준다. */
    private static Optional<byte[]> png(BufferedImage display) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean[] exceeded = {false};
        try (var encoded = new MemoryCacheImageOutputStream(output) {
            @Override
            public void write(int value) throws IOException {
                requireRoom(1);
                super.write(value);
            }


            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                requireRoom(length);
                super.write(bytes, offset, length);
            }


            private void requireRoom(int length) throws IOException {
                if (getStreamPosition() + length > MAX_OUTPUT_BYTES) {
                    exceeded[0] = true;
                    throw new IOException("png exceeds result limit");
                }
            }
        }) {
            var writer = ImageIO.getImageWritersByFormatName("png").next();
            try {
                writer.setOutput(encoded);
                writer.write(new IIOImage(display, null, null));
                encoded.flush();
            } finally {
                writer.dispose();
            }
        } catch (IOException ex) {
            if (exceeded[0]) {
                return Optional.empty();
            }
            throw ex;
        }
        return Optional.of(output.toByteArray());
    }


    /** 화소 수를 그대로 두고 결과 한도에 드는 첫 품질의 JPEG 다. 가장 낮은 품질도 넘으면 더 작은 영역을 고르게 한다. */
    private static byte[] jpeg(BufferedImage display) throws IOException {
        for (float quality : JPEG_QUALITIES) {
            byte[] encoded = AgentImageResizer.encode(display, quality);
            if (encoded.length <= MAX_OUTPUT_BYTES) {
                return encoded;
            }
        }
        throw limit();
    }


    private static Rectangle sourceRegion(int width, int height, int orientation, List<Integer> region) {
        Dimension display = orientation >= 5 ? new Dimension(height, width) : new Dimension(width, height);
        if (region == null) {
            return new Rectangle(0, 0, width, height);
        }
        if (region.size() != 4
            || region.stream().anyMatch(n -> n == null || n < 0)
            || region.get(2) <= region.get(0)
            || region.get(3) <= region.get(1)
            || region.get(2) > display.width
            || region.get(3) > display.height) {
            throw invalid("region is outside original display coordinates");
        }
        try {
            var inverse = AgentImageResizer.orientationTransform(orientation, width, height)
                .createInverse();
            Point2D first = inverse.transform(new Point2D.Double(region.get(0), region.get(1)), null);
            Point2D last = inverse.transform(new Point2D.Double(region.get(2), region.get(3)), null);
            return new Rectangle(
                (int)Math.min(first.getX(), last.getX()),
                (int)Math.min(first.getY(), last.getY()),
                (int)Math.abs(first.getX() - last.getX()),
                (int)Math.abs(first.getY() - last.getY()));
        } catch (NoninvertibleTransformException ex) {
            throw invalid("invalid image orientation");
        }
    }


    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.ATTACHMENT_INSPECTION_FAILED, message);
    }


    private static ApiException limit() {
        return new ApiException(
            ErrorCode.ATTACHMENT_INSPECTION_LIMIT, "select a smaller region in original display coordinates");
    }
}
