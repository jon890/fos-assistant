// 기능 문서 배치의 공통 규칙이다. 영역 폴더와 기능 폴더, 진행 상태 줄, 「정한 규칙」 절, 목록 파일의 모양을 갖는다.
// 기능 README 에 무엇을 적는지는 이 파일이 만드는 docs/features/README.md 가 설명한다.
// area-index.ts 가 목록을 다시 만들 때, test/repo/doc-files.test.ts 가 배치를 볼 때 이 파일을 쓴다.
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";

export const REPO_ROOT = join(import.meta.dirname, "../..");
export const FEATURES_DIR = "docs/features";

interface AreaData {
  /** 영역 id 와 그 영역 목록 파일의 제목이다. */
  areas: Record<string, string>;
}

export const AREA_DATA: AreaData = JSON.parse(
  readFileSync(join(import.meta.dirname, "feature-areas.json"), "utf8"),
);

/** 기능 폴더 README 맨 위에 두는 진행 상태 값이다. 순서는 목록 파일의 설명 순서다. */
export const STATUSES = [
  "구현됨",
  "일부 구현",
  "설계까지",
  "스펙만",
  "종료",
] as const;
export type Status = (typeof STATUSES)[number];

const STATUS_MEANINGS: Record<Status, string> = {
  구현됨: "스펙의 요구가 모두 들어왔거나, 스펙 없이 지금 동작만 적는 기능이다",
  "일부 구현":
    "스펙의 PR 일부만 들어왔다. 무엇이 들어왔는지는 README 본문이 적는다",
  설계까지: "스펙과 설계가 있고 아직 구현하지 않았다",
  스펙만: "스펙만 있다",
  종료: "기능 제공을 끝냈다. README 에 기존 기록과 지금 이용할 수 있는 경로를 둔다",
};

/** 기능 README 의 진행 상태다. 제목 다음의 첫 글 줄이 `상태: <값>` 이어야 한다. 없거나 값이 틀리면 `undefined` 다. */
export function statusOf(markdown: string): Status | undefined {
  const lines = markdown.split(/\r?\n/);
  const title = lines.findIndex((line) => /^#\s/.test(line));
  if (title < 0) return undefined;
  const next = lines.slice(title + 1).find((line) => line.trim() !== "");
  const value = /^상태: (.+)$/.exec(next ?? "")?.[1];
  return STATUSES.find((status) => status === value);
}

/**
 * 기능 README 의 「정한 규칙」 절에서 양식과 다른 점이다. 절이 없으면 빈 배열이다.
 * 항목은 목록이나 표로 두고, 목록의 항목은 굵은 이름표로 시작한다. 다른 기능이 주인인 규칙은 링크만 둔다.
 */
export function settledRuleProblems(markdown: string): string[] {
  const lines = markdown.split(/\r?\n/);
  const start = lines.findIndex((line) => /^#{1,6} 정한 규칙\s*$/.test(line));
  if (start < 0) return [];
  if (!lines[start].startsWith("## "))
    return ["「정한 규칙」 은 `##` 제목으로 둔다"];
  const rest = lines.slice(start + 1);
  const end = rest.findIndex((line) => /^#{1,2} /.test(line));
  const section = rest.slice(0, end < 0 ? undefined : end);
  const items = section.filter((line) => line.startsWith("- "));
  const rows = section.filter((line) => /^\|(?! ?-)/.test(line)).slice(1);
  const problems = items
    .filter((item) => !/^- (\*\*[^*]|\[[^\]]+\]\()/.test(item))
    .map(
      (item) =>
        `「정한 규칙」 의 항목은 \`- **이름표**: \` 로 시작한다: ${item.slice(0, 60)}`,
    );
  if (items.length + rows.length === 0)
    problems.push("「정한 규칙」 절에 항목이 없다");
  if (
    items.some((item) => item.startsWith("- **")) &&
    !/\d{4}-\d{2}-\d{2}/.test(section.join("\n"))
  )
    problems.push("「정한 규칙」 절에 정한 날짜가 없다");
  return problems;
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
  "<!-- scripts/docs/area-index.ts 가 만든다. 고치지 말고 기능 README 를 고친 뒤 그 스크립트를 돌린다. -->";

/** 기능 폴더의 파일과 README 의 양식이다. `docs/features/README.md` 의 목록 아래에 싣는다. */
const FEATURE_GUIDE = [
  "## 기능 폴더에 두는 것",
  "",
  "| 파일 | 갖는 것 |",
  "| --- | --- |",
  "| `README.md` | 핵심과 볼 곳, 정한 규칙 |",
  "| `flow.md` | Mermaid 그림 하나와 지금 동작의 단계, 분기. 아직 나누지 않은 기능은 README 가 흐름도 갖는다 |",
  "| `spec.md` | 합의한 변경의 요구사항과 인수 조건. 기능을 또 바꾸면 새 변경의 내용으로 새로 쓴다 |",
  "| `design.md` | 그 변경의 기술 설계 |",
  "| 계획 폴더 | PR 하나의 구현 계획. 구현이 끝난 PR 에서 지운다 |",
  "",
  "여러 기능을 거치는 여정은 [흐름 목록](../flows/INDEX.md) 이 갖는다. 허용하는 파일과 이름은 `test/repo/doc-files.test.ts` 가 검사한다.",
  "",
  "## 기능 README 의 양식",
  "",
  "1. 제목",
  "2. `상태: <값>`. 제목 다음 첫 줄이다. 값은 아래 표에서 고른다.",
  "3. 몇 줄의 설명. 처음 보는 사람이 무엇을 하는 기능인지 알 만큼만 쓴다. 구현 전이면 지금 동작을 지어내지 않고, 지금 어디서 비슷한 일을 하는지만 가리킨다.",
  "4. `covers:` 줄. 다루는 코드 경로를 백틱으로 적는다. PR 이 그 경로를 바꾸고 기능 문서를 고치지 않으면 CI 가 경고한다.",
  "5. 처음 볼 코드와 문서 링크",
  "6. `## 정한 규칙`. 정한 규칙이 있을 때 둔다.",
  "",
  "| 상태 | 뜻 |",
  "| --- | --- |",
  ...STATUSES.map((status) => `| ${status} | ${STATUS_MEANINGS[status]} |`),
  "",
  "### 정한 규칙",
  "",
  "제품과 도메인 규칙을 적는다. 무엇을 묻고 무엇을 바로 하는지, 한도, 보이는 것, 데이터의 뜻이 여기 든다. 되돌리기 어려운 기술 결정은 [ADR](../adr/INDEX.md) 로 둔다.",
  "",
  "```markdown",
  "## 정한 규칙",
  "",
  "- **일정 지우기**: 일정 하나는 묻지 않고 지운다. 다시 만들기 쉽기 때문이다. (사용자 결정 2026-12-24)",
  "- [결제 승인](../../connectors/connector-policy/README.md#정한-규칙)",
  "```",
  "",
  "- 항목 하나에 지금 규칙과 까닭 한 문장, 정한 날짜를 적는다. 규칙이 많으면 같은 내용을 표로 두어도 된다. 규칙이 바뀌면 그 줄을 고친다.",
  "- 여러 기능에 걸리는 규칙은 주인 기능 하나에 두고 나머지는 둘째 줄처럼 링크한다.",
  "- **이 절은 스펙을 새로 써도 남는다.** `spec.md` 는 이번 변경만 갖고 다음 변경 때 새로 쓰므로, 계속 지킬 규칙은 여기로 옮긴다.",
  "",
];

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
    "기능은 영역 폴더 아래 기능 폴더 하나씩이다. 영역마다 기능과 상태는 아래 영역 목록이 갖는다.",
    "",
    ...rows,
    "",
    ...FEATURE_GUIDE,
  ].join("\n");
}

const AREA_TABLE_HEADER = [
  "| 기능 | 상태 | 스펙과 설계 |",
  "| --- | --- | --- |",
].join("\n");

function renderAreaRows(area: string, entries: FeatureEntry[]): string[] {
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
    "상태 칸은 기능 README 맨 위 `상태:` 줄을 옮긴 것이다. 값의 뜻은 [기능 README 의 양식](../README.md#기능-readme-의-양식) 이 갖는다.",
    "",
    AREA_TABLE_HEADER,
    ...renderAreaRows(area, entries),
    "",
  ].join("\n");
}
