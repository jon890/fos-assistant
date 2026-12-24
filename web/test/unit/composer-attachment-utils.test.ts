import assert from "node:assert/strict";
import { test } from "node:test";
import {
  DOCUMENT_ACCEPT,
  DOCUMENT_FORMATS_LABEL,
  documentLabel,
  isDocumentName,
  manyPhotosNotice,
} from "../../src/components/chat/composer-attachment-utils.ts";

test("PPTX, XLSX, CSV 도 확장자로 파일 첨부에 든다", () => {
  for (const name of [
    "이력서.pdf",
    "경력.DOCX",
    "발표.pptx",
    "지출표.Xlsx",
    "notes.md",
    "memo.txt",
    "거래내역.csv",
  ]) {
    assert.equal(isDocumentName(name), true, name);
  }
  for (const name of ["문서.hwp", "old.xls", "old.ppt", "archive.zip", "csv"]) {
    assert.equal(isDocumentName(name), false, name);
  }
});

test("고르기 창과 거절 문구가 같은 형식 목록을 쓴다", () => {
  const accept = DOCUMENT_ACCEPT.split(",");
  for (const extension of [".pptx", ".xlsx", ".csv"]) {
    assert.ok(accept.includes(extension), extension);
  }
  assert.ok(accept.includes("text/csv"));
  assert.equal(DOCUMENT_FORMATS_LABEL, "PDF, DOCX, PPTX, XLSX, MD, TXT, CSV");
  assert.equal(documentLabel("지출표.xlsx"), "XLSX");
  assert.equal(documentLabel("README"), "파일");
});

test("먼저 보는 사진 수는 답장으로 집은 비서의 그림만큼 줄고, 집은 사진과 지워진 그림은 세지 않는다", () => {
  const image = (kind: "GENERATED" | "ATTACHMENT", deleted = false) => ({
    kind,
    path: null,
    attachmentId: null,
    deleted,
  });
  assert.equal(manyPhotosNotice(10), null);
  assert.equal(
    manyPhotosNotice(11),
    "앞 10장을 먼저 보고 나머지는 하나씩 열어 봐요",
  );
  const onePicture = { images: [image("GENERATED")] };
  assert.equal(manyPhotosNotice(9, onePicture), null);
  assert.equal(
    manyPhotosNotice(10, onePicture),
    "앞 9장을 먼저 보고 나머지는 하나씩 열어 봐요",
  );
  assert.equal(
    manyPhotosNotice(10, {
      images: [image("ATTACHMENT"), image("GENERATED", true)],
    }),
    null,
  );
  const tenPictures = { images: Array(10).fill(image("GENERATED")) };
  assert.equal(manyPhotosNotice(0, tenPictures), null);
  assert.equal(manyPhotosNotice(1, tenPictures), "사진을 하나씩 열어 봐요");
});
