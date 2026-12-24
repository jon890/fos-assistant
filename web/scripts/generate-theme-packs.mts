import { mkdir, readdir } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import {
  PACK_CARD,
  PACK_COLORS,
  type PackGlass,
  PACK_SHADOWS,
  PACK_SIZES,
  PACK_WAVES,
  type ThemePack,
  type ThemePackMode,
} from "../src/themes/theme-pack.ts";
import { writeGenerated } from "./write-generated.mts";

/**
 * `web/src/themes/packs/` 의 팩 파일을 읽어 CSS 변수와 고르는 목록을 만든다.
 *
 * <p>팩 파일 하나를 더하면 CSS 와 목록에 함께 들어간다. 결과는 커밋하지 않고 개발 서버, 빌드, 타입 검사, 단위 테스트 전에
 * 만든다. 개발 서버를 띄운 채 팩을 고쳤으면 `pnpm theme-packs` 를 다시 돌린다.
 */

const PACKS = new URL("../src/themes/packs/", import.meta.url);
export const GENERATED = new URL("../src/themes/generated/", import.meta.url);
const HEADER = "테마 팩 파일에서 만든 파일이다. 직접 고치지 않는다.";

/** 팩 이름의 꼴이다. 계정에 저장할 이름이라 서버가 받을 꼴과 같다(ui-redesign 설계 "저장 API"). */
const NAME = /^[a-z0-9-]{1,32}$/;
const HEX = /^#[\da-f]{6}$/i;
const REM = /^\d+(?:\.\d+)?rem$/;
/** 값 하나로 끝나야 한다. 세미콜론이나 중괄호가 들면 뒤의 선언과 규칙이 깨진다. */
const PLAIN_VALUE = /^[^;{}]+$/;
const OPACITY = /^(?:100|\d{1,2})%$/;
/** 유리의 값마다의 꼴이다. 대비 검사가 색과 불투명도를 읽어 계산하므로 정해진 꼴만 받는다. */
const GLASS: Record<PackGlass, RegExp> = {
  glass: HEX,
  "glass-opacity": OPACITY,
  "glass-filter": /^(?:none|blur\(\d+px\)(?: saturate\(\d(?:\.\d+)?\))?)$/,
  "glass-border": PLAIN_VALUE,
};

/** 있어야 할 값이 빠졌거나 목록에 없는 값이 있거나 꼴이 틀리면 까닭을 돌려준다. */
function valueProblems(
  place: string,
  values: Record<string, unknown> | undefined,
  patterns: Record<string, RegExp>,
): string[] {
  const names = Object.keys(patterns);
  return [
    ...names.flatMap((name) => {
      const value = values?.[name];
      if (value === undefined) return [`${place}.${name} 값이 없다`];
      return typeof value === "string" && patterns[name].test(value)
        ? []
        : [`${place}.${name} 값의 꼴이 틀리다: ${value}`];
    }),
    ...Object.keys(values ?? {})
      .filter((name) => !names.includes(name))
      .map((name) => `${place}.${name} 은 팩이 갖는 값이 아니다`),
  ];
}

function patternsOf(names: readonly string[], pattern: RegExp) {
  return Object.fromEntries(names.map((name) => [name, pattern]));
}

function packProblems(pack: ThemePack, fileName: string): string[] {
  const mode = {
    ...patternsOf(PACK_COLORS, HEX),
    ...patternsOf(PACK_WAVES, HEX),
    ...patternsOf(PACK_CARD, OPACITY),
    ...patternsOf(PACK_SHADOWS, PLAIN_VALUE),
    ...GLASS,
  };
  return [
    ...(NAME.test(pack.name) ? [] : [`이름의 꼴이 틀리다: ${pack.name}`]),
    ...(fileName === `${pack.name}.ts`
      ? []
      : [`이름(${pack.name})이 파일 이름과 다르다`]),
    ...(pack.label ? [] : ["보이는 이름이 없다"]),
    ...(Number.isInteger(pack.order) ? [] : ["순서가 정수가 아니다"]),
    ...valueProblems("sizes", pack.sizes, patternsOf(PACK_SIZES, REM)),
    ...valueProblems("light", pack.light, mode),
    ...valueProblems("dark", pack.dark, mode),
  ];
}

/** 팩 파일을 모두 읽어 고르는 순서대로 돌려준다. 값이 빠지거나 틀린 팩이 있으면 파일과 값을 알리며 실패한다. */
export async function loadThemePacks(directory = PACKS): Promise<ThemePack[]> {
  const files = (await readdir(directory)).filter((name) =>
    name.endsWith(".ts"),
  );
  if (files.length === 0)
    throw new Error(`테마 팩이 없다: ${fileURLToPath(directory)}`);
  const entries = await Promise.all(
    files.map(async (file) => {
      const loaded = (await import(new URL(file, directory).href)) as {
        themePack?: ThemePack;
      };
      return { file, pack: loaded.themePack };
    }),
  );
  const problems = entries.flatMap(({ file, pack }) =>
    (pack ? packProblems(pack, file) : ["`themePack` 을 내보내지 않는다"]).map(
      (problem) => `${file}: ${problem}`,
    ),
  );
  const packs = entries.flatMap(({ pack }) => (pack ? [pack] : []));
  const orders = packs.map(({ order }) => order);
  if (new Set(orders).size !== orders.length)
    problems.push(`순서가 같은 팩이 있다: ${orders.join(", ")}`);
  if (problems.length > 0) throw new Error(problems.join("\n"));
  return packs.sort((left, right) => left.order - right.order);
}

function rule(selectors: string[], values: Record<string, string>): string {
  const lines = Object.entries(values).map(
    ([name, value]) => `  --${name}: ${value};`,
  );
  return `${selectors.join(",\n")} {\n${lines.join("\n")}\n}\n`;
}

/**
 * 한 밝기의 선언이다. 카드의 색에 불투명도를 주고, 투명도를 줄일 때 쓸 원래 색을 `card-solid` 로 함께 둔다. 비치지 않는 팩은
 * `card` 를 적은 그대로 둔다.
 */
function modeValues(mode: ThemePackMode): Record<string, string> {
  const { card, "card-opacity": opacity, ...rest } = mode;
  const channels = [1, 3, 5].map((at) =>
    Number.parseInt(card.slice(at, at + 2), 16),
  );
  return {
    ...rest,
    card: opacity === "100%" ? card : `rgb(${channels.join(" ")} / ${opacity})`,
    "card-solid": card,
  };
}

/**
 * 팩 하나의 CSS 다. 팩의 속성을 단 요소에 선언해 `<html>` 과 고르는 화면의 미리보기가 같은 규칙을 쓴다.
 *
 * <p>어두운 값의 선택자는 차례로 `<html>` 이 어두울 때, 어두운 화면 안의 미리보기, 밝은 화면 안의 어두운 자리(사진 보기)다.
 */
function packCss({ name, sizes, light, dark }: ThemePack): string {
  const pack = `[data-theme-pack="${name}"]`;
  return [
    rule([pack], { ...sizes, ...modeValues(light) }),
    rule([`.dark${pack}`, `.dark ${pack}`, `${pack} .dark`], modeValues(dark)),
  ].join("\n");
}

/**
 * 투명도를 줄일 때의 유리와 카드다. 불투명한 면을 쓰고 유리에는 또렷한 테두리를 둔다. 기기의 설정과 `<html>` 의 `data-transparency="reduced"`
 * 가운데 하나라도 켜지면 줄인다.
 *
 * <p>모든 팩에 같으므로 한 번만 만든다. 팩의 값을 덮어야 해서 팩과 같은 선택자를 쓰고 팩의 규칙 뒤에 둔다. 기기의 설정은
 * 끄는 쪽(`reduce`)만 본다. 이 설정을 모르는 브라우저에서도 유리가 보여야 하기 때문이다.
 */
function reducedTransparencyCss(): string {
  const pack = "[data-theme-pack]";
  const reduced = '[data-transparency="reduced"]';
  const values = {
    card: "var(--card-solid)",
    "glass-opacity": "100%",
    "glass-filter": "none",
    "glass-reduced-border": "var(--input)",
  };
  return [
    `@media (prefers-reduced-transparency: reduce) {\n${rule([pack, `.dark${pack}`, `.dark ${pack}`, `${pack} .dark`], values)}}\n`,
    rule(
      [`${reduced}${pack}`, `${reduced} ${pack}`, `${reduced} .dark`],
      values,
    ),
  ].join("\n");
}

/** 생성할 파일의 이름과 내용이다. */
export function renderThemePacks(packs: ThemePack[]): Record<string, string> {
  const list = packs.map(({ name, label }) => ({ name, label }));
  return {
    "theme-packs.css": `/* ${HEADER} */\n${[...packs.map(packCss), reducedTransparencyCss()].join("\n")}`,
    "theme-packs.ts": `// ${HEADER}\nexport const THEME_PACKS = ${JSON.stringify(list, null, 2)} as const;\n\nexport type ThemePackName = (typeof THEME_PACKS)[number]["name"];\n`,
  };
}

export async function generateThemePacks(packs = PACKS, output = GENERATED) {
  const files = renderThemePacks(await loadThemePacks(packs));
  await mkdir(output, { recursive: true });
  await Promise.all(
    Object.entries(files).map(([name, source]) =>
      writeGenerated(output, name, source),
    ),
  );
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href)
  await generateThemePacks();
