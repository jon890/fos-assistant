import { headers } from "./message.ts";
import type { PartResource } from "./resources.ts";

export type AttachmentFormat =
  | "pdf"
  | "html"
  | "calendar"
  | "text"
  | "docx"
  | "xlsx";

/** 첨부를 읽지 못한 까닭이다. 모델에게 `reason` 으로 가고, 사람에게 할 말은 `UNREADABLE_MESSAGES` 가 갖는다. */
export type UnreadableReason =
  | "executable"
  | "image"
  | "unsupported_type"
  | "too_large"
  | "password_required"
  | "no_text"
  | "damaged"
  | "too_complex";

export const UNREADABLE_MESSAGES: Record<UnreadableReason, string> = {
  executable: "실행할 수 있는 파일이라 열지 않았습니다.",
  image: "사진 첨부는 볼 수 없습니다. 글자가 든 파일만 읽습니다.",
  unsupported_type:
    "읽을 수 있는 형식이 아닙니다. PDF, 텍스트, CSV, HTML, ICS, DOCX, XLSX 만 읽습니다.",
  too_large: "첨부가 읽을 수 있는 크기(7MB)를 넘습니다.",
  password_required:
    "암호가 걸린 파일입니다. 암호가 있어야 열리고, 이 도구는 암호를 받지 않습니다.",
  no_text:
    "파일에서 글자를 찾지 못했습니다. 스캔한 사진이거나 글자로 바꿀 수 없는 글꼴을 쓴 파일입니다.",
  damaged: "파일이 깨졌거나 형식이 이름과 달라 읽지 못했습니다.",
  too_complex: "파일을 푸는 데 드는 시간이나 메모리가 상한을 넘어 멈췄습니다.",
};

const EXECUTABLE_EXTENSIONS = new Set(
  "exe dll sys msi msp com scr pif cpl bat cmd ps1 psm1 vbs vbe js jse mjs wsf wsh hta lnk reg jar apk aab ipa app dmg pkg deb rpm run sh bash command elf bin".split(
    " ",
  ),
);
const EXECUTABLE_MIMES =
  /^application\/(?:x-msdownload|x-msdos-program|x-ms-installer|x-msi|x-dosexec|x-executable|x-sharedlib|x-mach-binary|x-sh|x-bat|java-archive|vnd\.android\.package-archive|vnd\.microsoft\.portable-executable|javascript|x-javascript)$|^text\/javascript$/;
const IMAGE_EXTENSIONS =
  /^(?:jpe?g|png|gif|webp|bmp|tiff?|heic|heif|avif|svg|ico)$/;

const FORMAT_BY_EXTENSION: Record<string, AttachmentFormat> = {
  pdf: "pdf",
  html: "html",
  htm: "html",
  ics: "calendar",
  txt: "text",
  text: "text",
  csv: "text",
  tsv: "text",
  md: "text",
  log: "text",
  json: "text",
  xml: "text",
  docx: "docx",
  xlsx: "xlsx",
};
const FORMAT_BY_MIME: Record<string, AttachmentFormat> = {
  "application/pdf": "pdf",
  "application/x-pdf": "pdf",
  "text/html": "html",
  "application/xhtml+xml": "html",
  "text/calendar": "calendar",
  "application/ics": "calendar",
  "application/csv": "text",
  "application/json": "text",
  "application/xml": "text",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document":
    "docx",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": "xlsx",
};

/** 내용을 받기 전에 이름과 종류로 읽을 형식을 고른다. 실행 파일은 종류를 무엇이라고 적었든 이름으로 먼저 거른다. */
export function chooseFormat(
  part: PartResource,
): { format: AttachmentFormat } | { reason: UnreadableReason } {
  // Windows 는 이름 끝의 점과 빈칸을 버리므로 `a.exe.` 도 실행 파일이다.
  const name = String(part.filename)
    .replace(/[.\s]+$/, "")
    .toLowerCase();
  const extension = /\.([a-z0-9]+)$/.exec(name)?.[1] ?? "";
  const mime =
    typeof part.mimeType === "string" ? part.mimeType.toLowerCase() : "";
  if (EXECUTABLE_EXTENSIONS.has(extension) || EXECUTABLE_MIMES.test(mime))
    return { reason: "executable" };
  const byExtension = Object.hasOwn(FORMAT_BY_EXTENSION, extension)
    ? FORMAT_BY_EXTENSION[extension]
    : undefined;
  if (byExtension) return { format: byExtension };
  if (IMAGE_EXTENSIONS.test(extension) || mime.startsWith("image/"))
    return { reason: "image" };
  const byMime = Object.hasOwn(FORMAT_BY_MIME, mime)
    ? FORMAT_BY_MIME[mime]
    : undefined;
  if (byMime) return { format: byMime };
  return mime.startsWith("text/")
    ? { format: "text" }
    : { reason: "unsupported_type" };
}

/** 메일이 그 조각에 적은 글자 집합이다. 없으면 빈 글이다. */
export function declaredCharset(part: PartResource) {
  return (
    /charset\s*=\s*["']?([^;\s"']+)/i.exec(
      headers(part)["content-type"] ?? "",
    )?.[1] ?? ""
  );
}
