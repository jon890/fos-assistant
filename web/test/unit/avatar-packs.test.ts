import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, relative } from "node:path";
import test, { type TestContext } from "node:test";
import { pathToFileURL } from "node:url";
import {
  generateAvatarPacks,
  loadAvatarPacks,
} from "../../scripts/generate-avatar-packs.mts";
import {
  knownAvatarPack,
  shownAvatarPack,
} from "../../src/avatars/avatar-choice.ts";
import type { AvatarPack } from "../../src/avatars/avatar-pack.ts";
import { DEFAULT_AVATAR_PACK } from "../../src/avatars/default-avatar-pack.ts";
import { sourceFiles, WEB_ROOT } from "./source-scan.ts";

/** 비서 아바타 팩의 목록과 생성기를 본다(docs/features/chat/assistant-avatars/design.md 의 「팩」). 그린 그림은 avatar-packs.spec.ts 가 본다. */

/** 팩 폴더와 기본 팩의 이름, 생성한 목록을 두는 폴더다. 여기에서만 팩의 이름을 쓴다. */
const AVATARS = "src/avatars/";

const FILES = {
  "figure.tsx": "export function Figure() { return null; }\n",
  "figure.css": "",
};

function pack(values: Partial<AvatarPack> = {}): AvatarPack {
  return {
    name: "sample",
    label: "견본",
    description: "검사에만 쓰는 팩이에요",
    order: 1,
    ...values,
  };
}

function directoryUrl(path: string): URL {
  return new URL(`${pathToFileURL(path).href}/`);
}

/** 시험용 팩을 임시 폴더에 둔다. 화면이 읽는 폴더에는 넣지 않는다. */
async function packFolder(
  t: TestContext,
  packs: AvatarPack[],
  files: Record<string, string> = FILES,
): Promise<URL> {
  const root = await mkdtemp(join(tmpdir(), "avatar-packs-"));
  t.after(() => rm(root, { recursive: true, force: true }));
  for (const value of packs) {
    const home = join(root, value.name);
    await mkdir(home, { recursive: true });
    for (const [name, source] of Object.entries({
      ...files,
      "pack.ts": `export const avatarPack = ${JSON.stringify(value)};\n`,
    }))
      await writeFile(join(home, name), source);
  }
  return directoryUrl(root);
}

test("팩 폴더를 더하면 공용 파일을 고치지 않아도 목록, 그림, 스타일에 순서대로 들어간다", async (t) => {
  const packs = await packFolder(t, [
    pack({ name: "second-one", label: "둘째", order: 7 }),
    pack({ name: "first-one", label: "첫째", order: 3 }),
  ]);
  const output = join(
    await mkdtemp(join(tmpdir(), "avatar-packs-output-")),
    "generated",
  );
  t.after(() => rm(join(output, ".."), { recursive: true, force: true }));
  await generateAvatarPacks(packs, directoryUrl(output));

  const list = (await import(
    pathToFileURL(join(output, "avatar-packs.ts")).href
  )) as { AVATAR_PACKS: Omit<AvatarPack, "order">[] };
  assert.deepEqual(list.AVATAR_PACKS, [
    {
      name: "first-one",
      label: "첫째",
      description: "검사에만 쓰는 팩이에요",
    },
    {
      name: "second-one",
      label: "둘째",
      description: "검사에만 쓰는 팩이에요",
    },
  ]);
  const css = await readFile(join(output, "avatar-packs.css"), "utf8");
  assert.deepEqual(
    [...css.matchAll(/@import "(.+)";/g)].map(([, file]) => file),
    ["../packs/first-one/figure.css", "../packs/second-one/figure.css"],
  );
  const figures = await readFile(join(output, "avatar-figures.ts"), "utf8");
  for (const [index, name] of ["first-one", "second-one"].entries()) {
    assert.ok(figures.includes(`Figure${index} } from "../packs/${name}/`));
    assert.ok(figures.includes(`"${name}": Figure${index},`));
  }
});

test("값이나 파일이 빠졌거나 저장할 수 없는 이름의 팩은 폴더와 까닭을 알리며 실패한다", async (t) => {
  const cases: [AvatarPack[], Record<string, string>, RegExp][] = [
    [[pack({ name: "Upper" })], FILES, /Upper: 이름의 꼴이 틀리다/],
    [[pack({ label: "" })], FILES, /sample: 보이는 이름이 없다/],
    [[pack({ description: "" })], FILES, /sample: 한 줄 소개가 없다/],
    [[pack({ order: 1.5 })], FILES, /sample: 순서가 정수가 아니다/],
    [[pack(), pack({ name: "other" })], FILES, /순서가 같은 팩이 있다: 1, 1/],
    [
      [pack()],
      { "figure.tsx": FILES["figure.tsx"] },
      /sample: figure\.css 파일이 없다/,
    ],
    [[], FILES, /아바타 팩이 없다/],
  ];
  for (const [packs, files, reason] of cases)
    await assert.rejects(
      loadAvatarPacks(await packFolder(t, packs, files)),
      reason,
    );
});

test("고른 적이 없거나 목록에 없는 이름이면 기본 팩이고, 목록에 있으면 고른 팩이다", async () => {
  const names = (await loadAvatarPacks()).map(({ name }) => name);
  assert.ok(names.includes(DEFAULT_AVATAR_PACK));
  for (const name of names) {
    assert.equal(knownAvatarPack(name), name);
    assert.equal(shownAvatarPack(name), name);
  }
  for (const account of [null, undefined, "gone-pack", ""]) {
    assert.equal(knownAvatarPack(account), null);
    assert.equal(shownAvatarPack(account), DEFAULT_AVATAR_PACK);
  }
});

/** 인형 모습 팩이 함께 쓰는 그림의 이름이다. 폴더, 변수, 움직임과 바깥 `g` 의 class 가 모두 이 이름이다. */
const PLUSH = "plush";

test("팩의 스타일은 자기 그림과 자기 이름만 쓰고, 정한 색은 두 밝기에 모두 있다", async () => {
  // 모든 팩의 스타일이 한 화면에 함께 있어, 이름이 겹치거나 그림 밖을 고르면 다른 팩과 화면이 바뀐다.
  const styles = [
    ...(await loadAvatarPacks()).map(({ name }) => ({
      name,
      file: `packs/${name}/figure.css`,
      own: new RegExp(`\\[data-avatar-pack="${name}"\\]`),
    })),
    {
      name: PLUSH,
      file: `${PLUSH}/${PLUSH}.css`,
      own: new RegExp(`\\.${PLUSH}(?:-floating)? |^(?:\\.dark )?\\.${PLUSH}$`),
    },
  ];
  for (const { name, file, own } of styles) {
    const css = (await readFile(join(WEB_ROOT, AVATARS, file), "utf8")).replace(
      /\/\*[\s\S]*?\*\//g,
      "",
    );
    const tokens = (selector: string) =>
      [
        ...(css
          .match(new RegExp(`^${selector} \\{([^}]*)\\}`, "m"))?.[1]
          .matchAll(/--([\w-]+):/g) ?? []),
      ].map(([, token]) => token);
    assert.deepEqual(tokens("\\.dark"), tokens(":root"), `${name} 의 색`);

    const names = [
      ...[...css.matchAll(/--([\w-]+):/g)].map(([, token]) => token),
      ...[...css.matchAll(/@keyframes ([\w-]+)/g)].map(([, frame]) => frame),
    ];
    assert.deepEqual(
      names.filter((value) => !value.startsWith(`${name}-`)),
      [],
      `${name} 의 이름으로 시작하지 않는 변수나 움직임`,
    );

    const selectors = css
      .replace(/@keyframes [\w-]+ \{(?:[^{}]*\{[^}]*\})*\s*\}/g, "")
      .replace(/@container [^{]*\{/g, "")
      .split("}")
      .flatMap((rule) => rule.split("{")[0].split(/,(?![^[]*\])/))
      .map((selector) => selector.trim())
      .filter(Boolean);
    assert.deepEqual(
      selectors.filter(
        (selector) =>
          ![":root", ".dark"].includes(selector) && !own.test(selector),
      ),
      [],
      `${name} 의 그림 밖을 고르는 규칙`,
    );
  }
});

test("화면 코드는 팩의 이름을 보고 갈라지거나 팩 하나의 그림을 바로 쓰지 않는다", async () => {
  const names = (await loadAvatarPacks()).map(({ name }) => name);
  const literal = new RegExp(
    `["'\`](?:${names.join("|")})["'\`]|avatars/packs/`,
  );
  const found: string[] = [];
  for (const file of await sourceFiles(WEB_ROOT)) {
    const path = relative(WEB_ROOT, file);
    if (path.startsWith(AVATARS)) continue;
    if (literal.test(await readFile(file, "utf8"))) found.push(path);
  }
  assert.deepEqual(found, []);
});
