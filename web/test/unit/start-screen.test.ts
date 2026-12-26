import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadScreenModule } from "../node/avatar-sheet.ts";

/**
 * 새 대화 화면이 비서 캐릭터와 안내 가운데 무엇을 그리는지 실제 부품으로 본다
 * (docs/features/chat/assistant-presence/spec.md 의 REQ5, 설계 DECISION19). 크기와 자리는 assistant-presence.spec.ts 가 본다.
 */

const WEB = join(import.meta.dirname, "../..");
const { StartScreenHeader } = loadScreenModule<{
  StartScreenHeader: ComponentType<Record<string, unknown>>;
}>(join(WEB, "src/components/chat/start-screen.tsx"));
const { AvatarFigureProvider } = loadScreenModule<{
  AvatarFigureProvider: ComponentType<{ value: unknown; children?: unknown }>;
}>(join(WEB, "packages/shared/src/components/agent/avatar-figure.tsx"));

const AGENT = {
  code: "other",
  name: "다른 에이전트",
  visibility: "PRIVATE",
  acceptsAttachments: true,
  primary: false,
};

function draw(props: Record<string, unknown>): string {
  return renderToStaticMarkup(
    createElement(
      AvatarFigureProvider,
      { value: () => createElement("svg") },
      createElement(StartScreenHeader, {
        displayName: "검사",
        agents: [],
        loading: false,
        agentsError: false,
        onRetryAgents() {},
        ...props,
      }),
    ),
  );
}

test("기본 비서가 없으면 캐릭터 없이 관리자에게 알리라는 안내만 보인다", () => {
  const html = draw({ agents: [AGENT] });
  assert.ok(html.includes('data-testid="primary-unavailable"'));
  assert.ok(html.includes("비서를 쓸 수 없어요. 관리자에게 알려 주세요"));
  assert.ok(!html.includes('data-testid="start-assistant"'));
});

test("에이전트 목록을 읽지 못하면 기본 비서가 있던 목록이어도 캐릭터 없이 다시 읽기만 보인다", () => {
  const html = draw({
    agents: [{ ...AGENT, primary: true }],
    agentsError: true,
  });
  assert.ok(html.includes("에이전트 목록을 읽지 못했어요"));
  assert.ok(html.includes("다시 읽기"));
  assert.ok(!html.includes('data-testid="start-assistant"'));
  assert.ok(!html.includes("primary-unavailable"));
});

test("기본 비서가 있으면 캐릭터가 있고 안내가 없으며, 목록을 읽는 동안은 캐릭터 자리만 잡는다", () => {
  const ready = draw({ agents: [{ ...AGENT, primary: true }] });
  assert.match(ready, /data-testid="start-assistant".*<svg/);
  assert.ok(!ready.includes("primary-unavailable"));

  const loading = draw({ loading: true });
  assert.ok(loading.includes('data-testid="start-assistant"'));
  assert.ok(!loading.includes("<svg"));
  assert.ok(!loading.includes("primary-unavailable"));
});
