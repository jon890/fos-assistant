import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadScreenModule } from "./avatar-sheet.ts";

type SourceReadSummary = {
  completedCount: number;
  urls: string[];
  requestedUrls?: string[];
  unresolvedCount: number;
  observationComplete: boolean;
};

type ActivityReferences = (input: {
  sourceReads?: SourceReadSummary | null;
}) => React.ReactNode;

const { ActivityReferences } = loadScreenModule<{
  ActivityReferences: ActivityReferences;
}>(
  join(
    import.meta.dirname,
    "../../src/components/chat/activity/activity-references.tsx",
  ),
);

function render(input: Parameters<ActivityReferences>[0]) {
  return renderToStaticMarkup(ActivityReferences(input));
}

const NO_URLS = {
  completedCount: 0,
  urls: [],
  unresolvedCount: 0,
  observationComplete: true,
};

test("주소가 없으면 관측 상태와 관계없이 아무것도 그리지 않는다", () => {
  for (const sourceReads of [
    NO_URLS,
    { ...NO_URLS, observationComplete: false },
    { ...NO_URLS, requestedUrls: [] },
    { ...NO_URLS, completedCount: 3, unresolvedCount: 3 },
    null,
    undefined,
  ]) {
    assert.equal(render({ sourceReads }), "");
  }
});

test("결과 주소와 요청 주소를 한 목록으로 합치고 같은 주소는 한 번만 둔다", () => {
  const html = render({
    sourceReads: {
      ...NO_URLS,
      urls: ["https://example.com/a"],
      requestedUrls: ["https://example.com/b", "https://example.com/a"],
    },
  });
  assert.match(html, /data-testid="activity-source-reads"/);
  assert.equal(html.match(/<a /g)?.length, 2);
  assert.doesNotMatch(
    html,
    /열람 도구 완료|페이지별 성공|activity-memory-uses/,
  );
});
