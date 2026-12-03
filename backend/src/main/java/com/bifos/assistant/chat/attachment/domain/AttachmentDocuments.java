package com.bifos.assistant.chat.attachment.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 대화에 올린 문서의 형식을 정하고 본문 머리로 확인한다(docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
 *
 * <p>형식은 올린 이름의 확장자로 정한다. 브라우저가 MD 와 CSV 를 {@code text/plain} 이나 빈 형식으로 보내기 때문이다. 확장자만
 * 믿으면 다른 파일이 들어오므로 본문 머리를 함께 본다. DOCX, PPTX, XLSX 는 ZIP 중앙 디렉터리의 항목 이름만 읽고 압축은 풀지 않는다(설계
 * DECISION14, docs/features/chat/attachment/spec.md).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AttachmentDocuments {

    /** 확장자마다 저장하는 형식이다. */
    private static final Map<String, String> TYPES = Map.of(
        "pdf", "application/pdf",
        "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "md", "text/markdown",
        "txt", "text/plain",
        "csv", "text/csv");

    /**
     * Office 형식마다 ZIP 중앙 디렉터리에 있어야 하는 항목 이름이다. 일반 ZIP 이나 다른 Office 형식의 확장자만 바꾼 파일을 거절한다.
     */
    private static final Map<String, Set<String>> ZIP_REQUIRED = Map.of(
        TYPES.get("docx"), Set.of("[Content_Types].xml", "word/document.xml"),
        TYPES.get("pptx"), Set.of("[Content_Types].xml", "ppt/presentation.xml"),
        TYPES.get("xlsx"), Set.of("[Content_Types].xml", "xl/workbook.xml"));

    /** 중앙 디렉터리에서 읽는 항목 수의 상한이다. 보통 DOCX 는 수십 개이고 슬라이드나 시트가 많은 파일도 수백 개다. */
    static final int MAX_ZIP_ENTRIES = 4096;

    /** 엑셀의 기본 「CSV」 저장이 쓰는 한국어 Windows 문자셋이다. */
    private static final Charset CP949 = Charset.forName("x-windows-949");

    private static final int EOCD_SIGNATURE = 0x06054b50;
    private static final int CENTRAL_SIGNATURE = 0x02014b50;
    private static final int EOCD_MIN = 22;
    private static final int EOCD_SEARCH = EOCD_MIN + 0xFFFF;
    private static final int CENTRAL_HEADER = 46;


    /** 올린 이름이 문서 확장자면 저장할 형식을, 아니면 빈 값을 돌려준다. */
    public static Optional<String> typeOf(String originalName) {
        if (originalName == null) {
            return Optional.empty();
        }
        int dot = originalName.lastIndexOf('.');
        if (dot < 0 || dot == originalName.length() - 1) {
            return Optional.empty();
        }
        return Optional.ofNullable(TYPES.get(originalName.substring(dot + 1).strip().toLowerCase(Locale.ROOT)));
    }


    /** 저장한 형식이 문서인가. */
    public static boolean isDocument(String contentType) {
        return contentType != null && TYPES.containsValue(contentType);
    }


    /** 화면과 실행 입력에 보일 짧은 형식 이름이다. */
    public static String label(String contentType) {
        return TYPES.entrySet().stream()
            .filter(entry -> entry.getValue().equals(contentType))
            .map(entry -> entry.getKey().toUpperCase(Locale.ROOT))
            .findFirst()
            .orElse("문서");
    }


    /**
     * 본문이 그 형식인지 보고 저장할 본문을 돌려준다. 아니면 {@code VALIDATION_FAILED} 다.
     *
     * <p>CSV 만 UTF-8 이 아니면 CP949 로 읽어 UTF-8 로 바꾼다. 엑셀이 기본 「CSV」 저장에 CP949 를 쓰기 때문이다(docs/features/chat/attachment/spec.md
     * 의 DECISION3). 둘 다 아니면 거절한다. 나머지 형식은 받은 본문을 그대로 돌려준다.
     */
    public static byte[] acceptBody(String contentType, byte[] body) {
        if ("text/csv".equals(contentType) && withoutNul(body) && decode(body, StandardCharsets.UTF_8).isEmpty()) {
            return decode(body, CP949)
                .map(text -> text.getBytes(StandardCharsets.UTF_8))
                .orElseThrow(AttachmentDocuments::mismatch);
        }
        boolean valid = switch (contentType) {
            case "application/pdf" -> startsWith(body, "%PDF-".getBytes(StandardCharsets.US_ASCII));
            case "text/markdown", "text/plain", "text/csv" -> withoutNul(body) && decode(body, StandardCharsets.UTF_8).isPresent();
            default -> ZIP_REQUIRED.containsKey(contentType) && officeZip(body, ZIP_REQUIRED.get(contentType));
        };
        if (!valid) {
            throw mismatch();
        }
        return body;
    }


    private static ApiException mismatch() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "the document does not match its file extension");
    }


    private static boolean startsWith(byte[] body, byte[] head) {
        if (body.length < head.length) {
            return false;
        }
        for (int i = 0; i < head.length; i++) {
            if (body[i] != head[i]) {
                return false;
            }
        }
        return true;
    }


    private static boolean withoutNul(byte[] body) {
        for (byte value : body) {
            if (value == 0) {
                return false;
            }
        }
        return true;
    }


    /** 그 문자셋으로 빠짐없이 읽히면 글을, 깨진 바이트가 있으면 빈 값을 돌려준다. */
    private static Optional<String> decode(byte[] body, Charset charset) {
        try {
            return Optional.of(charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString());
        } catch (CharacterCodingException ex) {
            return Optional.empty();
        }
    }


    /** ZIP 머리와 중앙 디렉터리의 필수 항목 이름을 본다. 항목 본문은 읽지 않는다. */
    private static boolean officeZip(byte[] body, Set<String> required) {
        if (!startsWith(body, new byte[] {'P', 'K', 3, 4})) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        int end = endOfCentralDirectory(buffer);
        if (end < 0) {
            return false;
        }
        int entries = Short.toUnsignedInt(buffer.getShort(end + 10));
        long size = Integer.toUnsignedLong(buffer.getInt(end + 12));
        long offset = Integer.toUnsignedLong(buffer.getInt(end + 16));
        if (entries > MAX_ZIP_ENTRIES || offset + size > end) {
            return false;
        }
        Set<String> found = new HashSet<>();
        int position = (int)offset;
        for (int i = 0; i < entries; i++) {
            if (position + CENTRAL_HEADER > end || buffer.getInt(position) != CENTRAL_SIGNATURE) {
                return false;
            }
            int nameLength = Short.toUnsignedInt(buffer.getShort(position + 28));
            int extraLength = Short.toUnsignedInt(buffer.getShort(position + 30));
            int commentLength = Short.toUnsignedInt(buffer.getShort(position + 32));
            if (position + CENTRAL_HEADER + nameLength > end) {
                return false;
            }
            String name = new String(body, position + CENTRAL_HEADER, nameLength, StandardCharsets.UTF_8);
            if (required.contains(name)) {
                found.add(name);
            }
            position += CENTRAL_HEADER + nameLength + extraLength + commentLength;
        }
        return found.size() == required.size();
    }


    /** 끝 레코드의 자리다. 주석이 붙을 수 있어 뒤에서부터 찾는다. 없으면 -1 이다. */
    private static int endOfCentralDirectory(ByteBuffer buffer) {
        int limit = buffer.capacity();
        int lowest = Math.max(0, limit - EOCD_SEARCH);
        for (int position = limit - EOCD_MIN; position >= lowest; position--) {
            if (buffer.getInt(position) == EOCD_SIGNATURE) {
                return position;
            }
        }
        return -1;
    }
}
