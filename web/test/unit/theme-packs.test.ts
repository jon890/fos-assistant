// 코드 규칙: rule-56. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import {
  mkdir,
  mkdtemp,
  readdir,
  readFile,
  rm,
  writeFile,
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join, relative } from "node:path";
import test, { type TestContext } from "node:test";
import { pathToFileURL } from "node:url";
import {
  GENERATED,
  generateThemePacks,
  loadThemePacks,
  renderThemePacks,
} from "../../scripts/generate-theme-packs.mts";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import type { ThemePack, ThemePackMode } from "../../src/themes/theme-pack.ts";
import { parseRgb } from "../browser/color.ts";
import { sourceFiles, WEB_ROOT } from "./source-scan.ts";
import { lowContrast } from "./theme-contrast.ts";

const PACKS = join(WEB_ROOT, "src/themes/packs");

/** 팩의 속성만 쓸 수 있는 화면 파일이다. 팩의 이름은 여기서도 쓰지 못한다. */
const ATTRIBUTE_FILES = [
  "src/app/layout.tsx",
  "src/components/settings/appearance-settings.tsx",
  "src/components/shell/appearance.tsx",
];

/** 팩 파일과 기본 팩의 이름, 생성한 목록을 두는 폴더다. 여기에서만 팩의 이름을 쓴다. */
const THEMES = "src/themes/";

async function temporaryFolder(t: TestContext): Promise<string> {
  const folder = await mkdtemp(join(tmpdir(), "theme-packs-"));
  t.after(() => rm(folder, { recursive: true, force: true }));
  return folder;
}

function directoryUrl(path: string): URL {
  return new URL(`${pathToFileURL(path).href}/`);
}

/** 지금 있는 팩을 본뜬 팩을 임시 폴더에 파일로 두고 생성기를 돌린다. */
async function generateWith(t: TestContext, packs: ThemePack[]) {
  const folder = await temporaryFolder(t);
  const input = join(folder, "packs");
  const output = join(folder, "generated");
  await mkdir(input);
  await Promise.all(
    packs.map((pack) =>
      writeFile(
        join(input, `${pack.name}.ts`),
        `export const themePack = ${JSON.stringify(pack)};\n`,
      ),
    ),
  );
  await generateThemePacks(directoryUrl(input), directoryUrl(output));
  return {
    packs: await loadThemePacks(directoryUrl(input)),
    css: await readFile(join(output, "theme-packs.css"), "utf-8"),
    list: (await import(
      pathToFileURL(join(output, "theme-packs.ts")).href
    )) as { THEME_PACKS: { name: string; label: string }[] },
  };
}

/** 한 밝기가 선언해야 할 값이다. 비치는 카드는 불투명도를 준 색이고, 투명도를 줄일 때 쓸 색이 따로 있다. */
function declaredMode({ "card-opacity": opacity, ...rest }: ThemePackMode) {
  return {
    ...rest,
    card:
      opacity === "100%"
        ? rest.card
        : `rgb(${parseRgb(rest.card).join(" ")} / ${opacity})`,
    "card-solid": rest.card,
  };
}

/** CSS 의 규칙마다 선택자와 선언을 읽는다. 생성기의 코드를 쓰지 않고 따로 읽어 서로 대조한다. */
function readRules(css: string) {
  return [
    ...css.replaceAll(/\/\*.*?\*\//gs, "").matchAll(/([^{}]+)\{([^{}]*)\}/g),
  ].map(([, selectors, body]) => ({
    selectors: selectors.split(",").map((selector) => selector.trim()),
    values: Object.fromEntries(
      [...body.matchAll(/--([\w-]+):\s*([^;]+);/g)].map(
        ([, name, value]) => [name, value] as const,
      ),
    ),
  }));
}

test("생성한 CSS 와 목록이 지금 팩 파일에서 만든 것과 같다", async () => {
  // 어긋나면 `pnpm theme-packs` 를 다시 돌린다. `pnpm test:node` 는 먼저 생성하므로 다른 파일이 덮거나 생성이 빠졌을 때 걸린다.
  const expected = renderThemePacks(await loadThemePacks());
  for (const [name, source] of Object.entries(expected))
    assert.equal(
      await readFile(new URL(name, GENERATED), "utf-8"),
      source,
      `${name} 이 팩 파일과 다르다`,
    );
  assert.deepEqual(
    (await readdir(GENERATED)).sort(),
    Object.keys(expected).sort(),
  );
});

test("생성한 CSS 가 팩마다 밝은 값과 어두운 값을 빠짐없이 그대로 선언한다", async () => {
  const packs = await loadThemePacks();
  const rules = readRules(
    await readFile(new URL("theme-packs.css", GENERATED), "utf-8"),
  );
  // 마지막 둘은 모든 팩에 함께 쓰는 투명도 줄이기 규칙이다.
  assert.equal(rules.length, packs.length * 2 + 2);
  packs.forEach((pack, index) => {
    const attribute = `[data-theme-pack="${pack.name}"]`;
    const [light, dark] = rules.slice(index * 2, index * 2 + 2);
    assert.deepEqual(light.selectors, [attribute]);
    assert.deepEqual(light.values, {
      ...pack.sizes,
      ...declaredMode(pack.light),
    });
    // 화면 전체가 어두울 때, 어두운 화면 안의 미리보기, 밝은 화면 안의 사진 보기다.
    assert.deepEqual(dark.selectors, [
      `.dark${attribute}`,
      `.dark ${attribute}`,
      `${attribute} .dark`,
    ]);
    assert.deepEqual(dark.values, declaredMode(pack.dark));
  });
});

test("투명도 줄이기 규칙이 팩의 규칙 뒤에서 같은 자리의 유리와 카드를 불투명하게 바꾼다", async () => {
  const css = await readFile(new URL("theme-packs.css", GENERATED), "utf-8");
  const [device, option] = readRules(css).slice(-2);
  const values = {
    card: "var(--card-solid)",
    "glass-opacity": "100%",
    "glass-filter": "none",
    "glass-reduced-border": "var(--input)",
  };
  assert.deepEqual(device.values, values);
  assert.deepEqual(option.values, values);
  // 팩의 어두운 값과 같은 세기의 선택자라야 뒤에 둔 규칙이 이긴다.
  assert.deepEqual(device.selectors, [
    "[data-theme-pack]",
    ".dark[data-theme-pack]",
    ".dark [data-theme-pack]",
    "[data-theme-pack] .dark",
  ]);
  assert.deepEqual(option.selectors, [
    '[data-transparency="reduced"][data-theme-pack]',
    '[data-transparency="reduced"] [data-theme-pack]',
    '[data-transparency="reduced"] .dark',
  ]);
  assert.match(
    css,
    /@media \(prefers-reduced-transparency: reduce\) \{\n\[data-theme-pack\],/,
  );
  // 기기 설정을 모르는 브라우저에서 유리가 사라지지 않게 켜는 쪽 조건은 쓰지 않는다.
  assert.doesNotMatch(css, /no-preference/);
});

test("비치는 유리는 뒤가 흰색일 때와 검정일 때를 모두 계산해 대비가 모자라면 알린다", async () => {
  const [base] = await loadThemePacks();
  const withGlass = (glass: string, opacity: string): ThemePack => ({
    ...base,
    light: { ...base.light, glass, "glass-opacity": opacity },
  });
  assert.deepEqual(lowContrast([withGlass("#ffffff", "98%")]), []);
  // 본문 글자의 밝기가 비친 면의 밝기 사이에 들면 뒤의 색에 따라 글자가 사라질 수 있다.
  const low = lowContrast([withGlass("#ffffff", "10%")]);
  assert.ok(
    low.includes(
      `${base.name} light: foreground / glass(비침) = 1.00 (기준 7)`,
    ),
    low.join("\n"),
  );
  // 불투명한 대체 면이 어두우면 비침과 상관없이 실패한다.
  const solid = lowContrast([withGlass(base.light.foreground, "100%")]);
  assert.ok(
    solid.includes(`${base.name} light: foreground / glass = 1.00 (기준 7)`),
    solid.join("\n"),
  );
});

test("화면 바탕은 물결의 색마다, 비치는 카드는 뒤가 흰색일 때와 검정일 때의 대비가 모자라면 알린다", async () => {
  const [base] = await loadThemePacks();
  const wave = lowContrast([
    { ...base, light: { ...base.light, "wave-2": base.light.foreground } },
  ]);
  assert.ok(
    wave.includes(`${base.name} light: foreground / wave-2 = 1.00 (기준 7)`),
    wave.join("\n"),
  );
  const card = lowContrast([
    { ...base, dark: { ...base.dark, "card-opacity": "10%" } },
  ]);
  assert.ok(
    card.includes(
      `${base.name} dark: muted-foreground / card(비침) = 1.00 (기준 4.5)`,
    ),
    card.join("\n"),
  );
});

test("모든 팩의 두 밝기에서 글자와 선이 제 바탕과 기준 대비를 넘는다", async () => {
  assert.deepEqual(lowContrast(await loadThemePacks()), []);
});

test("기본 팩이 팩 목록에 있다", async () => {
  const names = (await loadThemePacks()).map(({ name }) => name);
  assert.ok(names.includes(DEFAULT_THEME_PACK), names.join(", "));
});

test("팩 파일 하나만 더해도 고르는 목록과 CSS, 대비 검사에 나온다", async (t) => {
  const [base] = await loadThemePacks();
  const added: ThemePack = {
    ...base,
    name: "test-pack",
    label: "검사용",
    order: base.order - 1,
    dark: { ...base.dark, "muted-foreground": base.dark.background },
  };
  const { packs, css, list } = await generateWith(t, [base, added]);

  assert.deepEqual(list.THEME_PACKS, [
    { name: "test-pack", label: "검사용" },
    { name: base.name, label: base.label },
  ]);
  assert.match(css, /^\[data-theme-pack="test-pack"\] \{$/m);
  const low = lowContrast(packs);
  assert.ok(
    low.includes(
      "test-pack dark: muted-foreground / background = 1.00 (기준 4.5)",
    ),
    low.join("\n"),
  );
  assert.ok(
    low.every((line) => line.startsWith("test-pack dark: muted-foreground /")),
    low.join("\n"),
  );
});

test("값이 빠지거나 꼴이 틀린 팩은 파일과 값의 이름을 알리며 생성에 실패한다", async (t) => {
  const [base] = await loadThemePacks();
  const { card: _card, ...withoutCard } = base.dark;
  const broken = {
    ...base,
    sizes: { ...base.sizes, "text-size-sm": "14px" },
    light: {
      ...base.light,
      primary: "teal",
      glow: "#ffffff",
      "glass-opacity": "0.78",
    },
    dark: withoutCard,
  } as unknown as ThemePack;
  await assert.rejects(generateWith(t, [broken]), (error: Error) => {
    assert.deepEqual(error.message.split("\n"), [
      `${base.name}.ts: sizes.text-size-sm 값의 꼴이 틀리다: 14px`,
      `${base.name}.ts: light.primary 값의 꼴이 틀리다: teal`,
      `${base.name}.ts: light.glass-opacity 값의 꼴이 틀리다: 0.78`,
      `${base.name}.ts: light.glow 은 팩이 갖는 값이 아니다`,
      `${base.name}.ts: dark.card 값이 없다`,
    ]);
    return true;
  });
});

test("순서가 같은 팩이 둘이면 생성에 실패한다", async (t) => {
  const [base] = await loadThemePacks();
  await assert.rejects(
    generateWith(t, [base, { ...base, name: "test-pack" }]),
    /순서가 같은 팩이 있다/,
  );
});

/** 화면 코드와 `globals.css` 에서 따옴표로 묶은 팩의 이름과 팩의 속성을 찾는다. */
async function packUses(names: string[], webRoot = WEB_ROOT) {
  const quoted = new RegExp(`(["'\`])(?:${names.join("|")})\\1`, "g");
  const attribute = /data-theme-pack|dataset\.themePack/g;
  const files = [
    ...(await sourceFiles(webRoot)),
    join(webRoot, "src/app/globals.css"),
  ];
  const found: string[] = [];
  for (const file of files) {
    const path = relative(webRoot, file);
    if (path.startsWith(THEMES)) continue;
    const patterns = ATTRIBUTE_FILES.includes(path)
      ? [quoted]
      : [quoted, attribute];
    (await readFile(file, "utf-8")).split("\n").forEach((line, index) => {
      for (const pattern of patterns)
        for (const [match] of line.matchAll(pattern))
          found.push(`${path}:${index + 1} ${match}`);
    });
  }
  return found.sort();
}

async function packNames(): Promise<string[]> {
  return (await readdir(PACKS)).map((file) => file.replace(/\.ts$/, ""));
}

test("화면 코드와 globals.css 가 팩의 이름이나 속성을 보고 갈라지지 않는다", async () => {
  const found = await packUses(await packNames());
  assert.deepEqual(found, [], `팩에 따라 갈라지는 곳: ${found.join(", ")}`);
});

test("화면 코드가 팩의 이름이나 속성을 쓰면 파일과 줄을 알린다", async (t) => {
  const webRoot = await temporaryFolder(t);
  const files = {
    "src/app/layout.tsx":
      'const pack = "test-pack";\n<html data-theme-pack={pack} />;\n',
    "src/app/globals.css": '\n[data-theme-pack="test-pack"] {\n}\n',
    "src/themes/packs/test-pack.ts":
      'export const themePack = { name: "test-pack" };\n',
    "packages/shared/src/card.tsx":
      "export const own = pack === 'test-pack';\nroot.dataset.themePack;\n",
  };
  for (const [file, source] of Object.entries(files)) {
    await mkdir(dirname(join(webRoot, file)), { recursive: true });
    await writeFile(join(webRoot, file), source);
  }
  assert.deepEqual(await packUses(["test-pack"], webRoot), [
    "packages/shared/src/card.tsx:1 'test-pack'",
    "packages/shared/src/card.tsx:2 dataset.themePack",
    'src/app/globals.css:2 "test-pack"',
    "src/app/globals.css:2 data-theme-pack",
    'src/app/layout.tsx:1 "test-pack"',
  ]);
});
