// 기능 문서 배치의 공통 규칙이다. 영역 폴더와 기능 폴더, 진행 상태 줄, 영역 목록 파일의 모양을 갖는다.
// 규칙의 근거는 docs/adr/ADR-20261201-feature-areas.md 가 갖는다.
// move-features.ts 가 옛 자리의 문서를 옮기고 목록을 다시 만들 때, test/repo/doc-files.test.ts 가 배치를 볼 때 이 파일을 쓴다.
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";

export const REPO_ROOT = join(import.meta.dirname, "../..");
export const FEATURES_DIR = "docs/features";

interface AreaData {
  /** 영역 id 와 그 영역 목록 파일의 제목이다. */
  areas: Record<string, string>;
  /** 옛 평평한 자리의 기능 id 와 옮겨 갈 영역이다. 새 기능은 처음부터 영역 아래 만들므로 여기 더하지 않아도 된다. */
  features: Record<string, string>;
}

export const AREA_DATA: AreaData = JSON.parse(
  readFileSync(join(import.meta.dirname, "feature-areas.json"), "utf8"),
);

/** 기능 폴더 README 맨 위에 두는 진행 상태 값이다. 순서는 목록 파일의 설명 순서다. */
export const STATUSES = ["구현됨", "일부 구현", "설계까지", "스펙만"] as const;
export type Status = (typeof STATUSES)[number];

const ID = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
/** 옛 기능 폴더 안에 있던 이름이다. 영역 폴더 바로 아래에는 올 수 없어 옛 꼴과 새 꼴을 구분하는 데 쓴다. */
const OLD_FOLDER_CHILDREN = new Set(["spec.md", "design.md", "tasks"]);

export function isId(name: string): boolean {
  return ID.test(name);
}

/**
 * 옛 자리의 저장소 경로를 새 자리로 바꾼다. 이미 새 자리이거나 모르는 경로면 그대로 돌려준다.
 * `docs/features/<id>.md` 는 `docs/features/<영역>/<id>/README.md` 로, `docs/features/<id>/...` 는 `docs/features/<영역>/<id>/...` 로 간다.
 * 영역 이름과 같은 기능(`chat`)의 `docs/features/chat/` 처럼 옛 꼴과 새 꼴이 같은 글자인 경로는 새 꼴로 본다.
 */
export function newPathOf(repoPath: string): string {
  const prefix = `${FEATURES_DIR}/`;
  if (!repoPath.startsWith(prefix)) return repoPath;
  const rest = repoPath.slice(prefix.length);
  const { areas, features } = AREA_DATA;
  const slash = rest.indexOf("/");
  if (slash < 0) {
    const id = rest.endsWith(".md") ? rest.slice(0, -3) : rest;
    const area = features[id];
    if (!area) return repoPath;
    if (rest.endsWith(".md")) return `${prefix}${area}/${id}/README.md`;
    return id in areas ? repoPath : `${prefix}${area}/${id}`;
  }
  const first = rest.slice(0, slash);
  const after = rest.slice(slash + 1);
  const child = after.split("/")[0];
  if (first in areas && !(first in features && OLD_FOLDER_CHILDREN.has(child)))
    return repoPath;
  const area = features[first];
  return area ? `${prefix}${area}/${first}/${after}` : repoPath;
}

/** 기능 README 의 진행 상태다. 제목 다음의 첫 글 줄이 `상태: <값>` 이어야 한다. 없거나 값이 틀리면 `undefined` 다. */
export function statusOf(markdown: string): Status | undefined {
  const lines = markdown.split(/\r?\n/);
  const title = lines.findIndex((line) => /^#\s/.test(line));
  if (title < 0) return undefined;
  const next = lines.slice(title + 1).find((line) => line.trim() !== "");
  const value = /^상태: (.+)$/.exec(next ?? "")?.[1];
  return STATUSES.find((status) => status === value);
}

/** 문서의 첫 `#` 제목이다. */
export function titleOf(markdown: string): string | undefined {
  return /^#\s+(.+?)\s*$/m.exec(markdown)?.[1];
}

export interface FeatureEntry {
  area: string;
  id: string;
  title: string;
  status: Status | undefined;
  hasSpec: boolean;
  hasDesign: boolean;
}

function directories(dir: string): string[] {
  if (!existsSync(dir)) return [];
  return readdirSync(dir)
    .filter((name) => statSync(join(dir, name)).isDirectory())
    .sort();
}

/** 지금 작업 트리의 영역별 기능 목록이다. README 가 없는 폴더는 제목을 id 로 둔다. */
export function readFeatures(root = REPO_ROOT): FeatureEntry[] {
  const entries: FeatureEntry[] = [];
  for (const area of Object.keys(AREA_DATA.areas)) {
    const areaDir = join(root, FEATURES_DIR, area);
    for (const id of directories(areaDir)) {
      const readme = join(areaDir, id, "README.md");
      const markdown = existsSync(readme) ? readFileSync(readme, "utf8") : "";
      entries.push({
        area,
        id,
        title: titleOf(markdown) ?? id,
        status: statusOf(markdown),
        hasSpec: existsSync(join(areaDir, id, "spec.md")),
        hasDesign: existsSync(join(areaDir, id, "design.md")),
      });
    }
  }
  return entries;
}

const GENERATED =
  "<!-- scripts/docs/move-features.ts 가 만든다. 고치지 말고 기능 README 를 고친 뒤 그 스크립트를 돌린다. -->";

/**
 * `docs/features/README.md` 의 내용이다.
 * 영역마다 기능 수를 적지 않는다. 기능 폴더를 더하는 PR 끼리 같은 줄을 고쳐 머지 충돌이 나고, 개수는 영역 목록에서 바로 보인다.
 */
export function renderRootIndex(): string {
  const rows = Object.entries(AREA_DATA.areas).map(
    ([area, title]) => `- [${title}](${area}/README.md)`,
  );
  return [
    "# 기능 문서",
    "",
    GENERATED,
    "",
    "기능은 영역 폴더 아래 기능 폴더 하나씩이다. 기능 폴더의 `README.md` 가 핵심과 볼 곳을, `flow.md` 가 Mermaid 그림 중심의 흐름을, `spec.md` 와 `design.md` 가 합의한 변경과 구조를 갖는다.",
    "아직 `flow.md` 로 나누지 않은 기능은 README 가 흐름도 갖는다. 여러 기능을 거치는 여정은 [흐름 목록](../flows/INDEX.md) 이 갖는다.",
    "자리 규칙은 [ADR-20261201 / feature-areas](../adr/ADR-20261201-feature-areas.md) 와 [ADR-20261206 / flow-docs](../adr/ADR-20261206-flow-docs.md) 가 갖는다.",
    "영역마다 기능과 상태는 아래 영역 목록이 갖는다.",
    "",
    ...rows,
    "",
  ].join("\n");
}

export const AREA_TABLE_HEADER = [
  "| 기능 | 상태 | 스펙과 설계 |",
  "| --- | --- | --- |",
].join("\n");

export function renderAreaRows(
  area: string,
  entries: FeatureEntry[],
): string[] {
  return entries
    .filter((entry) => entry.area === area)
    .map((entry) => {
      const docs = [
        entry.hasSpec ? `[스펙](${entry.id}/spec.md)` : "",
        entry.hasDesign ? `[설계](${entry.id}/design.md)` : "",
      ]
        .filter(Boolean)
        .join(", ");
      return `| [${entry.title}](${entry.id}/README.md) | ${entry.status ?? "상태 줄 없음"} | ${docs || "없음"} |`;
    });
}

/** `docs/features/<영역>/README.md` 의 내용이다. 상태 칸의 원본은 기능 README 의 상태 줄이다. */
export function renderAreaIndex(area: string, entries: FeatureEntry[]): string {
  return [
    `# ${AREA_DATA.areas[area]}`,
    "",
    GENERATED,
    "",
    "상태 칸은 기능 README 맨 위 `상태:` 줄을 옮긴 것이다. 값의 뜻은 [ADR-20261201 / feature-areas](../../adr/ADR-20261201-feature-areas.md) 가 갖는다.",
    "",
    AREA_TABLE_HEADER,
    ...renderAreaRows(area, entries),
    "",
  ].join("\n");
}
