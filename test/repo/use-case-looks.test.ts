/**
 * 이 저장소가 선언한 사용 사례가 화면이 아는 범주와 아이콘을 쓰는지 본다(docs/features/chat/single-chat-ui/spec.md DECISION55).
 *
 * <p>화면은 모르는 이름을 「그 밖」 과 기본 아이콘으로 보이므로 틀려도 동작은 한다. 그래서 오타가 조용히 남지 않게 여기서 막는다.
 * 사례를 선언하는 곳은 플러그인이 필요 없는 사례 파일과 플러그인의 `assistant.json` 이다.
 */
import assert from "node:assert/strict";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  SUGGESTION_HEAD,
  USE_CASE_CATEGORIES,
  USE_CASE_ICONS,
} from "../../web/src/lib/use-cases.ts";

const ROOT = join(import.meta.dirname, "../..");
const GENERAL = "backend/core/src/main/resources/use-cases/general.json";
const SERVER_CATEGORIES =
  "backend/core/src/main/java/com/bifos/assistant/usecase/domain/UseCaseCategories.java";

const SERVER_SUGGESTION =
  "backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/SuggestionStartText.java";

type Declared = {
  id: string;
  category?: unknown;
  icon?: unknown;
  steps?: unknown;
};

/** 사례를 선언한 파일과 그 사례들이다. 커리어처럼 설치 단위가 `plugin/` 아래인 모듈도 본다. */
function declarations(onlyStable = false): Array<[string, Declared[]]> {
  const found: Array<[string, Declared[]]> = [
    [GENERAL, JSON.parse(readFileSync(join(ROOT, GENERAL), "utf8"))],
  ];
  for (const entry of readdirSync(join(ROOT, "connectors"), {
    withFileTypes: true,
  })) {
    if (!entry.isDirectory()) continue;
    for (const relative of [
      `connectors/${entry.name}/assistant.json`,
      `connectors/${entry.name}/plugin/assistant.json`,
    ]) {
      if (!existsSync(join(ROOT, relative))) continue;
      const declared = JSON.parse(readFileSync(join(ROOT, relative), "utf8"));
      if (onlyStable && declared.tier !== "stable") continue;
      if (Array.isArray(declared.use_cases))
        found.push([relative, declared.use_cases]);
    }
  }
  return found;
}

test("저장소의 사용 사례는 화면이 아는 범주와 아이콘을 선언한다", () => {
  const categories = new Set<string>(
    USE_CASE_CATEGORIES.map((category) => category.id),
  );
  const icons = new Set<string>(USE_CASE_ICONS);
  const files = declarations();
  assert.ok(files.length > 1, "사례를 선언한 플러그인을 찾지 못했다");
  for (const [file, cases] of files) {
    for (const item of cases) {
      assert.ok(
        typeof item.category === "string" && categories.has(item.category),
        `${file} 의 ${item.id} 가 화면이 모르는 범주다: ${String(item.category)}`,
      );
      assert.ok(
        typeof item.icon === "string" && icons.has(item.icon),
        `${file} 의 ${item.id} 가 화면이 모르는 아이콘이다: ${String(item.icon)}`,
      );
    }
  }
});

test("맡길 일 목록에 드는 사용 사례는 모두 이렇게 할게요 단계를 2개 이상 둔다", () => {
  // 선언 검사는 단계가 없는 사례도 받는다(배포 순서 때문, docs/features/agent/task-catalog/design.md). 목록에 드는 템플릿은 모두 단계를 둔다.
  // 실험 플러그인의 사례는 목록에 들지 않는다(connector-tiers 설계).
  for (const [file, cases] of declarations(true)) {
    for (const item of cases) {
      assert.ok(
        Array.isArray(item.steps) && item.steps.length >= 2,
        `${file} 의 ${item.id} 에 단계가 2개 이상 없다`,
      );
    }
  }
});

test("서버의 범주 목록과 화면의 범주 표가 같은 순서의 같은 목록이다", () => {
  const source = readFileSync(join(ROOT, SERVER_CATEGORIES), "utf8");
  const listed = source.match(/IDS = List\.of\(([^)]*)\)/);
  assert.ok(listed, `${SERVER_CATEGORIES} 에서 IDS 목록을 찾지 못했다`);
  const server = [...listed[1].matchAll(/"([^"]+)"/g)].map((found) => found[1]);
  assert.deepEqual(
    server,
    USE_CASE_CATEGORIES.map((category) => category.id),
  );
});

test("서버의 범주 이름이 화면 범주 표의 이름과 같은 순서로 같다", () => {
  const source = readFileSync(join(ROOT, SERVER_CATEGORIES), "utf8");
  const listed = source.match(/LABELS = List\.of\(([^)]*)\)/);
  assert.ok(listed, `${SERVER_CATEGORIES} 에서 LABELS 목록을 찾지 못했다`);
  const server = [...listed[1].matchAll(/"([^"]+)"/g)].map((found) => found[1]);
  assert.deepEqual(
    server,
    USE_CASE_CATEGORIES.map((category) => category.label),
  );
});

test("비서의 제안으로 시작한 글의 머리가 서버와 화면에서 같다", () => {
  const source = readFileSync(join(ROOT, SERVER_SUGGESTION), "utf8");
  const head = source.match(/String HEAD = "([^"]+)"/);
  assert.ok(head, `${SERVER_SUGGESTION} 에서 HEAD 를 찾지 못했다`);
  assert.equal(head[1], SUGGESTION_HEAD);
});
