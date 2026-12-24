// 코드 규칙: rule-56. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  PACK_CARD,
  PACK_COLORS,
  PACK_GLASS,
  PACK_SHADOWS,
  PACK_SIZES,
  PACK_WAVES,
} from "../../src/themes/theme-pack.ts";
import { findInSources, WEB_ROOT } from "./source-scan.ts";

const GLOBALS_CSS = join(WEB_ROOT, "src/app/globals.css");

/** 옮기기 전의 이름이다. 새 이름의 별칭으로도 남기지 않는다. */
const RETIRED_TOKENS = [
  "brand",
  "brand-strong",
  "brand-soft",
  "on-brand",
  "surface",
  "surface-raised",
  "danger",
];

/** `선택자 {` 부터 짝이 맞는 `}` 까지의 본문을 꺼낸다. 이 파일의 블록은 중첩되지 않는다. */
function block(source: string, selector: string): string {
  const start = source.indexOf(`${selector} {`);
  assert.notEqual(start, -1, `globals.css 에 ${selector} 블록이 없다`);
  const end = source.indexOf("}", start);
  return source.slice(start, end);
}

/** `start` 뒤의 첫 `{` 부터 짝이 맞는 `}` 까지를 꺼낸다. 안에 든 블록의 중괄호를 세어 바깥 블록의 끝을 찾는다. */
function nestedBlock(source: string, start: number): string {
  const open = source.indexOf("{", start);
  assert.notEqual(open, -1, "블록을 여는 중괄호가 없다");
  let depth = 0;
  for (let index = open; index < source.length; index += 1) {
    if (source[index] === "{") depth += 1;
    else if (source[index] === "}") depth -= 1;
    if (depth === 0) return source.slice(open, index + 1);
  }
  assert.fail("블록을 닫는 중괄호가 없다");
}

/** 블록 안에서 선언한 변수 이름을 모두 읽는다. */
function declared(body: string): Set<string> {
  return new Set(
    [...body.matchAll(/^\s*(--[\w-]+)\s*:/gm)].map((match) => match[1]),
  );
}

test("@theme inline 이 팩의 색마다 --color-X: var(--X) 를 선언한다", async () => {
  // Tailwind v4 는 쓰지 않는 유틸리티를 만들지 않아, 아직 아무 화면도 `bg-popover` 를 쓰지 않으면
  // `--color-popover` 가 빠져도 브라우저 검사가 알아채지 못한다. 그래서 소스를 직접 읽는다.
  const theme = block(await readFile(GLOBALS_CSS, "utf-8"), "@theme inline");
  const missing = PACK_COLORS.filter(
    (name) =>
      !new RegExp(`--color-${name}:\\s*var\\(--${name}\\);`).test(theme),
  );
  assert.deepEqual(
    missing,
    [],
    `@theme inline 에 빠진 --color-*: ${missing.join(", ")}`,
  );
});

test("젤리 캐릭터의 색을 라이트와 다크에서 모두 hex 로 선언한다", async () => {
  // 젤리 캐릭터만 쓰는 색이라 @theme 에 두지 않는다(docs/features/chat/agent-avatar/design.md 의 「캐릭터 그림(PR2)」).
  const source = await readFile(GLOBALS_CSS, "utf-8");
  const jelly = ["fill", "deep", "ink", "shine", "blush", "drop"].map(
    (name) => `jelly-${name}`,
  );
  for (const selector of [":root", ".dark"]) {
    const body = block(source, selector);
    const missing = jelly.filter(
      (name) =>
        !new RegExp(`^\\s*--${name}:\\s*#[\\da-f]{6};`, "im").test(body),
    );
    assert.deepEqual(
      missing,
      [],
      `${selector} 에 빠진 젤리 토큰: ${missing.join(", ")}`,
    );
  }
});

test("옛 토큰 이름이 globals.css 어디에도 남지 않는다", async () => {
  const source = await readFile(GLOBALS_CSS, "utf-8");
  const variables = new Set([
    ...declared(block(source, "@theme inline")),
    ...declared(block(source, ":root")),
    ...declared(block(source, ".dark")),
  ]);
  const left = RETIRED_TOKENS.flatMap((name) => [
    `--${name}`,
    `--color-${name}`,
  ]).filter((name) => variables.has(name));
  assert.deepEqual(left, [], `남아 있는 옛 토큰: ${left.join(", ")}`);
});

test("떠 있는 상자의 그림자 토큰을 @theme inline 에서 선언한다", async () => {
  // 입력창의 그림자다(docs/features/chat/warm-companion/design.md 의 그림자 토큰 표). 쓰는 화면이 없어도 선언은 남아야 한다.
  const source = await readFile(GLOBALS_CSS, "utf-8");
  assert.match(
    block(source, "@theme inline"),
    /--shadow-float:\s*var\(--float-shadow\);/,
    "@theme inline 에 --shadow-float 가 없다",
  );
});

test("줄인 움직임 설정을 따르는 블록이 globals.css 에 있다", async () => {
  const source = await readFile(GLOBALS_CSS, "utf-8");
  const start = source.indexOf("@media (prefers-reduced-motion: reduce)");
  assert.notEqual(
    start,
    -1,
    "globals.css 에 prefers-reduced-motion: reduce 블록이 없다",
  );
  const body = nestedBlock(source, start);
  // 이동과 크기 변화를 만드는 tw-animate-css 변수를 이 블록이 덮어야 흐려짐만 남는다.
  const overrides = [
    "--tw-enter-scale: 1 !important",
    "--tw-enter-translate-x: 0 !important",
    "--tw-enter-translate-y: 0 !important",
    "--tw-exit-scale: 1 !important",
    "--tw-exit-translate-x: 0 !important",
    "--tw-exit-translate-y: 0 !important",
    "animation-duration: 100ms !important",
    "transition-duration: 100ms !important",
    // 길이만 주면 전환을 정하지 않은 요소의 높이와 여백까지 움직인다.
    "transition-property: none;",
  ];
  const missing = overrides.filter(
    (declaration) => !body.includes(declaration),
  );
  assert.deepEqual(
    missing,
    [],
    `줄인 움직임 블록에 빠진 선언: ${missing.join(", ")}`,
  );
});

test("@theme inline 이 움직임의 길이와 곡선 토큰을 선언한다", async () => {
  const variables = declared(
    block(await readFile(GLOBALS_CSS, "utf-8"), "@theme inline"),
  );
  const names = [
    "--duration-fast",
    "--duration-base",
    "--duration-slow",
    "--ease-out",
    "--ease-spring",
  ];
  const missing = names.filter((name) => !variables.has(name));
  assert.deepEqual(
    missing,
    [],
    `@theme inline 에 빠진 움직임 토큰: ${missing.join(", ")}`,
  );
});

test("한국어 낱말 가운데서 줄을 바꾸지 않는다", async () => {
  const source = await readFile(GLOBALS_CSS, "utf-8");
  assert.match(
    source,
    /word-break:\s*keep-all;/,
    "globals.css 에 word-break: keep-all 이 없다",
  );
});

test("globals.css 가 팩의 값을 직접 선언하지 않는다", async () => {
  // 여기에 다시 적으면 어떤 팩을 골라도 바뀌지 않는 값이 생긴다.
  const source = await readFile(GLOBALS_CSS, "utf-8");
  const names = [
    ...PACK_COLORS,
    ...PACK_WAVES,
    ...PACK_CARD,
    ...PACK_SHADOWS,
    ...PACK_GLASS,
    ...PACK_SIZES,
  ];
  const left = names.filter((name) =>
    new RegExp(`^\\s*--${name}\\s*:`, "m").test(source),
  );
  assert.deepEqual(left, [], `팩 파일로 옮길 값: ${left.join(", ")}`);
});

test("@theme inline 의 글자 크기와 모서리가 팩의 크기를 가리킨다", async () => {
  const theme = block(await readFile(GLOBALS_CSS, "utf-8"), "@theme inline");
  const missing = PACK_SIZES.flatMap((name) => {
    const linked = name
      .replace(/^corner-/, "radius-")
      .replace(/^text-size-/, "text-");
    if (linked === name) return [];
    return theme.includes(`--${linked}: var(--${name});`) ? [] : [linked];
  });
  assert.deepEqual(
    missing,
    [],
    `팩의 크기를 읽지 않는 값: ${missing.join(", ")}`,
  );
});

/** 크기를 적지 않은 `rounded` 도 팩이 바꾸지 못하는 값이다. */
const RADIUS_PATTERN = /rounded-3xl|rounded-\[|(?<![\w-])rounded(?=[\s"'`])/g;

test("화면 코드가 토큰 밖의 모서리 값을 쓰지 않는다", async () => {
  const found = await findInSources(RADIUS_PATTERN);
  assert.deepEqual(found, [], `토큰 밖의 모서리 값: ${found.join(", ")}`);
});

test("웹 패키지에 토큰 밖의 모서리 값이 있으면 경로와 줄을 보고한다", async (t) => {
  const webRoot = await mkdtemp(join(tmpdir(), "design-tokens-"));
  t.after(() => rm(webRoot, { recursive: true, force: true }));
  const packageFiles = [
    "packages/shared/src/card.tsx",
    "packages/admin/src/panel.tsx",
  ];
  for (const file of ["src/page.tsx", ...packageFiles]) {
    const destination = join(webRoot, file);
    await mkdir(dirname(destination), { recursive: true });
    const radius = file.startsWith("packages/") ? "rounded-3xl" : "rounded-md";
    await writeFile(destination, `export const shape = "${radius}";\n`);
  }
  const found = await findInSources(RADIUS_PATTERN, { webRoot });
  assert.deepEqual(
    found.sort(),
    packageFiles.map((file) => `${file}:1 rounded-3xl`).sort(),
  );
});

test("화면 코드가 팩의 그림자만 쓴다", async () => {
  // `shadow-card` 는 바탕에 놓인 카드, `shadow-float` 는 내용 위에 뜨는 메뉴와 창이다.
  const found = await findInSources(
    /(?<![\w-])shadow(?:-(?:2xs|xs|sm|md|lg|xl|2xl|inner)|-\[[^\]]*\])?(?=[\s"'`])/g,
  );
  assert.deepEqual(found, [], `팩 밖의 그림자: ${found.join(", ")}`);
});

test("화면 코드가 글자 크기를 px 나 rem 으로 직접 적지 않는다", async () => {
  // 팩이 글자를 키워도 따라 커지지 않는 글자를 막는다. 둘레 글자의 비율(em)은 함께 커지므로 쓸 수 있다.
  const found = await findInSources(/text-\[[\d.]+(?:px|rem)\]/g);
  assert.deepEqual(found, [], `팩 밖의 글자 크기: ${found.join(", ")}`);
});

test("뒤를 흐리는 일은 유리 클래스에서만 한다", async () => {
  // 다른 곳에서 흐리면 투명도 줄이기와 흐림을 못 쓰는 기기의 대체 면이 빠지고, 휴대폰에서 동시에 흐리는 면의 수를 넘길 수 있다.
  const found = await findInSources(/backdrop-(?:blur|filter)|backdropFilter/g);
  assert.deepEqual(found, [], `유리 클래스 밖의 흐림: ${found.join(", ")}`);

  const css = (await readFile(GLOBALS_CSS, "utf-8")).replaceAll(
    /\/\*.*?\*\//gs,
    "",
  );
  const selectors = [...css.matchAll(/([^{};]+)\{([^{}]*)\}/g)]
    .filter(([, , body]) => /^\s*(?:-webkit-)?backdrop-filter:/m.test(body))
    .map(([, selector]) => selector.trim());
  assert.deepEqual([...new Set(selectors)], [".glass"]);
});

test("비서 얼굴 뒤와 화면 맨 위 84px 은 흐림 없이 바탕색 그러데이션만 깐다", async () => {
  // 스크롤하는 대화 위에 늘 떠 있는 자리라 흐림이나 마스크를 두면 스크롤마다 다시 그린다.
  const css = await readFile(GLOBALS_CSS, "utf-8");
  for (const name of [".presence-veil", ".presence-halo"]) {
    assert.equal(css.split(`${name} {`).length, 2, `${name} 규칙은 하나다`);
    const rule = block(css, `\n${name}`);
    assert.match(rule, /background: [\w-]+-gradient\(/, name);
    assert.match(rule, /var\(--background\)/, name);
    assert.doesNotMatch(rule, /filter|blur|mask|@apply/, name);
  }
});

test("흐림을 쓸 수 없는 브라우저의 유리는 불투명한 면과 옅은 테두리다", async () => {
  const css = await readFile(GLOBALS_CSS, "utf-8");
  const base = block(css, "\n.glass");
  assert.match(base, /background: var\(--glass\);/);
  assert.match(
    base,
    /0 0 0 1px var\(--glass-reduced-border, var\(--border\)\)/,
  );
  assert.doesNotMatch(base, /backdrop-filter|--glass-opacity/);
  // 비치는 면은 흐림을 쓸 수 있는지 묻는 블록 안에만 있다.
  const start = css.search(/@supports \(backdrop-filter: blur\(1px\)\) or/);
  assert.notEqual(start, -1, "유리의 @supports 블록이 없다");
  const supported = nestedBlock(css, start);
  assert.match(supported, /var\(--glass-opacity\)/);
  assert.equal(css.split("var(--glass-opacity)").length, 2);
});

test("화면 코드가 움직임의 길이를 숫자로 적지 않는다", async () => {
  const found = await findInSources(/duration-(?:100|150|200|300)\b/g);
  assert.deepEqual(found, [], `토큰 밖의 움직임 길이: ${found.join(", ")}`);
});

test("motion-reduce: 는 끝없이 도는 움직임을 끄고 대체 문장으로 바꾸는 데에만 쓴다", async () => {
  // 줄인 움직임은 globals.css 의 블록 하나가 정한다. 부품은 끝없이 도는 표시를 끄거나 그 자리를 문장으로 바꿀 때만 적는다.
  const allowedTargets = new Set(["animate-none", "hidden", "flex", "inline"]);
  const found = await findInSources(/motion-reduce:([\w-]+)/g, {
    allowed: (match) => allowedTargets.has(match[1]),
  });
  assert.deepEqual(
    found,
    [],
    `motion-reduce: 를 허용하지 않는 곳에 썼다: ${found.join(", ")}`,
  );
});

test("직접 적은 색을 허용하는 주석은 까닭을 단다", async () => {
  // 색 자체는 oxlint 의 fos/theme-colors 가 막는다.
  const found = await findInSources(
    /lint-disable[^\n]*theme-colors(?!\s*--\s*[^\s*])/g,
  );
  assert.deepEqual(found, [], `까닭 없는 색 예외: ${found.join(", ")}`);
});

test("화면 코드가 까닭 주석 없이 인라인 스타일을 쓰지 않는다", async () => {
  // 값이 이어지는 수라서 클래스로 만들 수 없는 곳만 예외다. 그 줄 바로 위에 까닭을 주석으로 남긴다.
  const found = await findInSources(/style=\{\{/g, {
    allowed: (_match, previousLine) =>
      /^\s*(?:\/\/|\{?\/\*|\*)/.test(previousLine),
  });
  assert.deepEqual(
    found,
    [],
    `까닭 주석 없는 인라인 스타일: ${found.join(", ")}`,
  );
});
