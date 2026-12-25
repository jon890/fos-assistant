#!/usr/bin/env node
// PR의 base와 head의 공통 조상부터 추가·삭제 줄을 센다.
// PR 은 줄 수가 아니라 층(backend 기능, web 연동)으로 나눈다. 이 스크립트는 막지 않고 경고만 낸다.
// 판정 결과와 상관없이 0 으로 끝난다. git 이나 입력이 잘못됐을 때만 실패한다.
import { execFileSync } from "node:child_process";
import { appendFileSync } from "node:fs";
import { matchesGlob } from "node:path";
import { pathToFileURL } from "node:url";

// 수치와 제외 규칙은 이 파일에서 관리한다.
// 운영 코드 변경 줄의 경고 기준이다. 넘으면 경고하고 PR 본문에 까닭을 적게 한다.
export const MAX_LINES = 3000;
// 서버 쪽(backend, hermes, connectors)과 web 의 운영 코드가 둘 다 이 값을 넘으면 층이 섞인 것으로 본다.
// 타입이나 라우트 하나 같은 작은 연결은 이 값 아래에 든다.
export const LAYER_MIX_LINES = 300;

// 도구가 만들어 사람이 읽지 않는 파일이다. PR 리뷰도 이 목록을 건너뛴다.
export function generated(file) {
  return (
    /(^|\/)(pnpm-lock\.yaml|bun\.lockb?|package-lock\.json|yarn\.lock|npm-shrinkwrap\.json|Cargo\.lock|poetry\.lock|uv\.lock|Pipfile\.lock|composer\.lock|Gemfile\.lock)$/.test(
      file,
    ) ||
    /(^|\/)(dist|build|\.next|coverage|__snapshots__|[^/]+-snapshots)\//.test(
      file,
    ) ||
    /\.(snap|min\.js|bundle\.js|js\.map|css\.map)$/.test(file)
  );
}

// 기준 파일은 규모에서만 뺀다. 위반을 새로 넣었는지는 리뷰가 봐야 한다.
export function excluded(file) {
  return (
    generated(file) ||
    /(^|\/)config\/archunit\/store\//.test(file) ||
    [
      "backend/config/checkstyle/baseline.xml",
      "oxlint-suppressions.json",
      "test/repo/migration-checksums.json",
    ].includes(file)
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
function parseChanges(numstat, wholeDeletedFiles = new Set()) {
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
    });
  }
  return changes;
}

export function countChanges(numstat, deleted) {
  return sumChanges(parseChanges(numstat, deleted));
}

// 파일째 지운 운영 코드는 경고 기준에 넣지 않는다. 시험과 문서는 어차피 기준 밖이라 그대로 둔다.
const isExcludedDeletion = (change) =>
  change.wholeDeleted && change.kind === "production";

function sumChanges(changes) {
  const counts = { production: 0, tests: 0, docs: 0, ignored: 0 };
  for (const change of changes)
    if (!isExcludedDeletion(change)) counts[change.kind] += change.changed;
  return counts;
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
    if (change.kind !== "production" || isExcludedDeletion(change)) continue;
    const layer = LAYER_OF[change.files.at(-1).split("/")[0]];
    if (layer) layers[layer] += change.changed;
  }
  return layers;
}

// 경고 목록을 돌려준다. 비어 있으면 경고가 없다. 어느 경고도 머지를 막지 않는다.
export function classify(production, layers = { server: 0, web: 0 }) {
  const warnings = [];
  if (production > MAX_LINES)
    warnings.push({
      code: "over_limit",
      message: `운영 코드 변경이 ${production}줄로 경고 기준 ${MAX_LINES}줄을 넘었습니다. 한 층(backend 기능 또는 web 연동)만 담았는지 확인하고, 나누지 않으면 PR 본문에 까닭을 적으세요.`,
    });
  if (Math.min(layers.server, layers.web) > LAYER_MIX_LINES)
    warnings.push({
      code: "layer_mix",
      message: `서버 쪽(backend, hermes, connectors) 운영 코드 ${layers.server}줄과 web 운영 코드 ${layers.web}줄을 함께 바꿨습니다(둘 다 ${LAYER_MIX_LINES}줄 초과). backend 기능 PR 과 web 연동 PR 로 나누거나, 나누지 않으면 PR 본문에 까닭을 적으세요.`,
    });
  return { large: production > MAX_LINES, warnings };
}

function git(args, cwd) {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
}

function deletedFiles(base, head, cwd) {
  const records = git(
    [
      "diff",
      "--name-status",
      "-z",
      "--find-renames",
      `${base}...${head}`,
      "--",
    ],
    cwd,
  ).split("\0");
  const deleted = new Set();
  for (let i = 0; i < records.length && records[i];) {
    const status = records[i++];
    const first = records[i++];
    if (/^[RC]/.test(status)) i++;
    else if (status === "D") deleted.add(first);
  }
  return deleted;
}

function changesBetween(base, head, cwd) {
  const numstat = git(
    ["diff", "--numstat", "-z", "--find-renames", `${base}...${head}`, "--"],
    cwd,
  );
  return parseChanges(numstat, deletedFiles(base, head, cwd));
}

export function compare(base, head, cwd) {
  return sumChanges(changesBetween(base, head, cwd));
}

function area(file) {
  const feature =
    /^(backend\/(?:src|(?:shared|crypto|core|admin|app)\/src)\/(?:main|test|testFixtures)\/java\/com\/bifos\/assistant\/[^/]+|web\/src\/(?:app|features)\/[^/]+|connectors\/[^/]+)(?=\/)/.exec(
      file,
    );
  return feature?.[1] || file.split("/")[0];
}

// 후보는 서로 겹칠 수 있다. 각 묶음은 독립 PR 확정안이 아니라 나눌 곳의 단서다.
function splitCandidates(base, head, changes, cwd) {
  const candidates = [];
  const add = (kind, name, selected) => {
    if (selected.length)
      candidates.push({
        kind,
        name,
        files: [...new Set(selected.flatMap((change) => change.files))].sort(),
        counts: sumChanges(selected),
      });
  };
  const ancestor = git(["merge-base", base, head], cwd).trim();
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
    const content = git(["show", `${exists ? head : ancestor}:${file}`], cwd);
    const section =
      /^## 변경 파일[^\n]*\n([\s\S]*?)(?=^## |$(?![\s\S]))/m.exec(
        content,
      )?.[1] || "";
    const patterns = [...section.matchAll(/`([^`]+)`/g)].map(
      (match) => match[1],
    );
    add(
      "phase",
      file,
      changes.filter((change) =>
        change.files.some((name) =>
          patterns.some(
            (pattern) => name === pattern || matchesGlob(name, pattern),
          ),
        ),
      ),
    );
  }
  const statuses = git(
    [
      "diff",
      "--name-status",
      "-z",
      "--find-renames",
      `${base}...${head}`,
      "--",
    ],
    cwd,
  ).split("\0");
  for (let i = 0; i < statuses.length && statuses[i];) {
    const status = statuses[i++];
    const before = statuses[i++];
    const after = /^[RC]/.test(status) ? statuses[i++] : before;
    if (status === "R100")
      add(
        "move",
        `${before} → ${after}`,
        changes.filter(
          (change) => change.files[0] === before && change.files[1] === after,
        ),
      );
  }
  const areas = new Map();
  for (const change of changes) {
    const name = area(change.files.at(-1));
    if (!areas.has(name)) areas.set(name, []);
    areas.get(name).push(change);
  }
  for (const [name, selected] of [...areas].sort(([a], [b]) =>
    a.localeCompare(b),
  ))
    add("area", name, selected);
  return candidates;
}

export function report(base, head, cwd) {
  const changes = changesBetween(base, head, cwd);
  const counts = sumChanges(changes);
  const layers = sumLayers(changes);
  return {
    schema_version: 2,
    total_lines: counts.production + counts.tests + counts.docs,
    counts,
    layers,
    deleted_lines: sumDeleted(changes),
    max_lines: MAX_LINES,
    layer_mix_lines: LAYER_MIX_LINES,
    ...classify(counts.production, layers),
    split_candidates: splitCandidates(base, head, changes, cwd),
  };
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const args = process.argv.slice(2);
  const json = args.includes("--json");
  const [base, head = "HEAD"] = args.filter((arg) => arg !== "--json");
  if (!base)
    throw new Error(
      "사용법: node scripts/pr/pr-size.mjs <base> [head] [--json]",
    );
  const verdict = report(base, head);
  const result = verdict.counts;
  const summary = `PR 변경: 운영 코드 ${result.production}줄(서버 쪽 ${verdict.layers.server}줄, web ${verdict.layers.web}줄), 시험 ${result.tests}줄, 문서 ${result.docs}줄 (생성 파일 제외 ${result.ignored}줄), 운영 코드 경고 기준 ${MAX_LINES}줄, 파일째 삭제 ${verdict.deleted_lines}줄(기준 제외), ${verdict.warnings.length ? `경고 ${verdict.warnings.length}건` : "경고 없음"}`;
  const candidates = verdict.split_candidates.map(
    (candidate) =>
      `- ${candidate.kind}: ${candidate.name} (운영 코드 ${candidate.counts.production}줄, 파일 ${candidate.files.length}개)`,
  );
  const detail = [
    summary,
    ...verdict.warnings.map((warning) => `경고: ${warning.message}`),
    ...(verdict.warnings.length ||
    verdict.split_candidates.some((candidate) => candidate.kind === "move")
      ? ["나눌 경계 후보 (묶음끼리 겹칠 수 있음):", ...candidates]
      : []),
  ].join("\n");
  console.log(json ? JSON.stringify(verdict) : detail);
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(
      process.env.GITHUB_OUTPUT,
      `large=${verdict.large}\nproduction=${result.production}\ntests=${result.tests}\ndocs=${result.docs}\ndeleted=${verdict.deleted_lines}\n`,
    );
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${detail}\n`);
  // CI 에서는 경고를 주석으로 남긴다. 실패시키지 않는다.
  if (process.env.GITHUB_ACTIONS === "true")
    for (const warning of verdict.warnings)
      console.error(`::warning::${warning.message}`);
}
