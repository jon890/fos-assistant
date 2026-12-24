// 코드 규칙: rule-55, rule-56, rule-59, rule-60. 저장소 root 의 oxlint.config.ts 와 web/scripts/lint-plugin.mjs 가 위반을 실제로 잡는지 본다.
// oxlint 의 JS 플러그인은 아직 alpha 라, 버전을 올려 직접 만든 규칙이 조용히 꺼져도 이 테스트가 알린다.
// 저장소 파일을 건드리지 않으려고 임시 폴더에 설정과 플러그인, 위반 표본을 같은 경로로 두고 oxlint 를 돌린다.
// 관리자 패키지 import 경계의 경우마다의 동작은 workspace-imports.test.ts 가 본다.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { createLintWorkspace, type LintWorkspace } from "./oxlint-workspace.ts";

// 파일마다 일부러 넣은 위반이다. 경로는 저장소 root 기준이고 설정의 override 경로와 맞춘다.
const SAMPLES: Record<string, string> = {
  "web/src/app/api/sample/route.ts": `import { NextResponse } from "next/server";
import { helper } from "../../../lib/utils";
import admin from "@fos/admin";

export async function POST(request: Request) {
  const body = await request.json();
  void helper;
  void admin;
  return NextResponse.json({ code: "X", body });
}
export async function PUT(req: Request) {
  await req.json();
  return NextResponse.json({ "code": "Y" });
}
`,
  "web/src/components/sample/sample.tsx": `import { x } from "@/../outside";
import a from "@fos/admin/sub";
const loader = (name: string) => import(name);

export function Sample() {
  fetch("/api/x");
  window.location.assign("/chat");
  void x;
  void a;
  void loader;
  return null;
}
`,
  "web/packages/shared/src/sample.ts": `import { y } from "@/lib/utils";
import { z } from "../../admin/src/lib/thing";
void y;
void z;
`,
  // Node 테스트가 읽는 파일은 상위 경로 import 를 허용한다(rule-59).
  "web/src/lib/attention.ts": `import { w } from "../components/chat/thing";
void w;
`,
  "web/src/components/sample/long.ts": `export function longOne(items: number[]) {
${Array.from({ length: 160 }, (_, index) => `  items.push(${index});`).join("\n")}
  return items;
}
`,
  // React 클래스의 옛 API 와 render 반환, 다시 대입하지 않는 let 의 상대 경로 이동이다.
  // web 화면 코드에서는 쓰지 않는 변수와 식이 ESLint 때처럼 경고다.
  "web/src/components/sample/legacy.tsx": `import React from "react";
import { render } from "react-dom";

export class Legacy extends React.Component {
  componentWillMount() {}
  render() {
    <div />;
  }
}
export function mount(node: Element) {
  render(<Legacy />, node);
  let dest = "/chat";
  window.location.assign(dest);
  const unused = 1;
  // 다시 대입하는 let 은 값을 알 수 없어 경고하지 않는다.
  let next = "/a";
  if (node) next = "https://example.com";
  window.location.assign(next);
}
`,
  // 부모 클래스와 메서드 이름을 소스 글자가 아니라 AST 로 읽는지, createReactClass 도 보는지 본다.
  "web/src/components/sample/legacy-forms.tsx": `import React from "react";
import createReactClass from "create-react-class";

const componentWillUpdate = "componentWillUpdate";
class Base {}

export class Commented extends React /* base */.Component {
  componentWillMount() {}
  render() {
    return null;
  }
}
export class Computed extends React.PureComponent {
  [componentWillUpdate]() {}
  render() {
    return null;
  }
}
export const Old = createReactClass({
  componentWillReceiveProps() {},
  render() {
    return null;
  },
});
export class NotReact extends Base {
  componentWillMount() {}
}
`,
  // 다시 대입하는 let 은 실행 순서를 따져야 값을 알 수 있어 따라가지 않고 경고하지 않는다.
  // 다른 함수 안의 대입도 다시 대입으로 센다. 다시 대입하지 않는 let 의 경고는 legacy.tsx 가 본다.
  "web/src/components/sample/redirect.ts": `export function go(flag: boolean) {
  let dest = "/old";
  dest = "/chat";
  window.location.assign(dest);
  let joined = "https://example.com";
  joined = joined + "/chat";
  window.location.assign(joined);
  let branch = "/a";
  if (flag) branch = "https://example.com";
  window.location.assign(branch);
}
export function later() {
  let dest = "/chat";
  const navigate = () => window.location.assign(dest);
  dest = "https://example.com";
  navigate();
}
export function viaDefault() {
  let dest = "/chat";
  function navigate(result = window.location.assign(dest)) {
    return result;
  }
  dest = "https://example.com";
  navigate();
}
export function viaOther() {
  let dest = "/chat";
  update();
  window.location.assign(dest);
  function update() {
    dest = "https://example.com";
  }
}
export function inRight() {
  let dest = "https://example.com";
  dest = "/chat" + String(window.location.assign(dest));
  return dest;
}
`,
  // 한 키에 점이 든 속성은 여러 단계의 React 속성이 아니다.
  "web/src/components/sample/dotted-key.ts": `const React = { "PropTypes.component": "metadata" };
export const metadata = React["PropTypes.component"];
`,
  "web/src/components/sample/picture.tsx": `import Image from "next/image";

export function Picture() {
  return <Image src="/x" width={1} height={1} />;
}
`,
  // web 바로 아래 파일도 화면 코드다.
  "web/probe.jsx": `export const Probe = () => <img src="/example" />;
`,
  // web 밖과 web/test 에는 화면 규칙 없이 저장소 공통 규칙만 error 로 건다.
  "scripts/sample.ts": `const value: any = 1;
var old = value;
fetch("/x");
const unused = 1;
1 + 2;
export { old };
`,
  "web/test/sample.ts": `const unused = 1;
1 + 2;
`,
  // 화면 코드의 직접 적은 색이다. 주소의 조각과 번호, 까닭을 단 줄은 걸리지 않는다.
  "web/src/components/sample/color.tsx": `export const hex = "#B4501F";
export const inline = \`1px solid \${"red"} #fff\`;
export const Box = () => (
  <div className="p-2 hover:bg-white/50" title="/docs#add">
    <p className="text-black">본문</p>
    <p
      // oxlint-disable-next-line fos/theme-colors -- 흰 바탕을 전제로 한 그림이다
      className="bg-white bg-card"
    />
  </div>
);
`,
  "web/packages/shared/src/color.ts": `export const box = "bg-[#123456]";
`,
  "web/src/themes/packs/sample.ts": `export const primary = "#B4501F";
`,
  "web/test/browser/sample.spec.ts": `export async function wait(page: any) {
  await page.waitForTimeout(700);
  await page["waitForTimeout"](700);
  await page.clock.runFor(700);
}
`,
  "web/test/screenshots/sample.shots.ts": `export const wait = (page: { waitForTimeout(ms: number): void }) =>
  page.waitForTimeout(500);
`,
};

// [파일, 줄, 규칙, 등급] 으로 적는다. 위 표본에서 나와야 하는 진단 전부다.
const EXPECTED = [
  [
    "web/src/app/api/sample/route.ts",
    2,
    "eslint(no-restricted-imports)",
    "error",
  ],
  ["web/src/app/api/sample/route.ts", 3, "fos(workspace-imports)", "error"],
  ["web/src/app/api/sample/route.ts", 6, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 9, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 12, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 13, "fos(no-restricted-syntax)", "error"],
  [
    "web/src/components/sample/sample.tsx",
    1,
    "fos(workspace-imports)",
    "error",
  ],
  [
    "web/src/components/sample/sample.tsx",
    2,
    "fos(workspace-imports)",
    "error",
  ],
  [
    "web/src/components/sample/sample.tsx",
    3,
    "fos(workspace-imports)",
    "error",
  ],
  [
    "web/src/components/sample/sample.tsx",
    6,
    "eslint(no-restricted-globals)",
    "error",
  ],
  [
    "web/src/components/sample/sample.tsx",
    7,
    "fos(no-location-assign-relative-destination)",
    "warning",
  ],
  ["web/packages/shared/src/sample.ts", 1, "fos(workspace-imports)", "error"],
  ["web/packages/shared/src/sample.ts", 2, "fos(workspace-imports)", "error"],
  [
    "web/src/components/sample/long.ts",
    1,
    "eslint(max-lines-per-function)",
    "warning",
  ],
  [
    "web/src/components/sample/legacy.tsx",
    2,
    "fos(no-deprecated-react)",
    "error",
  ],
  [
    "web/src/components/sample/legacy.tsx",
    5,
    "fos(no-deprecated-react)",
    "error",
  ],
  [
    "web/src/components/sample/legacy.tsx",
    6,
    "react(require-render-return)",
    "error",
  ],
  ["web/src/components/sample/legacy.tsx", 12, "eslint(prefer-const)", "error"],
  [
    "web/src/components/sample/legacy.tsx",
    13,
    "fos(no-location-assign-relative-destination)",
    "warning",
  ],
  [
    "web/src/components/sample/legacy.tsx",
    14,
    "eslint(no-unused-vars)",
    "warning",
  ],
  [
    "web/src/components/sample/legacy-forms.tsx",
    8,
    "fos(no-deprecated-react)",
    "error",
  ],
  [
    "web/src/components/sample/legacy-forms.tsx",
    14,
    "fos(no-deprecated-react)",
    "error",
  ],
  [
    "web/src/components/sample/legacy-forms.tsx",
    20,
    "fos(no-deprecated-react)",
    "error",
  ],
  ["web/src/components/sample/picture.tsx", 4, "jsx-a11y(alt-text)", "warning"],
  ["web/probe.jsx", 1, "jsx-a11y(alt-text)", "warning"],
  ["web/probe.jsx", 1, "next(no-img-element)", "warning"],
  ["scripts/sample.ts", 1, "typescript(no-explicit-any)", "error"],
  ["scripts/sample.ts", 2, "eslint(no-var)", "error"],
  ["scripts/sample.ts", 4, "eslint(no-unused-vars)", "error"],
  ["scripts/sample.ts", 5, "eslint(no-unused-expressions)", "error"],
  ["web/test/sample.ts", 1, "eslint(no-unused-vars)", "error"],
  ["web/test/sample.ts", 2, "eslint(no-unused-expressions)", "error"],
  ["web/src/components/sample/color.tsx", 1, "fos(theme-colors)", "error"],
  ["web/src/components/sample/color.tsx", 2, "fos(theme-colors)", "error"],
  ["web/src/components/sample/color.tsx", 4, "fos(theme-colors)", "error"],
  ["web/src/components/sample/color.tsx", 5, "fos(theme-colors)", "error"],
  ["web/packages/shared/src/color.ts", 1, "fos(theme-colors)", "error"],
  [
    "web/test/browser/sample.spec.ts",
    1,
    "typescript(no-explicit-any)",
    "error",
  ],
  ["web/test/browser/sample.spec.ts", 2, "fos(no-restricted-syntax)", "error"],
  ["web/test/browser/sample.spec.ts", 3, "fos(no-restricted-syntax)", "error"],
  [
    "web/test/screenshots/sample.shots.ts",
    2,
    "fos(no-restricted-syntax)",
    "error",
  ],
].map((entry) => entry.join(" "));

let workspace: LintWorkspace;

before(() => {
  workspace = createLintWorkspace();
  for (const [file, source] of Object.entries(SAMPLES))
    workspace.write(file, source);
});

after(() => workspace.remove());

test("oxlint 설정은 직접 만든 규칙과 selector 규칙을 포함해 표본의 위반을 모두 같은 줄에서 잡고 다른 것은 잡지 않는다", () => {
  const found = workspace
    .lint()
    .map((diagnostic) =>
      [
        diagnostic.filename,
        diagnostic.labels[0]?.span.line ?? 0,
        diagnostic.code,
        diagnostic.severity,
      ].join(" "),
    )
    .sort();

  assert.deepEqual(found, [...EXPECTED].sort());
});
