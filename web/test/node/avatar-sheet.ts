import { existsSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { createElement, type ComponentType, type ReactNode } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import ts from "../../node_modules/typescript/lib/typescript.js";
import type { AvatarFigureProps } from "../../packages/shared/src/components/agent/avatar-canvas.tsx";
import type { AgentColor } from "../../packages/shared/src/lib/agent-badge.ts";
import type {
  AvatarMood,
  AvatarMotion,
} from "../../packages/shared/src/lib/avatar-look.ts";
import { loadAvatarPacks } from "../../scripts/generate-avatar-packs.mts";
import {
  loadThemePacks,
  renderThemePacks,
} from "../../scripts/generate-theme-packs.mts";

/**
 * 아바타 팩의 그림과 스타일을 서버 없이 그대로 그린다(docs/features/chat/assistant-avatars/design.md 의 「검사」).
 * Node 는 TSX 를 읽지 못해 화면 코드를 CommonJS 로 바꿔 부른다. 바꾸는 것은 문법뿐이고 부품은 화면이 쓰는 것 그대로다.
 */

const WEB = join(import.meta.dirname, "../..");
const webRequire = createRequire(join(WEB, "package.json"));
const loaded = new Map<string, Record<string, unknown>>();

function sourceFile(from: string, name: string): string | undefined {
  const bases = name.startsWith("@/")
    ? [
        join(WEB, "src", name.slice(2)),
        join(WEB, "packages/shared/src", name.slice(2)),
      ]
    : name.startsWith("@fos/")
      ? [join(WEB, name.replace(/^@fos\/(admin|shared)\//, "packages/$1/src/"))]
      : name.startsWith(".")
        ? [join(dirname(from), name)]
        : [];
  return bases
    .flatMap((base) => [base, `${base}.tsx`, `${base}.ts`])
    .find((file) => /\.tsx?$/.test(file) && existsSync(file));
}

/** 화면 코드 한 파일을 그것이 부르는 파일과 함께 읽어 내보내는 값을 돌려준다. `stubs` 는 이름으로 바꿔 넣을 모듈이다. */
export function loadScreenModule<T>(
  file: string,
  stubs: Record<string, unknown> = {},
): T {
  const cached = loaded.get(file);
  if (cached) return cached as T;
  const module = { exports: {} as Record<string, unknown> };
  loaded.set(file, module.exports);
  const { outputText } = ts.transpileModule(readFileSync(file, "utf8"), {
    // 이름이 없으면 `.ts` 의 `<T>(…)` 도 JSX 로 읽는다.
    fileName: file,
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
      jsx: ts.JsxEmit.ReactJSX,
    },
  });
  const load = (name: string) => {
    if (name in stubs) return stubs[name];
    const source = sourceFile(file, name);
    return source ? loadScreenModule(source, stubs) : webRequire(name);
  };
  new Function("module", "exports", "require", outputText)(
    module,
    module.exports,
    load,
  );
  return module.exports as T;
}

/**
 * 그림이 구분하는 상태의 목록이다. Playwright 검사는 `avatar-look.ts` 를 바로 가져오지 않고 이것을 부른다.
 * 바로 가져오면 화면 코드(`tool-label.ts`)를 다른 방식으로 읽는 검사와 한 번에 돌 때 모듈을 읽지 못해 전체가 실패한다.
 */
export function avatarMoods(): readonly AvatarMood[] {
  return loadScreenModule<{ AVATAR_MOODS: readonly AvatarMood[] }>(
    join(WEB, "packages/shared/src/lib/avatar-look.ts"),
  ).AVATAR_MOODS;
}

export type SheetPack = {
  name: string;
  label: string;
  Figure: ComponentType<AvatarFigureProps>;
  css: string;
};

/** 목록에 있는 모든 팩이다. 팩의 수나 이름을 검사에 적지 않게 폴더에서 읽는다. */
export async function sheetPacks(): Promise<SheetPack[]> {
  return (await loadAvatarPacks()).map(({ name, label }) => {
    const home = join(WEB, "src/avatars/packs", name);
    return {
      name,
      label,
      Figure: loadScreenModule<Pick<SheetPack, "Figure">>(
        join(home, "figure.tsx"),
      ).Figure,
      css: readFileSync(join(home, "figure.css"), "utf8"),
    };
  });
}

export type SheetCell = {
  mood: AvatarMood;
  motion: AvatarMotion;
  /** 놓이는 자리의 크기(px)다. */
  size: number;
  /** 전문 에이전트의 색이다. 없으면 기본 비서다. */
  color?: AgentColor;
  /** 비서의 이름이다. 이름마다 다른 모습을 그리는 팩만 달라진다. 없으면 이름을 짓기 전이다 */
  name?: string;
};

/**
 * 팩 하나의 그림을 실제 `AgentAvatar` 로 한 장에 늘어놓은 문서다. 칸마다 `data-cell` 에 순서를 단다.
 *
 * <p>`globals.css` 는 Tailwind 를 거치지 않고 넣는다. 브라우저가 모르는 규칙(`@theme`, `@utility`)만 버려지고, 그림이 쓰는
 * 색, 상자, 움직임 줄이기 규칙은 그대로 듣는다.
 */
export async function avatarSheet(
  pack: SheetPack,
  cells: readonly SheetCell[],
  { dark = false, themePack }: { dark?: boolean; themePack: string },
): Promise<string> {
  const agent = join(WEB, "packages/shared/src/components/agent");
  const { AgentAvatar } = loadScreenModule<{
    AgentAvatar: ComponentType<Record<string, unknown>>;
  }>(join(agent, "agent-avatar.tsx"));
  const { AvatarFigureProvider } = loadScreenModule<{
    AvatarFigureProvider: ComponentType<{
      value: SheetPack["Figure"];
      children: ReactNode;
    }>;
  }>(join(agent, "avatar-figure.tsx"));
  const body = renderToStaticMarkup(
    createElement(
      AvatarFigureProvider,
      { value: pack.Figure },
      cells.map(({ mood, motion, size, color, name = "" }, index) =>
        createElement(
          "div",
          {
            key: index,
            "data-cell": index,
            style: { width: size, height: size, margin: size / 4 },
          },
          createElement(AgentAvatar, {
            agent: {
              name,
              code: "sheet",
              color: color ?? null,
              icon: null,
            },
            primary: color === undefined,
            mood,
            motion,
            className: "size-full",
          }),
        ),
      ),
    ),
  );
  const css = [
    renderThemePacks(await loadThemePacks())["theme-packs.css"],
    // 인형 모습 팩이 함께 쓰는 스타일이다. 화면처럼 어느 팩에나 함께 둔다.
    readFileSync(join(WEB, "src/avatars/plush/plush.css"), "utf8"),
    pack.css,
    readFileSync(join(WEB, "src/app/globals.css"), "utf8").replace(
      /^@import .*$/gm,
      "",
    ),
    "body { margin: 0; display: flex; flex-wrap: wrap; background: var(--background); }",
    ".size-full { width: 100%; height: 100%; }",
  ].join("\n");
  return `<!doctype html><html class="${dark ? "dark" : ""}" data-theme-pack="${themePack}"><head><style>${css}</style></head><body>${body}</body></html>`;
}
