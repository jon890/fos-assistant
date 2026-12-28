import { readdirSync } from "node:fs";
import { join } from "node:path";
import { expect, type Page, test } from "@playwright/test";
import { loadThemePacks } from "../../scripts/generate-theme-packs.mts";
import { AGENT_COLORS } from "../../packages/shared/src/lib/agent-badge.ts";
import type { AvatarMotion } from "../../packages/shared/src/lib/avatar-look.ts";
import {
  avatarMoods,
  avatarSheet,
  type SheetCell,
  type SheetPack,
  sheetPacks,
} from "../node/avatar-sheet.ts";

// 목록에 있는 모든 아바타 팩이 지켜야 할 것을 그린 그림으로 본다(docs/features/chat/assistant-avatars/design.md 의 「검사」).
// 팩을 폴더에서 읽으므로 팩을 더해도 여기를 고치지 않는다.

/** 상태가 다른 두 그림에서 밝기가 뚜렷이(대비 1.5 이상) 다른 점의 가장 작은 비율이다. 젤리는 0.03 이다. */
const MIN_DIFFERENCE = 0.02;
/** 가운데에서 바깥으로 그은 선 가운데 바탕과 대비가 1.5 이상인 점을 만나야 하는 비율이다. 젤리는 거의 1 이다. */
const MIN_OUTLINE = 0.9;
/** 결과 줄의 가장 작은 자리와 위 막대의 자리다. */
const SMALL = [20, 28];
const BRIGHTNESS = [
  { dark: false, label: "밝게" },
  { dark: true, label: "어둡게" },
];
/** 기본 비서와 색마다의 전문 에이전트다. */
const COLORS = [undefined, ...AGENT_COLORS];
const AVATAR_MOODS = avatarMoods();
/** 이름마다 다른 모습을 그리는 팩에서 볼 이름이다. 몸의 꼴이 서로 다른 것으로 골랐다. */
const NAMES = ["달", "보리", "Mori", "하루", "42"];

test.use({ deviceScaleFactor: 2 });

/** 색마다 일곱 상태를 이어 놓은 칸이다. */
function stillCells(size: number): SheetCell[] {
  return COLORS.flatMap((color) =>
    AVATAR_MOODS.map((mood) => ({ mood, motion: "still", size, color })),
  );
}

type Measure = {
  /** 이 칸과 같은 색의 뒤 칸마다 밝기가 뚜렷이 다른 점의 비율이다. */
  differences: { left: number; right: number; share: number }[];
  /** 칸마다 가운데에서 바깥으로 그은 선 가운데 바탕과 구분되는 점을 만난 선의 비율이다. */
  outlines: number[];
};

/** 화면을 찍어 칸마다의 점을 읽는다. 색을 빼고 밝기만 보므로 색으로만 다른 그림은 같은 그림으로 센다. */
async function measure(page: Page): Promise<Measure> {
  const shot = await page.screenshot({ fullPage: true });
  return page.evaluate(
    async ({ source, group }) => {
      const image = await createImageBitmap(await (await fetch(source)).blob());
      const canvas = new OffscreenCanvas(image.width, image.height);
      const context = canvas.getContext("2d", { willReadFrequently: true })!;
      context.drawImage(image, 0, 0);
      const linear = (value: number) =>
        value <= 10 ? value / 3294.6 : ((value / 255 + 0.055) / 1.055) ** 2.4;
      const contrast = (left: number, right: number) =>
        (Math.max(left, right) + 0.05) / (Math.min(left, right) + 0.05);
      const scale = window.devicePixelRatio;
      const cells = [...document.querySelectorAll("[data-cell]")].map(
        (cell) => {
          const box = cell.getBoundingClientRect();
          // 소품이 상자 밖으로 조금 나가므로 여백의 절반까지 함께 본다.
          const pad = box.width / 8;
          const side = Math.round((box.width + pad * 2) * scale);
          const { data } = context.getImageData(
            Math.round((box.x + window.scrollX - pad) * scale),
            Math.round((box.y + window.scrollY - pad) * scale),
            side,
            side,
          );
          const light = Array.from(
            { length: side * side },
            (_, at) =>
              0.2126 * linear(data[at * 4]) +
              0.7152 * linear(data[at * 4 + 1]) +
              0.0722 * linear(data[at * 4 + 2]),
          );
          return { side, light };
        },
      );
      const differences = cells.flatMap(({ light }, left) =>
        cells
          .map((other, right) => ({ other, right }))
          .filter(
            ({ right }) =>
              right > left &&
              Math.floor(right / group) === Math.floor(left / group),
          )
          .map(({ other, right }) => ({
            left,
            right,
            share:
              light.filter(
                (value, at) => contrast(value, other.light[at]) >= 1.5,
              ).length / light.length,
          })),
      );
      const rays = 72;
      const outlines = cells.map(({ side, light }) => {
        const meets = (ray: number) => {
          const angle = (ray / rays) * 2 * Math.PI;
          for (let far = side / 2 - 1; far > side / 6; far -= 0.5) {
            const x = Math.round(side / 2 + Math.cos(angle) * far);
            const y = Math.round(side / 2 + Math.sin(angle) * far);
            // 칸의 모서리는 늘 바탕이다.
            if (contrast(light[y * side + x], light[0]) >= 1.5) return true;
          }
          return false;
        };
        return (
          Array.from({ length: rays }, (_, ray) => meets(ray)).filter(Boolean)
            .length / rays
        );
      });
      return { differences, outlines };
    },
    {
      source: `data:image/png;base64,${shot.toString("base64")}`,
      group: AVATAR_MOODS.length,
    },
  );
}

function nameOf(cell: SheetCell): string {
  return `${cell.color ?? "기본"} ${cell.mood} ${cell.size}px`;
}

/** 칸마다 도는 움직임의 수다. */
function animations(page: Page): Promise<number[]> {
  return page
    .locator("[data-cell] svg")
    .evaluateAll((figures) =>
      figures.map((figure) => figure.getAnimations({ subtree: true }).length),
    );
}

/** 팩 폴더의 이름이다. 테스트를 늘어놓을 때 이름이 바로 필요해 폴더만 읽는다. 값은 테스트 안에서 `sheetPacks` 로 읽는다. */
const PACK_NAMES = readdirSync(
  join(import.meta.dirname, "../../src/avatars/packs"),
  { withFileTypes: true },
)
  .filter((entry) => entry.isDirectory())
  .map(({ name }) => name);

/** 팩마다 테스트 하나를 만든다. 팩이 늘어도 한 테스트의 시간이 늘지 않고 나란히 돈다. */
function eachPack(
  title: string,
  check: (page: Page, pack: SheetPack) => Promise<void>,
) {
  for (const name of PACK_NAMES)
    test(`${name} 팩은 ${title}`, async ({ page }) => {
      const pack = (await sheetPacks()).find((found) => found.name === name);
      await check(page, pack!);
    });
}

eachPack(
  "멈춘 그림에서 일곱 상태가 색 없이도 서로 다르다",
  async (page, pack) => {
    const [theme] = await loadThemePacks();
    for (const { dark, label } of BRIGHTNESS)
      for (const size of SMALL) {
        const cells = stillCells(size);
        await page.setContent(
          await avatarSheet(pack, cells, { dark, themePack: theme.name }),
        );
        const { differences } = await measure(page);
        const same = differences
          .filter(({ share }) => share < MIN_DIFFERENCE)
          .map(
            ({ left, right, share }) =>
              `${nameOf(cells[left])} 와 ${cells[right].mood}: ${share.toFixed(3)}`,
          );
        expect(same, `${pack.name} ${label}`).toEqual([]);
      }
  },
);

eachPack(
  "이름이 달라져도 일곱 상태가 색 없이 서로 다르다",
  async (page, pack) => {
    const [theme] = await loadThemePacks();
    const cells = NAMES.flatMap((name) =>
      AVATAR_MOODS.map((mood): SheetCell => ({
        mood,
        motion: "still",
        size: 20,
        name,
      })),
    );
    const sheet = (dark: boolean, shown = cells) =>
      avatarSheet(pack, shown, { dark, themePack: theme.name });
    const unnamed = cells.map((cell) => ({ ...cell, name: undefined }));
    // 이름을 보지 않는 팩은 위의 검사가 이미 같은 그림을 보았다.
    if ((await sheet(false)) === (await sheet(false, unnamed))) return;
    for (const { dark, label } of BRIGHTNESS) {
      await page.setContent(await sheet(dark));
      const { differences } = await measure(page);
      const same = differences
        .filter(({ share }) => share < MIN_DIFFERENCE)
        .map(
          ({ left, right, share }) =>
            `${cells[left].name} ${cells[left].mood} 와 ${cells[right].mood}: ${share.toFixed(3)}`,
        );
      expect(same, `${pack.name} ${label}`).toEqual([]);
    }
  },
);

eachPack(
  "어느 테마의 두 밝기에서도 윤곽이 바탕과 구분된다",
  async (page, pack) => {
    const cells = stillCells(28);
    const themes = await loadThemePacks();
    for (const theme of themes)
      for (const { dark, label } of BRIGHTNESS) {
        await page.setContent(
          await avatarSheet(pack, cells, { dark, themePack: theme.name }),
        );
        const { outlines } = await measure(page);
        const hidden = cells
          .map((cell, index) => ({ cell, share: outlines[index] }))
          .filter(({ share }) => share < MIN_OUTLINE)
          .map(({ cell, share }) => `${nameOf(cell)}: ${share.toFixed(2)}`);
        expect(hidden, `${pack.name} ${theme.name} ${label}`).toEqual([]);
      }
  },
);

eachPack(
  "도는 상태마다 움직이고, 멈춘 그림과 움직임 줄이기에서는 움직이지 않는다",
  async (page, pack) => {
    const [theme] = await loadThemePacks();
    const moving: SheetCell[] = [
      ...AVATAR_MOODS.map((mood) => ({ mood, motion: "loop" as const })),
      { mood: "idle" as const, motion: "blink" as const },
      { mood: "done" as const, motion: "once" as const },
      { mood: "failed" as const, motion: "once" as const },
    ].map((cell) => ({ ...cell, size: 48 }));
    const still = moving.map((cell) => ({
      ...cell,
      motion: "still" as AvatarMotion,
    }));
    const open = async (cells: SheetCell[]) =>
      page.setContent(
        await avatarSheet(pack, cells, { themePack: theme.name }),
      );

    await page.emulateMedia({ reducedMotion: "no-preference" });
    await open(moving);
    const stopped = (await animations(page))
      .map((count, index) => ({ count, cell: moving[index] }))
      .filter(({ count }) => count === 0)
      .map(({ cell }) => `${cell.mood} ${cell.motion}`);
    expect(stopped, `${pack.name} 의 움직이지 않는 상태`).toEqual([]);
    await open(still);
    expect(new Set(await animations(page)), pack.name).toEqual(new Set([0]));

    await page.emulateMedia({ reducedMotion: "reduce" });
    await open(moving);
    expect(new Set(await animations(page)), pack.name).toEqual(new Set([0]));
  },
);
