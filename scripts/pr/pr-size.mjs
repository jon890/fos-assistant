#!/usr/bin/env node
// PR의 base와 head의 공통 조상부터 추가·삭제 줄을 세어 A 부터 D 까지 등급을 매기고, D 면 나눌 경계 후보를 보인다.
// PR 은 층(backend 기능, web 연동)으로 나눈다. 이 스크립트는 막지 않고 알리기만 한다.
// 판정 결과와 상관없이 0 으로 끝난다. git 이나 입력이 잘못됐을 때만 실패한다.
//
//   node scripts/pr/pr-size.mjs origin/main HEAD [--json] [--offline]
//
// --offline 은 열린 PR 을 조회하지 않아 먼저 머지할 PR 을 알리지 않는다.
import { appendFileSync } from "node:fs";
import { matchesGlob } from "node:path";
import { pathToFileURL } from "node:url";
import { generated } from "./generated-files.ts";
import { movedFiles } from "./pr-size-moves.ts";
import { firstToMerge, openPulls } from "./pr-size-overlap.ts";
import { git as runGit } from "./review-range.ts";

// 수치와 제외 규칙은 이 파일에서 관리한다.
// 운영 코드 줄, 전체 줄(시험과 문서 포함), 파일 수. 하나라도 D 를 넘으면 D, B 를 넘으면 C, A 를 넘으면 B, 모두 A 이하면 A 다.
export const GRADES = {
  A: { production: 400, files: 20 },
  B: { production: 800, total: 1600, files: 40 },
  D: { production: 1600, total: 3000, files: 100 },
};
// 서버 쪽(backend, hermes, connectors)과 web 의 운영 코드가 둘 다 이 값을 넘으면 층이 섞인 것으로 본다.
// 타입이나 라우트 하나 같은 작은 연결은 이 값 아래에 든다.
export const LAYER_MIX_LINES = 300;

// 기준 파일은 규모에서만 뺀다. 위반을 새로 넣었는지는 리뷰가 봐야 한다.
export function excluded(file) {
  return (
    generated(file) ||
    /(^|\/)config\/archunit\/store\//.test(file) ||
    file === "test/repo/migration-checksums.json"
  );
}

// 운영 코드로 셀 경로: 에이전트의 도구 사용을 정하는 커넥터 스킬 문서.
const PRODUCTION_PATHS = [/^connectors\/[^/]+\/skills\/[^/]+\/SKILL\.md$/];

// 시험과 문서는 규모를 표시하되 운영 코드 경고 기준에는 넣지 않는다.
// testFixtures 는 테스트 도우미라 시험으로 센다.
export function category(file) {
  if (PRODUCTION_PATHS.some((pattern) => pattern.test(file)))
    return "production";
  if (/\.md$/i.test(file) || /(^|\/)docs\//.test(file)) return "docs";
  if (
    /(^|\/)(test|tests|e2e|testFixtures)\//.test(file) ||
    /\.(test|spec)\.[^/]+$/.test(file)
  )
    return "tests";
  return "production";
}

// wholeDeletedFiles 는 diff 에서 파일째 지운 경로 집합이다. 남는 파일 안의 삭제는 포함하지 않는다.
// moved 는 옮기기만 한 파일의 새 경로 집합이다.
function parseChanges(
  numstat,
  wholeDeletedFiles = new Set(),
  moved = new Set(),
) {
  const changes = [];
  const records = numstat.split("\0");
  for (let i = 0; i < records.length; i++) {
    if (!records[i]) continue;
    const match = /^(\d+|-)\t(\d+|-)\t([\s\S]*)$/.exec(records[i]);
    if (!match) throw new Error("numstat 형식이 올바르지 않습니다");
    const [, added, deleted, file] = match;
    // -z 의 이름 변경 기록은 빈 경로 뒤에 이전·새 경로를 각각 담는다.
    const files = file ? [file] : [records[++i], records[++i]];
    if (files.some((name) => !name))
      throw new Error("이름 변경 경로가 없습니다");
    const changed = added === "-" ? 0 : Number(added) + Number(deleted);
    let kind = "ignored";
    if (!files.every(excluded)) {
      const kinds = files.filter((name) => !excluded(name)).map(category);
      // 운영 코드를 다른 영역으로 옮기며 수정해도 그 변경을 경고 기준에 넣는다.
      kind = kinds.includes("production")
        ? "production"
        : kinds.includes("tests")
          ? "tests"
          : "docs";
    }
    changes.push({
      files,
      changed,
      kind,
      wholeDeleted: files.length === 1 && wholeDeletedFiles.has(files[0]),
      moved: moved.has(files.at(-1)),
    });
  }
  return changes;
}

export function countChanges(numstat, deleted, moved) {
  return sumChanges(parseChanges(numstat, deleted, moved));
}

// 파일째 지운 운영 코드는 기준에 넣지 않는다. 시험과 문서는 삭제도 센다.
const isExcludedDeletion = (change) =>
  change.wholeDeleted && change.kind === "production";
// 줄과 파일 수에 넣을 변경이다. 옮기기만 한 파일은 읽을 것이 없어 뺀다.
const isCounted = (change) => !change.moved && !isExcludedDeletion(change);

function sumChanges(changes) {
  const counts = { production: 0, tests: 0, docs: 0, ignored: 0 };
  for (const change of changes)
    if (isCounted(change)) counts[change.kind] += change.changed;
  return counts;
}

// 등급을 정하는 세 값이다.
function measure(changes) {
  const { production, tests, docs } = sumChanges(changes);
  return {
    production,
    total: production + tests + docs,
    files: changes.filter(
      (change) => isCounted(change) && change.kind !== "ignored",
    ).length,
  };
}

function sumDeleted(changes) {
  return changes
    .filter(isExcludedDeletion)
    .reduce((sum, change) => sum + change.changed, 0);
}

// 층은 경로의 맨 앞 폴더로 정한다. Hermes 플러그인과 profile, 플러그인(connectors)은 기능의 backend PR 에 붙일 수 있어 서버 쪽으로 센다.
// 그 밖의 경로(scripts, .github 등)는 어느 층에도 넣지 않는다.
const LAYER_OF = {
  backend: "server",
  hermes: "server",
  connectors: "server",
  web: "web",
};

function sumLayers(changes) {
  const layers = { server: 0, web: 0 };
  for (const change of changes) {
    if (change.kind !== "production" || !isCounted(change)) continue;
    const layer = LAYER_OF[change.files.at(-1).split("/")[0]];
    if (layer) layers[layer] += change.changed;
  }
  return layers;
}

export const METRICS = {
  production: ["운영 코드", "줄"],
  total: ["전체", "줄"],
  files: ["파일", "개"],
};

const exceeded = (size, limits) =>
  Object.keys(limits).filter((key) => size[key] > limits[key]);

function gradeOf(size) {
  if (exceeded(size, GRADES.D).length) return "D";
  if (exceeded(size, GRADES.B).length) return "C";
  return exceeded(size, GRADES.A).length ? "B" : "A";
}

// 등급과 경고를 돌려준다. 어느 경고도 머지를 막지 않는다. over 는 넘은 D 기준이다.
export function classify(size, layers = { server: 0, web: 0 }) {
  const over = exceeded(size, GRADES.D).map((key) => {
    const [name, unit] = METRICS[key];
    return `${name} ${size[key]}${unit}(기준 ${GRADES.D[key]}${unit})`;
  });
  const warnings = [];
  if (over.length)
    warnings.push({
      code: "over_limit",
      message: `PR 크기가 D 입니다: ${over.join(", ")}. 다음 단계로 가기 전에 나누세요. 나누지 않으면 PR 본문에 "크기 예외: <까닭>" 줄을 적으세요. 예외를 적어도 등급은 D 로 남습니다.`,
    });
  if (Math.min(layers.server, layers.web) > LAYER_MIX_LINES)
    warnings.push({
      code: "layer_mix",
      message: `서버 쪽(backend, hermes, connectors) 운영 코드 ${layers.server}줄과 web 운영 코드 ${layers.web}줄을 함께 바꿨습니다(둘 다 ${LAYER_MIX_LINES}줄 초과). backend 기능 PR 과 web 연동 PR 로 나누거나, 나누지 않으면 PR 본문에 까닭을 적으세요.`,
    });
  return { grade: gradeOf(size), over, warnings };
}

const git = (args, cwd = ".") => runGit(cwd, args);

// 새 경로(지운 파일은 옛 경로)마다의 `--name-status` 표시다.
function statuses(from, head, cwd) {
  const records = git(
    ["diff", "--name-status", "-z", "--find-renames", from, head, "--"],
    cwd,
  ).split("\0");
  const status = new Map();
  for (let i = 0; i < records.length && records[i];) {
    const mark = records[i++];
    if (/^[RC]/.test(mark)) i++;
    status.set(records[i++], mark);
  }
  return status;
}

function changesBetween(from, head, cwd) {
  const numstat = git(
    ["diff", "--numstat", "-z", "--find-renames", from, head, "--"],
    cwd,
  );
  const status = statuses(from, head, cwd);
  const deleted = [...status].filter(([, mark]) => mark === "D");
  return parseChanges(
    numstat,
    new Set(deleted.map(([file]) => file)),
    movedFiles(from, head, status, cwd),
  );
}

const ancestorOf = (base, head, cwd) =>
  git(["merge-base", base, head], cwd).trim();

export function compare(base, head, cwd) {
  return sumChanges(changesBetween(ancestorOf(base, head, cwd), head, cwd));
}

// 나눌 경계로 볼 폴더다. 백엔드는 모듈과 시험을 가리지 않고 기능 패키지로 묶는다.
export function area(file) {
  const feature =
    /^backend\/(?:[^/]+\/)?src\/[^/]+\/java\/com\/bifos\/assistant\/([^/]+)\//.exec(
      file,
    );
  return feature ? `backend/${feature[1]}` : file.split("/")[0];
}

// 후보는 서로 겹칠 수 있다. 각 묶음은 독립 PR 확정안이 아니라 나눌 곳의 단서다.
function splitCandidates(from, head, changes, cwd) {
  const candidate = (kind, name, selected) => ({
    kind,
    name,
    files: [...new Set(selected.flatMap((change) => change.files))].sort(),
    size: measure(selected),
  });
  const candidates = [];
  for (const file of [
    ...new Set(changes.flatMap((change) => change.files)),
  ].sort()) {
    // 계획서는 최상위 tasks/ 와 기능 폴더 docs/features/<영역>/<id>/tasks/ 에 있다.
    if (
      !/^(?:docs\/features\/[^/]+\/[^/]+\/)?tasks\/[^/]+\/phase-\d+\.md$/.test(
        file,
      )
    )
      continue;
    // 지운 계획서도 이번 PR의 경계 근거로 쓸 수 있다.
    const exists = git(
      ["ls-tree", "--name-only", head, "--", file],
      cwd,
    ).trim();
    const content = git(["show", `${exists ? head : from}:${file}`], cwd);
    const section =
      /^## 변경 파일[^\n]*\n([\s\S]*?)(?=^## |$(?![\s\S]))/m.exec(
        content,
      )?.[1] || "";
    const patterns = [...section.matchAll(/`([^`]+)`/g)].map(
      (match) => match[1],
    );
    const selected = changes.filter((change) =>
      change.files.some((name) =>
        patterns.some(
          (pattern) => name === pattern || matchesGlob(name, pattern),
        ),
      ),
    );
    if (selected.length) candidates.push(candidate("phase", file, selected));
  }
  const moved = changes.filter((change) => change.moved);
  if (moved.length)
    candidates.push(
      candidate("move", `옮기기만 한 파일 ${moved.length}개`, moved),
    );
  const areas = Map.groupBy(
    changes.filter((change) => isCounted(change) && change.kind !== "ignored"),
    (change) => area(change.files.at(-1)),
  );
  return [
    ...candidates,
    ...[...areas]
      .map(([name, selected]) => candidate("area", name, selected))
      .sort(
        (a, b) =>
          b.size.total - a.size.total ||
          b.size.files - a.size.files ||
          a.name.localeCompare(b.name),
      ),
  ];
}

/**
 * 다른 열린 PR 의 커밋을 담고 있어도 크기에서 빼지 않는다. PR 화면에 보이는 변경이 모두 리뷰할 양이다.
 * @param {string} base
 * @param {string} head
 * @param {string} [cwd]
 * @param {typeof openPulls | null} [pulls] 열린 PR 목록을 읽는 함수. null 이면 먼저 머지할 PR 을 찾지 않는다.
 */
export function report(base, head, cwd, pulls = openPulls) {
  const from = ancestorOf(base, head, cwd);
  const changes = changesBetween(from, head, cwd);
  const size = measure(changes);
  const layers = sumLayers(changes);
  const verdict = classify(size, layers);
  return {
    schema_version: 4,
    ...verdict,
    size,
    limits: GRADES,
    metrics: METRICS,
    merge_first: pulls
      ? firstToMerge(base, head, {
          cwd,
          list: pulls,
          big: verdict.grade === "D",
        })
      : [],
    counts: sumChanges(changes),
    layers,
    layer_mix_lines: LAYER_MIX_LINES,
    deleted_lines: sumDeleted(changes),
    moved_files: changes.filter((change) => change.moved).length,
    split_candidates: splitCandidates(from, head, changes, cwd),
  };
}

const describe = ({ production, total, files }) =>
  `운영 코드 ${production}줄, 전체 ${total}줄, 파일 ${files}개`;

/** 등급 한 줄. 리뷰 본문도 쓴다. */
export const gradeLine = ({ grade, size }) =>
  `PR 크기: ${grade} (${describe(size)})`;

export const mergeFirstLine = ({ merge_first: pulls }) =>
  pulls.length
    ? `먼저 머지할 PR: ${pulls.map((number) => `#${number}`).join(", ")}`
    : null;

/** 나눌 경계 후보 목록 */
export const candidateLines = ({ split_candidates: candidates }) =>
  candidates.map(({ kind, name, files, size }) => {
    if (kind === "move") return `- ${name}`;
    return `- ${name} (${kind === "area" ? describe(size) : `운영 코드 ${size.production}줄, 파일 ${files.length}개`})`;
  });

export function renderReport(verdict) {
  const { counts, layers } = verdict;
  return [
    gradeLine(verdict),
    `운영 코드 ${counts.production}줄(서버 쪽 ${layers.server}줄, web ${layers.web}줄), 시험 ${counts.tests}줄, 문서 ${counts.docs}줄. 세지 않은 것: 생성 파일 ${counts.ignored}줄, 파일째 삭제 ${verdict.deleted_lines}줄, 옮기기만 한 파일 ${verdict.moved_files}개`,
    mergeFirstLine(verdict),
    ...verdict.warnings.map((warning) => `경고: ${warning.message}`),
    ...(verdict.warnings.length
      ? [
          "나눌 경계 후보 (큰 폴더부터, 묶음끼리 겹칠 수 있음):",
          ...candidateLines(verdict),
        ]
      : []),
  ]
    .filter(Boolean)
    .join("\n");
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const args = process.argv.slice(2);
  const [base, head = "HEAD"] = args.filter((arg) => !arg.startsWith("--"));
  if (!base)
    throw new Error(
      "사용법: node scripts/pr/pr-size.mjs <base> [head] [--json] [--offline]",
    );
  const verdict = report(
    base,
    head,
    ".",
    args.includes("--offline") ? null : openPulls,
  );
  const detail = renderReport(verdict);
  console.log(args.includes("--json") ? JSON.stringify(verdict) : detail);
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, `grade=${verdict.grade}\n`);
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${detail}\n`);
  // CI 에서는 경고를 주석으로 남긴다. 실패시키지 않는다.
  if (process.env.GITHUB_ACTIONS === "true")
    for (const warning of verdict.warnings)
      console.error(`::warning::${warning.message}`);
}
