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

const { AssistantFace } = loadScreenModule<{
  AssistantFace: ComponentType<Record<string, unknown>>;
}>(join(WEB, "src/components/shell/assistant-face.tsx"));

const { ConversationHeader } = loadScreenModule<{
  ConversationHeader: ComponentType<Record<string, unknown>>;
}>(join(WEB, "src/components/chat/conversation-header.tsx"), {
  // 종 단추는 앱 라우터가 있어야 그려진다. 여기서는 얼굴만 본다.
  "@/components/notification/notification-bell": {
    NotificationBell: () => null,
  },
});
const { IntroductionPickers } = loadScreenModule<{
  IntroductionPickers: ComponentType<Record<string, unknown>>;
}>(
  join(
    WEB,
    "packages/shared/src/components/agent/agent-introduction-section.tsx",
  ),
);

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
        figures(
          shown(
            name,
            createElement(AgentAvatar, {
              agent,
              primary,
              mood: "idle",
              motion: "still",
            }),
          ),
        ),
        [name],
      );
});

/** 그림 하나의 안쪽이다. 놓는 자리마다 다른 상자와, 그릴 때마다 새로 짓는 id 는 뺀다 */
function drawn(html: string): string {
  const inside = html.match(/<svg[^>]*>([\s\S]*?)<\/svg>/)![1];
  const ids = [...inside.matchAll(/ id="([^"]+)"/g)].map(([, id]) => id);
  return ids.reduce((left, id, at) => left.replaceAll(id, `#${at}`), inside);
}

test("같은 비서는 위쪽 얼굴과 답 자리에서 같은 모습이고, 이름을 짓기 전에는 이름 칸이 어떻게 비어도 한 모습이다", async () => {
  for (const { name: pack } of await loadAvatarPacks()) {
    const face = (name: string | null) =>
      drawn(shown(pack, createElement(AssistantFace, { name })));
    const row = (name: string) => {
      const agent = { name, code: "sheet", color: null, icon: null };
      return drawn(
        shown(
          pack,
          createElement(AgentAvatar, { agent, mood: "idle", motion: "still" }),
        ),
      );
    };
    assert.equal(face("보리"), row("보리"), pack);
    assert.equal(face("보리"), face(" 보리 "), pack);
    // 답 줄은 기본 이름을, 위쪽 얼굴은 null 을 받는다.
    assert.equal(face(null), row("비서"), pack);
    assert.equal(face(null), row(""), pack);
  }
});

test("에이전트 목록을 읽지 못해도 머리 줄의 얼굴은 답 줄과 같은 모습이고, 이모지 없음 칸은 고치는 중인 이름의 모습이다", async () => {
  const still = { mood: "idle", motion: "still" };
  const agent = { name: "보리", code: "sheet", color: null, icon: null };
  for (const { name: pack } of await loadAvatarPacks()) {
    const row = drawn(
      shown(pack, createElement(AgentAvatar, { agent, ...still })),
    );
    const header = createElement(ConversationHeader, {
      room: true,
      presence: "shown",
      face: still,
      answerAgent: agent,
      assistantName: null,
    });
    assert.equal(drawn(shown(pack, header)), row, pack);
    assert.equal(
      drawn(shown(pack, createElement(IntroductionPickers, agent))),
      row,
      pack,
    );
  }
});

test("이름마다 다른 모습을 그리는 팩은 이름이 바뀌면 그림도 바뀐다", async () => {
  const names = ["달", "보리", "Mori", "하루", "42", "구름", "모모", "단추"];
  const kinds = await Promise.all(
    (await loadAvatarPacks()).map(({ name: pack }) => {
      const looks = names.map((name) =>
        drawn(shown(pack, createElement(AssistantFace, { name }))),
      );
      return new Set(looks).size;
    }),
  );
  // 이름을 보지 않는 팩은 하나, 보는 팩은 이름마다 하나다.
  assert.deepEqual(
    kinds.filter((count) => count !== 1 && count !== names.length),
    [],
  );
  assert.ok(kinds.includes(names.length));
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
