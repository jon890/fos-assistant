package com.bifos.assistant.chat.attachment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문서 첨부의 형식 판정을 확인한다(docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」, docs/features/chat/attachment/spec.md). */
class AttachmentDocumentsTest {

    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";


    @Test
    @DisplayName("확장자로 문서 형식을 정하고 사진과 모르는 확장자는 문서로 보지 않는다")
    void typeComesFromTheExtension() {
        assertThat(AttachmentDocuments.typeOf("이력서.PDF")).contains("application/pdf");
        assertThat(AttachmentDocuments.typeOf("경력.docx")).contains(DOCX);
        assertThat(AttachmentDocuments.typeOf("notes.md")).contains("text/markdown");
        assertThat(AttachmentDocuments.typeOf("memo.txt")).contains("text/plain");
        assertThat(AttachmentDocuments.typeOf("발표.PPTX")).contains(PPTX);
        assertThat(AttachmentDocuments.typeOf("가계부.xlsx")).contains(XLSX);
        assertThat(AttachmentDocuments.typeOf("거래내역.csv")).contains("text/csv");
        for (String name : List.of("photo.jpg", "setup.exe", "old.doc", "old.ppt", "old.xls", "문서.hwp", "archive.zip", "README", "trailing.", "")) {
            assertThat(AttachmentDocuments.typeOf(name)).as(name).isEmpty();
        }
        assertThat(AttachmentDocuments.typeOf(null)).isEmpty();
        assertThat(AttachmentDocuments.label(DOCX)).isEqualTo("DOCX");
        assertThat(AttachmentDocuments.label(PPTX)).isEqualTo("PPTX");
        assertThat(AttachmentDocuments.label(XLSX)).isEqualTo("XLSX");
        assertThat(AttachmentDocuments.label("text/csv")).isEqualTo("CSV");
        assertThat(AttachmentDocuments.isDocument("text/csv")).isTrue();
        assertThat(AttachmentDocuments.isDocument("image/png")).isFalse();
    }


    @Test
    @DisplayName("본문 머리가 형식과 맞는 PDF, DOCX, PPTX, XLSX, MD, TXT, CSV 는 받는다")
    void acceptsMatchingBodies() throws IOException {
        assertThatCode(() -> AttachmentDocuments.requireBody("application/pdf", "%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII)))
            .doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody(DOCX, docx())).doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody(PPTX, pptx())).doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody(XLSX, xlsx())).doesNotThrowAnyException();
        // 엑셀의 「CSV UTF-8」 저장은 BOM 을 앞에 둔다. BOM 도 UTF-8 이라 받는다
        assertThatCode(() -> AttachmentDocuments.requireBody("text/csv", "\uFEFF날짜,금액\n2026-12-01,1200\n".getBytes(StandardCharsets.UTF_8)))
            .doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody("text/markdown", "# 경력\n- 백엔드".getBytes(StandardCharsets.UTF_8)))
            .doesNotThrowAnyException();
        assertThatCode(() -> AttachmentDocuments.requireBody("text/plain", new byte[0])).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("일반 ZIP 이나 다른 Office 파일을 확장자만 바꾼 것, 머리가 틀린 PDF, NUL 이나 깨진 UTF-8 이 든 글을 거절한다")
    void rejectsMismatchedBodies() throws IOException {
        assertRejected(DOCX, zip(List.of("readme.txt", "data/a.bin")));
        assertRejected(DOCX, zip(List.of("[Content_Types].xml")));
        assertRejected(DOCX, "PK\u0003\u0004 but not a zip".getBytes(StandardCharsets.ISO_8859_1));
        assertRejected(PPTX, zip(List.of("readme.txt")));
        assertRejected(XLSX, zip(List.of("[Content_Types].xml")));
        // 확장자만 바꾼 다른 Office 파일은 그 형식의 필수 항목이 없다
        assertRejected(PPTX, docx());
        assertRejected(XLSX, pptx());
        assertRejected(DOCX, xlsx());
        assertRejected("text/csv", new byte[] {'a', ',', 0});
        // 엑셀의 기본 「CSV」 저장이 쓰는 CP949 는 UTF-8 이 아니라 TXT 와 같이 거절한다(스펙 DECISION3)
        assertRejected("text/csv", "날짜,금액".getBytes(Charset.forName("MS949")));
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


    static byte[] pptx() throws IOException {
        return zip(List.of("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml", "ppt/slides/slide1.xml"));
    }


    static byte[] xlsx() throws IOException {
        return zip(List.of("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/worksheets/sheet1.xml"));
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
