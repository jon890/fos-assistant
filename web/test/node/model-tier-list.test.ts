import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import { loadMounted, mount } from "./mounted-screen.ts";

/**
 * 모델 단계 목록이 응답의 모양마다 줄에 무엇을 적는지 실제 부품으로 본다. 창은 안의 것만 그리는 대역이다.
 * 고른 줄의 색, 좁은 폭의 말줄임, 고르고 저장하기는 model-choice.spec.ts 가 본다.
 */

const Pass = ({ children }: { children?: ReactNode }) => children;
const { useModelTierChoice, ModelTierPopover } = loadMounted<{
  useModelTierChoice(props: object): object;
  ModelTierPopover: ComponentType<Record<string, unknown>>;
}>("src/components/chat/model-picker.tsx", {
  "radix-ui": {
    Popover: {
      Root: Pass,
      Portal: Pass,
      Content: Pass,
      Anchor: () => null,
    },
  },
  "@/components/ui/tooltip-button": { focusWithoutTooltip() {} },
});

const tier = (
  code: string,
  label: string,
  model: string | null,
  reasoningEffort: string | null,
) => ({ tier: code, label, provider: null, model, reasoningEffort });

/** 목록의 줄마다 이름과 모델 글이다. 모델 줄이 없으면 null 이다. */
async function lines(t: TestContext, tiers: object[]) {
  function List() {
    const choice = useModelTierChoice({
      data: {
        tiers,
        groupDefaultTier: "MEDIUM",
        userDefaultTier: null,
        selectedCategory: null,
        categories: [],
        sharedQuota: null,
      },
      onDataChange() {},
      mode: null,
      tier: null,
      disabled: false,
      onChange: async () => "saved",
      onFailedChange() {},
    });
    return createElement(ModelTierPopover, {
      choice,
      open: true,
      onOpenChange() {},
      anchorRef: { current: null },
    });
  }
  const screen = await mount(t, createElement(List));
  assert.match(screen.text, /관리자가 정한 단계에 들어 있는 것만 보여요/);
  assert.match(
    screen.text,
    /관리자에게 모델 목록을 다시 읽어 달라고 요청해 주세요/,
  );
  assert.equal(screen.all("model-catalog-diagnostics").length, 0);
  return screen
    .tags("label")
    .map((row) => [
      row.one("model-tier-name").text,
      row.all("model-tier-model")[0]?.text ?? null,
    ]);
}

test("provider 를 뺀 MEMBER 의 응답도 줄마다 모델과 effort 를 보이고 effort 가 빈 칸은 모델만 보인다", async (t) => {
  assert.deepEqual(
    await lines(t, [
      tier("INSTANT", "Instant", "example-fast", "low"),
      tier("HIGH", "High", "example-deep", "high"),
      tier("PRO", "Pro", "example-pro", null),
    ]),
    [
      ["Instant", "example-fast · low"],
      ["High", "example-deep · high"],
      ["Pro", "example-pro"],
    ],
  );
});

test("모델과 effort 를 주지 않는 응답에는 칸 이름만 보인다", async (t) => {
  assert.deepEqual(
    await lines(t, [
      tier("INSTANT", "Instant", null, null),
      tier("HIGH", "High", null, null),
    ]),
    [
      ["Instant", null],
      ["High", null],
    ],
  );
});
