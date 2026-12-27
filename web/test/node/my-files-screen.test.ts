import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import {
  createElement,
  isValidElement,
  type ComponentType,
  type ReactElement,
  type ReactNode,
} from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type { VaultItem } from "../../src/lib/artifact-vault-api.ts";
import { loadScreenModule } from "./avatar-sheet.ts";

/**
 * 「내 파일」 의 줄, 안내, 고르기, 큰 보기가 무엇을 보이는지 실제 부품으로 그려 본다(docs/features/agent/workspace/design.md).
 * 눌러서 열고 지우고 넘기는 것과 배치는 my-files.spec.ts 가 본다.
 */

const FILES = join(import.meta.dirname, "../../src/components/files");
const Pass = ({ children }: { children?: ReactNode }) => children;

const load = <T>(name: string) =>
  loadScreenModule<T>(join(FILES, name), {
    "next/navigation": { useRouter: () => ({ replace() {} }) },
    // 시트는 브라우저의 body 에 붙어 서버 그림에 없다. 안의 것만 그린다.
    "@/components/ui/sheet": {
      Sheet: Pass,
      SheetContent: Pass,
      SheetTitle: Pass,
      SheetClose: Pass,
    },
  });

type Screen = Record<string, ComponentType<Record<string, unknown>>>;
const parts = load<Screen>("my-files-parts.tsx");
const sections = load<Screen>("my-files-sections.tsx");
const { MyFilePreview } = load<Screen>("my-file-preview.tsx");
const { MyFilesGroups } = load<{
  MyFilesGroups(props: object): ReactElement[];
}>("my-files-groups.tsx");
type Viewed = ReactElement<{
  photos: { title: string; info?: ReactNode }[];
  index: number;
  hasMore: boolean;
  onReachEnd(): void;
  onIndexChange(index: number): void;
}>;
const { MyFilesViewer, resolveViewer } = load<{
  MyFilesViewer(props: object): Viewed | null;
  resolveViewer(
    target: object,
    items: VaultItem[],
    linked: VaultItem | null,
  ): { photos: VaultItem[]; index: number; single: boolean };
}>("my-files-viewer.tsx");

const NOW = new Date("2026-11-20T12:00:00");
const TRIP = "11111111-1111-4111-8111-111111111111";
const GIB = 1024 ** 3;

function item(id: number, extra: Partial<VaultItem> = {}): VaultItem {
  return {
    id,
    path: `f${id}.txt`,
    byteSize: 1024,
    fileCount: 1,
    vaultedAt: "2026-11-20T11:00:00",
    title: null,
    description: null,
    kind: "DOCUMENT",
    conversationId: TRIP,
    conversationTitle: "제주 여행 계획",
    fromWorkspace: false,
    ...extra,
  };
}
const photo = (id: number, extra: Partial<VaultItem> = {}) =>
  item(id, {
    path: `generated/사진${id}.png`,
    kind: "IMAGE",
    title: `사진 ${id}`,
    ...extra,
  });
const DELETED = { conversationId: null, conversationTitle: null };
const IMPORTED = { ...DELETED, fromWorkspace: true };

const html = (node: ReactNode) =>
  renderToStaticMarkup(createElement("div", null, node));
const text = (markup: string) =>
  markup
    .replace(/<[^>]*>/g, " ")
    .replace(/\s+/g, " ")
    .trim();
const draw = (name: string, props: Record<string, unknown>) =>
  html(createElement(parts[name]!, props));
/** 그 태그 안의 글마다다. */
const each = (markup: string, tag: string) =>
  [...markup.matchAll(new RegExp(`<${tag}[ >].*?</${tag}>`, "gs"))].map(
    ([part]) => text(part),
  );

const groupProps = (items: VaultItem[], extra: object = {}) => ({
  items,
  now: NOW,
  photos: false,
  selecting: false,
  selected: [],
  previewId: null,
  ...extra,
});
const groups = (items: VaultItem[], extra: object = {}) =>
  html(MyFilesGroups(groupProps(items, extra)));

test("파일 줄은 날짜 구분 아래에 제목, 설명, 대화 이름, 종류를 보인다", () => {
  const markup = groups([
    item(6, {
      path: "out/가계부.xlsx",
      kind: "TABLE",
      title: "11월 가계부",
      description: "11월 지출을 모은 표",
    }),
    item(5, { title: "숙소 목록", vaultedAt: "2026-11-17T12:00:00" }),
    item(4, { title: "회의록", vaultedAt: "2026-11-03T12:00:00" }),
    item(3, { title: "지난 메모", vaultedAt: "2026-10-10T12:00:00" }),
  ]);
  assert.deepEqual(each(markup, "h3"), [
    "오늘",
    "이번 주",
    "이번 달",
    "2026년 10월",
  ]);
  const [first] = markup.match(/<li.*?<\/li>/s)!;
  for (const part of ["11월 가계부", "11월 지출을 모은 표", "제주 여행 계획"])
    assert.ok(text(first).includes(part), part);
  assert.match(first, /aria-label="표" role="img"/);
});

test("대화가 없는 파일은 누를 수 없는 글로 까닭을 보인다", () => {
  for (const [place, extra] of [
    ["지운 대화", DELETED],
    ["작업 폴더에서 가져옴", IMPORTED],
  ] as const) {
    assert.match(
      groups([item(1, extra)]),
      new RegExp(`<span data-testid="my-file-conversation">${place}</span>`),
    );
    const info = viewer({ id: 8 }, [photo(8, extra)])!.props.photos[0]!.info;
    assert.match(
      html(info),
      new RegExp(
        `<span data-testid="photo-viewer-conversation">${place}</span>`,
      ),
    );
    assert.doesNotMatch(html(info), /<button/);
  }
  // 대화가 있으면 누를 수 있다.
  assert.match(
    groups([item(1)]),
    /<button type="button" data-testid="my-file-conversation"/,
  );
  assert.match(
    html(viewer({ id: 8 }, [photo(8)])!.props.photos[0]!.info),
    /<button type="button" data-testid="photo-viewer-conversation"/,
  );
});

test("고르는 동안에는 줄의 내려받기와 지우기가 없고 고른 것만 눌린 것으로 보인다", () => {
  const items = [item(2, { title: "가" }), item(1, { title: "나" })];
  const labels = (markup: string) =>
    [...markup.matchAll(/aria-label="([^"]*)"/g)].map(([, label]) => label);
  const shown = labels(groups(items));
  assert.ok(shown.includes("가 내려받기") && shown.includes("가 지우기"));
  const picking = groups(items, { selecting: true, selected: [1] });
  assert.equal(
    labels(picking).some((label) => /(내려받기|지우기)$/.test(label!)),
    false,
  );
  assert.match(picking, /aria-label="가 고르기" aria-pressed="false"/);
  assert.match(picking, /aria-label="나 고르기" aria-pressed="true"/);
});

/** 날짜 구분마다 머리의 모두 고르기나 모두 풀기를 누른다. 바뀐 고르기와 상한에 닿았는지를 돌려준다. */
function pressHeading(
  items: VaultItem[],
  selected: number[],
  group: number,
): [number[], boolean] {
  let change: [number[], boolean] | null = null;
  const section = MyFilesGroups(
    groupProps(items, {
      photos: true,
      selecting: true,
      selected,
      onSelected: (...next: [number[], boolean]) => (change = next),
    }),
  )[group] as ReactElement<{ children: ReactNode[] }>;
  const heading = section.props.children.find(
    (child) => isValidElement(child) && child.type === parts.GroupHeading,
  ) as ReactElement<{
    allPicked: boolean;
    onSelectAll(): void;
    onClearAll(): void;
  }>;
  if (heading.props.allPicked) heading.props.onClearAll();
  else heading.props.onSelectAll();
  return change!;
}

test("120장이 든 구분의 모두 고르기는 100장에서 멈추고 상한에 닿았다고 알린다", () => {
  const items = [
    ...Array.from({ length: 120 }, (_, index) => photo(1000 - index)),
    photo(10, { vaultedAt: "2026-10-01T12:00:00" }),
    photo(9, { vaultedAt: "2026-10-01T12:00:00" }),
  ];
  const [today, limited] = pressHeading(items, [], 0);
  assert.equal(today.length, 100);
  assert.equal(limited, true);
  const room = today.slice(3);
  const [withOctober, over] = pressHeading(items, room, 1);
  assert.deepEqual(withOctober, [...room, 10, 9]);
  assert.equal(over, false);
  // 다 고른 구분은 모두 풀기가 된다.
  assert.deepEqual(pressHeading(items, withOctober, 1), [room, false]);
});

test("구분의 머리는 고르는 동안에만 단추를 보이고 다 골랐으면 모두 풀기다", () => {
  const heading = (selecting: boolean, allPicked: boolean) =>
    each(
      draw("GroupHeading", { label: "오늘", selecting, allPicked }),
      "button",
    );
  assert.deepEqual(heading(false, true), []);
  assert.deepEqual(heading(true, false), ["모두 고르기"]);
  assert.deepEqual(heading(true, true), ["모두 풀기"]);
});

test("용량 줄은 쓴 만큼과 전체를 보이고 가득 찼을 때만 새 파일이 들어오지 않는다고 알린다", () => {
  const usage = (full: boolean) =>
    draw("UsageLine", {
      usage: { usedBytes: 4096, quotaBytes: 5 * GIB, full },
    });
  assert.equal(text(usage(false)), "4.0 KB / 5 GB 사용");
  assert.match(text(usage(true)), /가득 찼어요. 새 파일이 들어오지 않으니/);
});

test("에이전트 고르기는 파일이 있는 에이전트가 둘 이상일 때만 보이고 고른 채 하나만 남으면 풀 수 있게 남는다", () => {
  const career = { key: "career", name: "커리어 도우미" };
  const deleted = { key: "~deleted", name: null };
  const choice = (agents: object[], agent: string | null = null) =>
    text(draw("AgentChoice", { agents, agent, onAgent: () => {} }));
  assert.equal(choice([]), "");
  assert.equal(choice([career]), "");
  assert.match(
    choice([career, deleted]),
    /모든 에이전트.*커리어 도우미.*지운 에이전트/,
  );
  assert.match(choice([career], "career"), /모든 에이전트/);
});

test("빈 목록은 사진과 파일, 필터마다 다른 안내를, 실패는 까닭과 다시 읽기를 보인다", () => {
  const state = (props: object) =>
    text(
      draw("ListState", {
        failure: null,
        items: [],
        filtered: false,
        photos: false,
        ...props,
      }),
    );
  assert.match(
    state({}),
    /아직 내 파일이 없어요.*대화에서 에이전트가 만든 파일이 여기 모여요\./,
  );
  assert.match(state({ photos: true }), /아직 사진이 없어요/);
  assert.match(state({ filtered: true }), /찾은 파일이 없어요/);
  assert.match(
    state({ photos: true, filtered: true }),
    /찾은 사진이 없어요.*고른 조건을 풀어/,
  );
  assert.match(
    state({ failure: "지금은 보관하거나 열 수 없어요" }),
    /지금은 보관하거나 열 수 없어요.*다시 읽기/,
  );
  assert.equal(state({ items: [item(1)] }), "");
});

/** 다 읽은 목록이다. */
const listOf = (items: VaultItem[], extra: object = {}) => ({
  items,
  failure: null,
  nextCursor: null,
  hasMore: false,
  moreBusy: false,
  moreFailed: false,
  ...extra,
});
const section = (name: string, items: VaultItem[], extra: object = {}) =>
  html(
    createElement(sections[name]!, {
      list: listOf(items),
      filtered: false,
      groups: { now: NOW, selecting: false, selected: [], previewId: null },
      ...extra,
    }),
  );

test("종류 고르기는 파일 묶음에만 있고 그림을 두지 않는다", () => {
  const buttons = (name: string, extra: object) =>
    each(section(name, [], extra), "button");
  assert.deepEqual(buttons("FilesSection", { kind: "FILE" }), [
    "전체",
    "문서",
    "표",
  ]);
  assert.deepEqual(buttons("PhotosSection", { all: true }), []);
});

test("한 화면의 사진 묶음은 최근 사진만 날짜 구분 없이 보이고 모두 보기를 둔다", () => {
  const items = Array.from({ length: 30 }, (_, index) => photo(100 - index));
  const recent = section("PhotosSection", items, { all: false });
  assert.deepEqual(each(recent, "h3"), []);
  assert.match(text(recent), /^사진 모두 보기/);
  // 휴대폰은 여섯 장, 넓은 화면은 열두 장이다.
  assert.equal(recent.match(/data-testid="my-files-photo"/g)!.length, 12);
  assert.equal(recent.match(/max-sm:hidden/g)!.length, 6);

  const all = section("PhotosSection", items, { all: true });
  assert.deepEqual(each(all, "h3"), ["오늘"]);
  assert.equal(all.match(/data-testid="my-files-photo"/g)!.length, 30);
  assert.doesNotMatch(text(all), /모두 보기/);
});

test("한 화면의 사진 묶음은 두 줄을 채우지 못할 때만 다음 쪽을 읽는 자리를 둔다", () => {
  const more = (count: number, all: boolean) =>
    /더 보기/.test(
      text(
        section("PhotosSection", [], {
          all,
          list: listOf(
            Array.from({ length: count }, (_, index) => photo(100 - index)),
            { nextCursor: 1, hasMore: true },
          ),
        }),
      ),
    );
  assert.deepEqual(
    [more(12, false), more(11, false), more(12, true)],
    [false, true, true],
  );
});

test("대화 필터 줄은 대화 이름과 그 대화로 가는 링크를 보인다", () => {
  const filter = draw("ConversationFilter", {
    id: TRIP,
    title: "제주 여행 계획",
  });
  assert.match(text(filter), /「제주 여행 계획」 에서 나온 파일 대화 열기/);
  assert.match(filter, new RegExp(`href="/chat/${TRIP}"`));
});

test("미리 볼 수 없는 형식은 안내와 내려받는 주소만 보인다", () => {
  const preview = html(
    createElement(MyFilePreview!, {
      item: item(6, { path: "out/가계부.xlsx", title: "11월 가계부" }),
    }),
  );
  assert.match(text(preview), /미리보기가 없어요/);
  assert.match(
    preview,
    /href="\/api\/artifact-vault\/6\/content\?download=1"[^>]*>내려받기</,
  );
});

/** 큰 보기가 사진 창에 넘기는 값이다. */
function viewer(
  target: object,
  items: VaultItem[],
  extra: object = {},
): Viewed | null {
  return MyFilesViewer({
    target,
    items,
    linked: null,
    hasMore: false,
    now: NOW,
    ...extra,
  });
}

test("읽은 목록에 있는 사진의 링크는 그 자리에서 앞뒤로 넘긴다", () => {
  const items = [photo(30), photo(28), photo(27)];
  const targets: unknown[] = [];
  const shown = viewer({ id: 28 }, items, {
    linked: photo(28),
    hasMore: true,
    onTarget: (target: unknown) => targets.push(target),
  })!;
  assert.deepEqual([shown.props.index, shown.props.photos.length], [1, 3]);
  assert.equal(shown.props.hasMore, true);
  shown.props.onIndexChange(0);
  assert.deepEqual(targets, [{ id: 30 }]);
});

test("읽은 목록에 없는 사진의 링크는 다음 쪽이 있어도 그 한 장만 보인다", () => {
  const shown = viewer({ id: 95 }, [photo(100), photo(99)], {
    linked: photo(95),
    hasMore: true,
  })!;
  assert.deepEqual(
    shown.props.photos.map((each_) => each_.title),
    ["사진 95"],
  );
  assert.equal(shown.props.hasMore, false);
});

test("끝에서 넘기면 다음 쪽을 읽고, 쪽이 오기 전에는 마지막 사진을 보인다", () => {
  const items = [photo(40), photo(39)];
  const targets: unknown[] = [];
  let reads = 0;
  viewer({ id: 39 }, items, {
    hasMore: true,
    onTarget: (target: unknown) => targets.push(target),
    onLoadMore: () => (reads += 1),
  })!.props.onReachEnd();
  assert.deepEqual(targets, [{ index: 2 }]);
  assert.equal(reads, 1);
  assert.equal(resolveViewer({ index: 2 }, items, null).index, 1);
  assert.equal(
    resolveViewer({ index: 2 }, [...items, photo(38)], null).index,
    2,
  );
});
