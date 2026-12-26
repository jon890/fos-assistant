import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadAvatarPacks } from "../../scripts/generate-avatar-packs.mts";
import { loadScreenModule } from "./avatar-sheet.ts";
import { visibleText } from "./screen-html.ts";

/**
 * 고른 팩의 그림이 화면 틀 아래 모든 자리에 가는지, 「화면 모양」 이 실제 목록의 팩을 모두 보이는지 팩마다 그려 본다
 * (docs/features/chat/assistant-avatars/README.md). 계정에 남는 것과 새로 연 화면은 assistant-avatars.spec.ts 가 팩 하나로 본다.
 */

const WEB = join(import.meta.dirname, "../..");
const { AppearanceProvider } = loadScreenModule<{
  AppearanceProvider: ComponentType<Record<string, unknown>>;
}>(join(WEB, "src/components/shell/appearance.tsx"));
const { AppearanceSettings } = loadScreenModule<{
  AppearanceSettings: ComponentType;
}>(join(WEB, "src/components/settings/appearance-settings.tsx"));
const { AgentAvatar } = loadScreenModule<{
  AgentAvatar: ComponentType<Record<string, unknown>>;
}>(join(WEB, "packages/shared/src/components/agent/agent-avatar.tsx"));

/** 계정의 팩이 이것일 때의 화면이다. */
function shown(avatar: string, child: ReturnType<typeof createElement>) {
  return renderToStaticMarkup(
    createElement(
      AppearanceProvider,
      {
        initial: { themePack: "apricot", reduced: false, align: false },
        initialAvatar: avatar,
      },
      child,
    ),
  );
}

const figures = (html: string) =>
  [...html.matchAll(/data-avatar-pack="([^"]*)"/g)].map(([, name]) => name);

test("기본 비서와 전문 에이전트의 캐릭터는 고른 팩의 그림이다", async () => {
  const agent = { name: "검사", code: "sheet", color: null, icon: null };
  for (const { name } of await loadAvatarPacks())
    for (const primary of [true, false])
      assert.deepEqual(
        figures(shown(name, createElement(AgentAvatar, { agent, primary }))),
        [name],
      );
});

test("화면 모양의 비서 모습은 목록의 팩을 모두 자기 그림과 이름으로 보이고 지금 쓰는 팩 하나만 골라져 있다", async () => {
  const packs = await loadAvatarPacks();
  assert.ok(packs.length > 1);
  for (const { name } of packs) {
    const html = shown(name, createElement(AppearanceSettings));
    const group = html.split(">비서 모습</legend>")[1].split("</fieldset>")[0];
    const options = group.split("<label").slice(1);
    assert.deepEqual(
      options.map((option) => figures(option)),
      packs.map((pack) => [pack.name]),
    );
    for (const [index, { label }] of packs.entries())
      assert.ok(visibleText(`<${options[index]}`).includes(label), label);
    assert.deepEqual(
      packs
        .filter((_, index) => /<input[^>]*checked=""/.test(options[index]))
        .map((pack) => pack.name),
      [name],
    );
  }
});
