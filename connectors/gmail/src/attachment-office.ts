import { XMLParser } from "fast-xml-parser";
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

/** 요소는 `{ 이름: 자식들, ":@": 속성 }`, 글은 `{ "#text": 글 }` 이다. */
type XmlNode = Record<string, unknown>;
const TEXT = "#text";

// 이름 앞의 namespace 머리글은 만든 프로그램마다 달라 뗀다. 엔티티는 펼친 크기가 늘지 않게 직접 푼다.
const OPTIONS = {
  preserveOrder: true,
  removeNSPrefix: true,
  ignoreAttributes: false,
  attributeNamePrefix: "",
  parseTagValue: false,
  parseAttributeValue: false,
  trimValues: false,
  processEntities: false,
  maxNestedTags: 1000,
};
const parser = new XMLParser(OPTIONS);
/** 시트의 줄은 해석하지 않은 XML 로 남긴다. 줄이 많은 시트를 한 번에 펼치면 메모리 상한을 넘는다. */
const sheetParser = new XMLParser({
  ...OPTIONS,
  stopNodes: ["worksheet.sheetData.row"],
});

const parse = (xml: string | undefined, using = parser) =>
  xml === undefined ? [] : (using.parse(xml) as XmlNode[]);

const nameOf = (node: XmlNode) => {
  for (const key in node) if (key !== ":@") return key;
  return "";
};

const childrenOf = (node: XmlNode) => {
  const children = node[nameOf(node)];
  return Array.isArray(children) ? (children as XmlNode[]) : [];
};

const attribute = (node: XmlNode, name: string) => {
  const value = (node[":@"] as Record<string, string> | undefined)?.[name];
  return value === undefined ? undefined : decodeHtmlEntities(value);
};

/** `path` 의 이름을 차례로 따라 내려가 만나는 요소를 모두 준다. */
const select = (nodes: XmlNode[], ...path: string[]) =>
  path.reduce(
    (found, name, depth) =>
      (depth ? found.flatMap(childrenOf) : found).filter(
        (node) => nameOf(node) === name,
      ),
    nodes,
  );

/** 요소 바로 아래의 글이다. */
const ownText = (node: XmlNode | undefined) =>
  node
    ? decodeHtmlEntities(
        childrenOf(node)
          .map((child) => child[TEXT] ?? "")
          .join(""),
      )
    : "";

/** 칸 하나에 든 `t` 의 글을 잇는다. 일본어 읽는 소리(`rPh`)는 칸의 글이 아니다. */
const textIn = (nodes: XmlNode[]): string =>
  nodes
    .map((node) => {
      const name = nameOf(node);
      if (name === "t") return ownText(node);
      return name === "rPh" ? "" : textIn(childrenOf(node));
    })
    .join("");

/** 문단 설정에는 글이 없고, 지우거나 다른 자리로 옮긴 글은 지금 문서의 글이 아니다. */
const DOCX_SKIPPED = new Set(["pPr", "rPr", "del", "moveFrom"]);

/** 문단은 줄로, 표는 줄마다 칸을 탭으로 이어 낸다. */
function wordText(nodes: XmlNode[]): string {
  return nodes.map(wordNodeText).join("");
}

function wordNodeText(node: XmlNode): string {
  const name = nameOf(node);
  if (DOCX_SKIPPED.has(name)) return "";
  const children = childrenOf(node);
  switch (name) {
    case "t":
      return ownText(node);
    case "tab":
      return "\t";
    case "br":
    case "cr":
      return "\n";
    case "noBreakHyphen":
      return "-";
    case "p":
      return `${wordText(children)}\n`;
    case "tc":
      return `${wordText(children).replace(/\n+$/, "")}\t`;
    case "tr":
      return `${wordText(children).replace(/\t$/, "")}\n`;
    // 글상자는 문단 가운데에 놓인다. 앞의 글과 붙지 않게 줄을 바꾼다.
    case "txbxContent":
      return `\n${wordText(children)}`;
    // 같은 내용을 새 방식(Choice)과 옛 방식(Fallback)으로 함께 적는다. 글이 있는 첫 번째만 읽는다.
    case "AlternateContent":
      for (const child of children) {
        const text = wordNodeText(child);
        if (text.trim()) return text;
      }
      return "";
    default:
      return wordText(children);
  }
}

function docxText(bytes: Uint8Array) {
  const xml = unzipXml(bytes, /^word\/document\.xml$/)("word/document.xml");
  if (xml === undefined) throw new Unreadable("damaged");
  return wordText(parse(xml));
}

const DAY_MS = 86_400_000;
/** 값이 없는 칸을 채우는 상한이다. 먼 열 하나로 결과가 부풀지 않게 한다. */
const GAP_COLUMNS_MAX = 50;

/** 칸 서식마다 날짜인지다. 엑셀은 날짜를 1899-12-30 부터 센 수로 저장하고 서식으로만 가른다. */
function dateStyles(xml: string | undefined) {
  const nodes = parse(xml);
  const custom = new Map<string, boolean>();
  for (const node of select(nodes, "styleSheet", "numFmts", "numFmt")) {
    const code = (attribute(node, "formatCode") ?? "")
      .replace(/"[^"]*"|\\.|\[[^\]]*\]/g, "")
      .toLowerCase();
    custom.set(attribute(node, "numFmtId") ?? "", /[ymdhs]/.test(code));
  }
  return select(nodes, "styleSheet", "cellXfs", "xf").map((node) => {
    const id = attribute(node, "numFmtId") ?? "0";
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
  const workbookXml = file("xl/workbook.xml");
  if (workbookXml === undefined) throw new Unreadable("damaged");
  const workbook = parse(workbookXml);
  const targets = new Map(
    select(
      parse(file("xl/_rels/workbook.xml.rels")),
      "Relationships",
      "Relationship",
    ).map((node) => [
      attribute(node, "Id"),
      (attribute(node, "Target") ?? "").replace(/^\/?(?:xl\/)?/, "xl/"),
    ]),
  );
  // 빈 문자열(`<si/>`)도 번호를 차지한다.
  const shared = select(parse(file("xl/sharedStrings.xml")), "sst", "si").map(
    (node) => textIn(childrenOf(node)),
  );
  const dates = dateStyles(file("xl/styles.xml"));
  const date1904 = select(workbook, "workbook", "workbookPr").some((node) =>
    ["1", "true"].includes(attribute(node, "date1904") ?? ""),
  );

  const cellText = (cell: XmlNode) => {
    const type = attribute(cell, "t");
    const children = childrenOf(cell);
    if (type === "inlineStr") return textIn(children);
    const raw = ownText(select(children, "v")[0]);
    if (!raw) return "";
    if (type === "s") return shared[Number(raw)] ?? "";
    if (type === "b") return raw === "1" ? "TRUE" : "FALSE";
    const value = Number(raw);
    if (
      (type === undefined || type === "n") &&
      dates[Number(attribute(cell, "s") ?? 0)] &&
      value >= 0 &&
      value < 2_958_466
    )
      return dateText(value, date1904);
    return raw;
  };

  const rowText = (row: XmlNode) => {
    const cells: string[] = [];
    let column = 0;
    let next = 1;
    const xml = childrenOf(row)
      .map((child) => child[TEXT] ?? "")
      .join("");
    for (const cell of select(parse(xml), "c")) {
      const at = columnOf(attribute(cell, "r")) ?? next;
      next = at + 1;
      const value = cellText(cell).replace(/\s+/g, " ").trim();
      if (!value) continue;
      const gap = Math.min(Math.max(at - column - 1, 0), GAP_COLUMNS_MAX);
      for (let index = 0; index < gap; index += 1) cells.push("");
      cells.push(value);
      column = at;
    }
    return cells.join("\t");
  };

  const sheets: string[] = [];
  for (const sheet of select(workbook, "workbook", "sheets", "sheet")) {
    const rows = select(
      // `r:id` 다. 머리글을 떼어도 `sheetId` 와 겹치지 않는다.
      parse(file(targets.get(attribute(sheet, "id")) ?? ""), sheetParser),
      "worksheet",
      "sheetData",
      "row",
    )
      .map(rowText)
      .filter(Boolean);
    if (rows.length)
      sheets.push(
        `[시트: ${attribute(sheet, "name") ?? ""}]\n${rows.join("\n")}`,
      );
  }
  return sheets.join("\n\n");
}

export const officeText = (bytes: Uint8Array, format: "docx" | "xlsx") =>
  format === "docx" ? docxText(bytes) : xlsxText(bytes);
