package com.bifos.assistant.chat.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문서 첨부의 형식 판정을 확인한다(docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」). */
class AttachmentDocumentsTest {

    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";


    @Test
    @DisplayName("확장자로 문서 형식을 정하고 사진과 모르는 확장자는 문서로 보지 않는다")
    void typeComesFromTheExtension() {
        assertThat(AttachmentDocuments.typeOf("이력서.PDF")).contains("application/pdf");
        assertThat(AttachmentDocuments.typeOf("경력.docx")).contains(DOCX);
        assertThat(AttachmentDocuments.typeOf("notes.md")).contains("text/markdown");
        assertThat(AttachmentDocuments.typeOf("memo.txt")).contains("text/plain");
        for (String name : List.of("photo.jpg", "setup.exe", "old.doc", "archive.zip", "README", "trailing.", "")) {
            assertThat(AttachmentDocuments.typeOf(name)).as(name).isEmpty();
        }
        assertThat(AttachmentDocuments.typeOf(null)).isEmpty();
        assertThat(AttachmentDocuments.label(DOCX)).isEqualTo("DOCX");
        assertThat(AttachmentDocuments.isDocument("image/png")).isFalse();
    }


    @Test
    @DisplayName("본문 머리가 형식과 맞는 PDF, DOCX, MD, TXT 는 받는다")
    void acceptsMatchingBodies() throws IOException {
        assertThatCode(() -> AttachmentDocuments.requireBody("application/pdf", "%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII)))
            .doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody(DOCX, docx())).doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody("text/markdown", "# 경력\n- 백엔드".getBytes(StandardCharsets.UTF_8)))
            .doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody("text/plain", new byte[0])).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("일반 ZIP 을 .docx 로, 머리가 틀린 PDF, NUL 이나 깨진 UTF-8 이 든 글을 거절한다")
    void rejectsMismatchedBodies() throws IOException {
        assertRejected(DOCX, zip(List.of("readme.txt", "data/a.bin")));
        assertRejected(DOCX, zip(List.of("[Content_Types].xml")));
        assertRejected(DOCX, "PK\u0003\u0004 but not a zip".getBytes(StandardCharsets.ISO_8859_1));
        assertRejected("application/pdf", "<html>%PDF-</html>".getBytes(StandardCharsets.UTF_8));
        assertRejected("text/plain", new byte[] {'a', 0, 'b'});
        assertRejected("text/markdown", new byte[] {(byte)0xC3, (byte)0x28});
    }


    @Test
    @DisplayName("중앙 디렉터리의 항목 수가 상한을 넘으면 압축을 풀지 않고 거절한다")
    void rejectsTooManyZipEntries() throws IOException {
        List<String> names = new ArrayList<>(List.of("[Content_Types].xml", "word/document.xml"));
        for (int i = 0; i < AttachmentDocuments.MAX_ZIP_ENTRIES; i++) {
            names.add("e/" + i);
        }
        assertRejected(DOCX, zip(names));
    }


    static byte[] docx() throws IOException {
        return zip(List.of("[Content_Types].xml", "_rels/.rels", "word/document.xml"));
    }


    static byte[] zip(List<String> names) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }


    private static void assertRejected(String type, byte[] body) {
        assertThatThrownBy(() -> AttachmentDocuments.requireBody(type, body))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
