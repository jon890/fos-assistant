import type { ReplyTarget } from "@/lib/reply";

export const ACCEPTED_TYPES = [
  "image/jpeg",
  "image/png",
  "image/gif",
  "image/webp",
];
/**
 * 대화에 올릴 수 있는 문서의 확장자다. 서버가 확장자로 형식을 정하고 본문 머리로 확인한다(docs/features/chat/attachment/spec.md,
 * docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」). 브라우저가 MD 와 CSV 의 형식을 일정하게 보내지 않아
 * 화면도 확장자로 고른다. 화면은 이 파일들을 「파일」 이라고 부른다.
 */
export const DOCUMENT_EXTENSIONS = [
  "pdf",
  "docx",
  "pptx",
  "xlsx",
  "md",
  "txt",
  "csv",
];
/** 고르기 안내와 거절 문구에 쓰는 받는 형식 목록이다. 예: 「PDF, DOCX, … CSV」 */
export const DOCUMENT_FORMATS_LABEL = DOCUMENT_EXTENSIONS.map((extension) =>
  extension.toUpperCase(),
).join(", ");
/** 「파일」 고르기 창이 보일 파일이다. 확장자와 형식을 함께 적어 휴대폰 고르기 창도 이 파일들을 보인다 */
export const DOCUMENT_ACCEPT = [
  ...DOCUMENT_EXTENSIONS.map((extension) => `.${extension}`),
  "application/pdf",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  "application/vnd.openxmlformats-officedocument.presentationml.presentation",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  "text/markdown",
  "text/plain",
  "text/csv",
].join(",");

/** 파일 이름의 확장자가 문서 확장자인가 */
export function isDocumentName(name: string): boolean {
  const dot = name.lastIndexOf(".");
  return (
    dot >= 0 && DOCUMENT_EXTENSIONS.includes(name.slice(dot + 1).toLowerCase())
  );
}

/** 문서 칩에 보일 짧은 형식 이름이다. 확장자를 대문자로 쓴다 */
export function documentLabel(name: string): string {
  const dot = name.lastIndexOf(".");
  return dot >= 0 ? name.slice(dot + 1).toUpperCase() : "파일";
}

/** 서버가 준 형식이 사진인가 */
export function isPhotoType(contentType: string): boolean {
  return contentType.startsWith("image/");
}

export const MAX_ATTACHMENTS = 30;
/** 비서가 처음부터 한꺼번에 보는 사진 수다. 서버의 `HermesAgentRuntime.MAX_IMAGES` 와 같다. 넘은 사진은 비서가 하나씩 연다. 안내는 Hermes 런타임을 기준으로 하고, 상한이 없는 ACP 런타임을 따로 나누지 않는다 */
export const DIRECT_PHOTOS = 10;

/**
 * 비서가 처음부터 볼 수 있는 수보다 사진이 많을 때의 안내다. 많지 않으면 null 이다. 답장으로 집은 비서의 그림은 비서가 따로 열 수 없어
 * 서버가 그 자리를 먼저 남기므로(`AttachmentImages.embed`) 그만큼 앞 장수가 준다.
 */
export function manyPhotosNotice(
  photoCount: number,
  reply?: Pick<ReplyTarget, "images">,
): string | null {
  const pictures =
    reply?.images.filter((it) => it.kind === "GENERATED" && !it.deleted)
      .length ?? 0;
  const direct = Math.max(0, DIRECT_PHOTOS - pictures);
  if (photoCount <= direct) return null;
  return direct === 0
    ? "사진을 하나씩 열어 봐요"
    : `앞 ${direct}장을 먼저 보고 나머지는 하나씩 열어 봐요`;
}

export const MAX_ATTACHMENT_BYTES = 20 * 1024 * 1024;
/** 미리보기의 긴 변 길이다. 열 장에 33MB 였던 실측이 있어 원본을 그대로 그리지 않는다 */
export const THUMBNAIL_MAX_SIDE = 192;

export type AttachmentItem = {
  key: string;
  file: File;
  previewUrl: string;
  status: "uploading" | "done" | "error";
  attachmentId: number | null;
  errorMessage: string | null;
  /** 이 첨부가 올라간 대화의 공개 식별자다. 지울 때 이 식별자로 서버 DELETE 를 부른다 */
  conversationId: string | null;
};

/** 서버에 보내기 전, 대화 안에서 업로드와 실패를 보여 주는 내 메시지다. */
export type OutgoingMessage = {
  text: string;
  items: AttachmentItem[];
  errorMessage: string | null;
  retry(key: string): void;
  omit(key: string): void;
  retrySend(): void;
  /** 보내기를 누른 순간 집어 둔 답장 대상이다. 그 뒤에 새로 집은 것은 다음 메시지로 간다(스펙 chat-reference) */
  reply?: ReplyTarget;
};

export async function buildThumbnail(file: File): Promise<string> {
  const bitmap = await createImageBitmap(file);
  const longSide = Math.max(bitmap.width, bitmap.height);
  const scale = Math.min(1, THUMBNAIL_MAX_SIDE / longSide);
  const width = Math.max(1, Math.round(bitmap.width * scale));
  const height = Math.max(1, Math.round(bitmap.height * scale));

  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const context = canvas.getContext("2d");
  if (!context) {
    bitmap.close();
    throw new Error("캔버스를 만들지 못했어요.");
  }
  context.drawImage(bitmap, 0, 0, width, height);
  bitmap.close();

  const blob = await new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(
      (result) =>
        result
          ? resolve(result)
          : reject(new Error("미리보기를 만들지 못했어요.")),
      "image/png",
    );
  });
  return URL.createObjectURL(blob);
}
