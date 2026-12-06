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
import { USE_CASE_CATEGORIES, USE_CASE_ICONS } from "../../web/src/lib/use-cases.ts";

const ROOT = join(import.meta.dirname, "../..");
const GENERAL = "backend/core/src/main/resources/use-cases/general.json";

type Declared = { id: string; category?: unknown; icon?: unknown };

/** 사례를 선언한 파일과 그 사례들이다. 커리어처럼 설치 단위가 `plugin/` 아래인 모듈도 본다. */
function declarations(): Array<[string, Declared[]]> {
  const found: Array<[string, Declared[]]> = [[GENERAL, JSON.parse(readFileSync(join(ROOT, GENERAL), "utf8"))]];
  for (const entry of readdirSync(join(ROOT, "connectors"), { withFileTypes: true })) {
    if (!entry.isDirectory()) continue;
    for (const relative of [`connectors/${entry.name}/assistant.json`, `connectors/${entry.name}/plugin/assistant.json`]) {
      if (!existsSync(join(ROOT, relative))) continue;
      const cases = JSON.parse(readFileSync(join(ROOT, relative), "utf8")).use_cases;
      if (Array.isArray(cases)) found.push([relative, cases]);
    }
  }
  return found;
}

test("저장소의 사용 사례는 화면이 아는 범주와 아이콘을 선언한다", () => {
  const categories = new Set<string>(USE_CASE_CATEGORIES.map((category) => category.id));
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
