import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type { AvatarFigureProps } from "../../packages/shared/src/components/agent/avatar-canvas.tsx";
import { loadScreenModule } from "./avatar-sheet.ts";

/** 비서 모습을 고르는 칸을 실제 부품으로 그려 본다(docs/features/chat/assistant-avatars/README.md 의 「고르는 화면」). */

// 둘째 팩은 여기에만 있는 시험용이다. 화면의 팩 목록에는 넣지 않는다.
const PACKS = [
  { name: "one", label: "하나", description: "첫째 소개" },
  { name: "two", label: "둘", description: "둘째 소개" },
];

const { AvatarPicker } = loadScreenModule<{
  AvatarPicker: ComponentType<Record<string, unknown>>;
}>(
  join(import.meta.dirname, "../../src/components/settings/avatar-picker.tsx"),
);

function figure(name: string) {
  return function Figure({ mood, motion }: AvatarFigureProps) {
    return createElement("svg", { "data-figure": `${name} ${mood} ${motion}` });
  };
}

function render(props: Record<string, unknown> = {}): string {
  return renderToStaticMarkup(
    createElement(AvatarPicker, {
      packs: PACKS,
      figures: { one: figure("one"), two: figure("two") },
      selected: "two",
      failed: false,
      onChoose: () => {},
      ...props,
    }),
  );
}

test("팩마다 멈춘 그림과 이름, 한 줄 소개를 보이고 지금 쓰는 팩 하나를 색 말고 체크 표시로도 알린다", () => {
  const html = render();
  assert.match(html, /<legend[^>]*>비서 모습<\/legend>/);
  const options = html.split("<label").slice(1);
  assert.equal(options.length, PACKS.length);
  for (const [index, { name, label, description }] of PACKS.entries()) {
    const option = options[index];
    assert.ok(option.includes(`data-figure="${name} idle still"`));
    assert.ok(option.includes(`>${label}</span>`));
    assert.ok(option.includes(`>${description}</span>`));
    const chosen = name === "two";
    assert.equal(/<input[^>]*checked=""/.test(option), chosen);
    assert.equal(option.includes("lucide-check"), chosen);
  }
  assert.ok(!html.includes('role="alert"'));
});

test("고를 팩이 하나뿐이면 아무것도 그리지 않는다", () => {
  assert.equal(render({ packs: PACKS.slice(1) }), "");
});

test("저장하지 못했으면 앞의 모습으로 되돌렸다고 알린다", () => {
  assert.match(
    render({ failed: true }),
    /role="alert"[\s\S]*저장하지 못해 앞의 모습으로 되돌렸어요\./,
  );
});
