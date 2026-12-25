import { unzipSync } from "fflate";
import { OFFICE_XML_MAX_BYTES } from "./constants.ts";
import { decodeHtmlEntities } from "./html.ts";
import { Unreadable } from "./attachment-extract.ts";

/** 암호를 건 DOCX 와 XLSX 는 ZIP 이 아니라 이 머리로 시작하는 OLE 파일이고 `EncryptedPackage` 를 담는다. */
const OLE_MAGIC = Buffer.from([0xd0, 0xcf, 0x11, 0xe0]);
const ENCRYPTED_PACKAGE = Buffer.from("EncryptedPackage", "utf16le");

/** 필요한 XML 만 푼다. 적힌 크기로 자리를 잡으므로 크기를 속인 파일도 그보다 더 풀리지 않는다. */
function unzipXml(bytes: Uint8Array, wanted: RegExp) {
  if (OLE_MAGIC.equals(bytes.subarray(0, 4)))
    throw new Unreadable(
      Buffer.from(bytes).includes(ENCRYPTED_PACKAGE)
        ? "password_required"
        : "damaged",
    );
  let total = 0;
  const files = unzipSync(bytes, {
    filter: (file) => {
      if (!wanted.test(file.name)) return false;
      total += file.originalSize;
      if (total > OFFICE_XML_MAX_BYTES) throw new Unreadable("too_complex");
      return true;
    },
  });
  return (name: string) =>
    Object.hasOwn(files, name)
      ? new TextDecoder().decode(files[name])
      : undefined;
}

const attribute = (tag: string, name: string) =>
  new RegExp(`\\s${name}\\s*=\\s*"([^"]*)"`).exec(tag)?.[1];

/** 태그 `name` 안의 글을 잇는다. 이름 앞의 namespace 머리글은 보지 않는다. */
const textIn = (xml: string) =>
  Array.from(
    xml.matchAll(/<(?:\w+:)?t(?:\s[^>]*)?>([^<]*)<\/(?:\w+:)?t>/g),
    (match) => decodeHtmlEntities(match[1]!),
  ).join("");

/** 문단은 줄로, 표는 줄마다 칸을 탭으로 이어 낸다. 지운 글(`w:delText`)은 넣지 않는다. */
function docxText(bytes: Uint8Array) {
  const xml = unzipXml(bytes, /^word\/document\.xml$/)("word/document.xml");
  if (xml === undefined) throw new Unreadable("damaged");
  let text = "";
  for (const match of xml.matchAll(
    /<w:t(?:\s[^>]*)?>([^<]*)<\/w:t>|<w:(tab|br|cr)(?:\s[^>]*)?\/>|<\/w:(p|tc|tr)>/g,
  )) {
    const [tag, value, gap, end] = match;
    if (value !== undefined) text += decodeHtmlEntities(value);
    // 문단 설정의 탭 자리(`<w:tab w:val=.../>`)는 글이 아니다.
    else if (gap === "tab") text += /\s\w+:/.test(tag) ? "" : "\t";
    else if (gap || end === "p") text += "\n";
    else if (end === "tc") text = `${text.replace(/\n+$/, "")}\t`;
    else text = `${text.replace(/\t$/, "")}\n`;
  }
  return text;
}

const DAY_MS = 86_400_000;
/** 값이 없는 칸을 채우는 상한이다. 먼 열 하나로 결과가 부풀지 않게 한다. */
const GAP_COLUMNS_MAX = 50;

/** 칸 서식마다 날짜인지다. 엑셀은 날짜를 1899-12-30 부터 센 수로 저장하고 서식으로만 가른다. */
function dateStyles(xml: string) {
  const custom = new Map<string, boolean>();
  for (const [tag] of xml.matchAll(/<numFmt\s[^>]*>/g)) {
    const code = decodeHtmlEntities(attribute(tag, "formatCode") ?? "")
      .replace(/"[^"]*"|\\.|\[[^\]]*\]/g, "")
      .toLowerCase();
    custom.set(attribute(tag, "numFmtId") ?? "", /[ymdhs]/.test(code));
  }
  const cells = /<cellXfs[\s\S]*?<\/cellXfs>/.exec(xml)?.[0] ?? "";
  return Array.from(cells.matchAll(/<xf\s[^>]*>/g), ([tag]) => {
    const id = attribute(tag, "numFmtId") ?? "0";
    const number = Number(id);
    return (
      custom.get(id) ??
      ((number >= 14 && number <= 22) ||
        (number >= 27 && number <= 36) ||
        (number >= 45 && number <= 47) ||
        (number >= 50 && number <= 58))
    );
  });
}

function dateText(serial: number, date1904: boolean) {
  const time = Math.round(
    (serial + (date1904 ? 1462 : 0)) * DAY_MS + Date.UTC(1899, 11, 30),
  );
  const iso = new Date(time).toISOString();
  if (serial < 1) return iso.slice(11, 19);
  return iso.endsWith("T00:00:00.000Z")
    ? iso.slice(0, 10)
    : iso.slice(0, 19).replace("T", " ");
}

function columnOf(reference: string | undefined) {
  const letters = /^[A-Z]{1,3}/.exec(reference ?? "")?.[0];
  if (!letters) return undefined;
  return Array.from(letters).reduce(
    (sum, letter) => sum * 26 + letter.charCodeAt(0) - 64,
    0,
  );
}

/** 시트마다 이름을 앞에 두고 줄의 칸을 탭으로 이어 낸다. 수식은 저장된 계산 결과를 쓴다. */
function xlsxText(bytes: Uint8Array) {
  const file = unzipXml(
    bytes,
    /^xl\/(?:workbook\.xml|_rels\/workbook\.xml\.rels|sharedStrings\.xml|styles\.xml|worksheets\/[^/]+\.xml)$/,
  );
  const workbook = file("xl/workbook.xml");
  if (workbook === undefined) throw new Unreadable("damaged");
  const targets = new Map(
    Array.from(
      (file("xl/_rels/workbook.xml.rels") ?? "").matchAll(
        /<Relationship\s[^>]*>/g,
      ),
      ([tag]) =>
        [
          attribute(tag, "Id"),
          (attribute(tag, "Target") ?? "").replace(/^\/?(?:xl\/)?/, "xl/"),
        ] as const,
    ),
  );
  const shared = Array.from(
    (file("xl/sharedStrings.xml") ?? "").matchAll(
      /<si(?:\s[^>]*)?>([\s\S]*?)<\/si>/g,
    ),
    // 일본어 읽는 소리(`rPh`)는 칸의 글이 아니다.
    (match) => textIn(match[1]!.replace(/<rPh[\s\S]*?<\/rPh>/g, "")),
  );
  const dates = dateStyles(file("xl/styles.xml") ?? "");
  const date1904 = /<workbookPr\s[^>]*date1904="(?:1|true)"/.test(workbook);

  const cellText = (tag: string, inner: string) => {
    const type = attribute(tag, "t");
    if (type === "inlineStr") return textIn(inner);
    const raw = decodeHtmlEntities(
      /<v(?:\s[^>]*)?>([^<]*)<\/v>/.exec(inner)?.[1] ?? "",
    );
    if (type === "s") return shared[Number(raw)] ?? "";
    if (type === "b") return raw === "1" ? "TRUE" : "FALSE";
    const value = Number(raw);
    if (
      raw &&
      (type === undefined || type === "n") &&
      dates[Number(attribute(tag, "s") ?? -1)] &&
      value >= 0 &&
      value < 2_958_466
    )
      return dateText(value, date1904);
    return raw;
  };

  const sheets: string[] = [];
  for (const [tag] of workbook.matchAll(/<sheet\s[^>]*>/g)) {
    const xml = file(targets.get(attribute(tag, "r:id")) ?? "");
    if (xml === undefined) continue;
    const rows: string[] = [];
    for (const [, row] of xml.matchAll(/<row(?:\s[^>]*)?>([\s\S]*?)<\/row>/g)) {
      const cells: string[] = [];
      let column = 0;
      for (const [, cell, inner] of row!.matchAll(
        /(<c(?:\s[^>]*?)?)(?:\/>|>([\s\S]*?)<\/c>)/g,
      )) {
        const at = columnOf(attribute(cell!, "r")) ?? column + 1;
        const value = inner
          ? cellText(cell!, inner).replace(/\s+/g, " ").trim()
          : "";
        if (!value) continue;
        const gap = Math.min(Math.max(at - column - 1, 0), GAP_COLUMNS_MAX);
        for (let index = 0; index < gap; index += 1) cells.push("");
        cells.push(value);
        column = at;
      }
      if (cells.length) rows.push(cells.join("\t"));
    }
    if (rows.length)
      sheets.push(
        `[시트: ${decodeHtmlEntities(attribute(tag, "name") ?? "")}]\n${rows.join("\n")}`,
      );
  }
  return sheets.join("\n\n");
}

export const officeText = (bytes: Uint8Array, format: "docx" | "xlsx") =>
  format === "docx" ? docxText(bytes) : xlsxText(bytes);
