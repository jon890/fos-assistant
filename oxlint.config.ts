// 코드 규칙: rule-42, rule-55, rule-56, rule-59. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 저장소의 JavaScript 와 TypeScript lint 규칙이다. 까닭과 예외는 docs/code-rules가 갖고 실행 조건과 구현 설명은 이 파일이 갖는다.
// oxlint 는 web/ 에 설치하고 저장소 root 에서 돈다(`pnpm --dir web lint`). root 에서 돌아야 이 파일을 읽는다.
// 기존 위반 목록은 두지 않는다. 위반과 예외를 다루는 방법은 docs/code-rules/rule-45.md 를 따른다.
// 저장소 root 에는 node_modules 가 없으므로 이 파일은 패키지를 import 하지 않는다.

// rule-59: Node 테스트의 런타임 의존이 늘면 아래 목록도 함께 늘린다. 경로는 web/ 기준이다.
const NODE_TEST_READ_FILES = [
  "packages/admin/src/lib/connector-oauth-admin-api.ts",
  "packages/shared/src/components/chat/markdown-plugins.ts",
  "packages/shared/src/lib/connection-oauth.ts",
  "packages/shared/src/lib/markdown-syntax.ts",
  "packages/shared/src/lib/mermaid.ts",
  "packages/shared/src/lib/workspace-file.ts",
  "src/avatars/avatar-choice.ts",
  "src/avatars/avatar-pack.ts",
  "src/avatars/default-avatar-pack.ts",
  "src/avatars/packs/*/pack.ts",
  "src/components/chat/activity/activity-browser-wait.ts",
  "src/components/chat/activity/activity-delegation.ts",
  "src/components/chat/activity/activity-group.ts",
  "src/components/chat/activity/activity-memory.ts",
  "src/components/chat/activity/activity-state.ts",
  "src/components/chat/activity/activity-summary.ts",
  "src/components/chat/ask-replies.ts",
  "src/components/chat/queued-bubbles.ts",
  "src/components/chat/row-memo.ts",
  "src/components/chat/skill-command.ts",
  "src/components/chat/visible-turns.ts",
  "src/components/notification/quiet-hours.ts",
  "src/lib/attention.ts",
  "src/lib/connection-start.ts",
  "src/lib/connector-icons.ts",
  "src/lib/delegated-ask.ts",
  "src/lib/delegation.ts",
  "src/lib/dev-docs/catalog.ts",
  "src/lib/dev-docs/filter.ts",
  "src/lib/dev-docs/headings.ts",
  "src/lib/dev-docs/links.ts",
  "src/lib/dev-docs/read.ts",
  "src/lib/dev-docs/source.ts",
  "src/lib/execution-tree-load.ts",
  "src/lib/finished-work.ts",
  "src/lib/handoff-connection.ts",
  "src/lib/handoff-login.ts",
  "src/lib/login-face.ts",
  "src/lib/notification.ts",
  "src/lib/push-device.ts",
  "src/lib/push-open.ts",
  "src/lib/sent-bubbles.ts",
  "src/lib/status-line.ts",
  "src/lib/task-catalog.ts",
  "src/lib/task-request.ts",
  "src/lib/topic-links.ts",
  "src/lib/task-card.ts",
  "src/lib/task-progress.ts",
  "src/lib/task.ts",
  "src/lib/usage-api.ts",
  "src/lib/usage-paging.ts",
  "src/lib/user-profile-draft.ts",
  "src/lib/user-profile.ts",
  "src/lib/work-card.ts",
  "src/lib/work-report.ts",
  "src/themes/appearance.ts",
  "src/themes/default-theme-pack.ts",
  "src/themes/packs/*.ts",
  "src/themes/theme-pack.ts",
].map((file) => `web/${file}`);

// web 화면 코드다. web/test 는 뺀다. oxlint 의 override 에는 ignores 가 없어 폴더를 하나씩 적는다.
const WEB_APP_FILES = [
  "web/src/**",
  "web/packages/**",
  "web/scripts/**",
  "web/*.{js,jsx,mjs,cjs,ts,tsx,mts,cts}",
];

// 저장소 전체에 거는 규칙이다. eslint-config-next 가 TypeScript 에 켜던 규칙 가운데 화면과 상관없는 것이다.
// 모두 error 다. web 화면 코드만 ESLint 때처럼 두 규칙을 경고로 둔다(아래 WEB_RULES).
const COMMON_RULES = {
  "no-array-constructor": "error",
  "no-unused-expressions": "error",
  "no-unused-vars": "error",
  "no-var": "error",
  "prefer-const": "error",
  "prefer-rest-params": "error",
  "prefer-spread": "error",
  "typescript/ban-ts-comment": "error",
  "typescript/no-duplicate-enum-values": "error",
  "typescript/no-empty-object-type": "error",
  "typescript/no-explicit-any": "error",
  "typescript/no-extra-non-null-assertion": "error",
  "typescript/no-misused-new": "error",
  "typescript/no-namespace": "error",
  "typescript/no-non-null-asserted-optional-chain": "error",
  "typescript/no-require-imports": "error",
  "typescript/no-this-alias": "error",
  "typescript/no-unnecessary-type-constraint": "error",
  "typescript/no-unsafe-declaration-merging": "error",
  "typescript/no-unsafe-function-type": "error",
  "typescript/no-wrapper-object-types": "error",
  "typescript/prefer-as-const": "error",
  "typescript/prefer-namespace-keyword": "error",
  "typescript/triple-slash-reference": "error",
};

// web 화면에만 거는 규칙이다. eslint-config-next 의 core-web-vitals 가 켜던 React, Next.js, 접근성 규칙이다.
const WEB_RULES = {
  "no-unused-expressions": "warn",
  "no-unused-vars": "warn",
  "import/no-anonymous-default-export": "warn",
  // eslint-config-next 처럼 Next.js 의 `Image` 에도 대체 텍스트를 요구한다.
  "jsx-a11y/alt-text": ["warn", { img: ["Image"] }],
  "jsx-a11y/aria-props": "warn",
  "jsx-a11y/aria-proptypes": "warn",
  "jsx-a11y/aria-unsupported-elements": "warn",
  "jsx-a11y/role-has-required-aria-props": "warn",
  "jsx-a11y/role-supports-aria-props": "warn",
  "nextjs/google-font-display": "warn",
  "nextjs/google-font-preconnect": "warn",
  "nextjs/inline-script-id": "error",
  "nextjs/next-script-for-ga": "warn",
  "nextjs/no-assign-module-variable": "error",
  "nextjs/no-async-client-component": "warn",
  "nextjs/no-before-interactive-script-outside-document": "warn",
  "nextjs/no-css-tags": "warn",
  "nextjs/no-document-import-in-page": "error",
  "nextjs/no-duplicate-head": "error",
  "nextjs/no-head-element": "warn",
  "nextjs/no-head-import-in-document": "error",
  "nextjs/no-html-link-for-pages": "error",
  "nextjs/no-img-element": "warn",
  "nextjs/no-page-custom-font": "warn",
  "nextjs/no-script-component-in-head": "error",
  "nextjs/no-styled-jsx-in-document": "warn",
  "nextjs/no-sync-scripts": "error",
  "nextjs/no-title-in-document-head": "warn",
  "nextjs/no-typos": "warn",
  "nextjs/no-unwanted-polyfillio": "warn",
  "fos/no-location-assign-relative-destination": "warn",
  // oxlint 에 없는 react/no-deprecated 를 web/scripts/lint-plugin.mjs 로 옮겼다.
  "fos/no-deprecated-react": "error",
  "react/display-name": "error",
  "react/error-boundaries": "error",
  "react/exhaustive-deps": "warn",
  "react/globals": "error",
  "react/immutability": "error",
  "react/incompatible-library": "warn",
  "react/jsx-key": "error",
  "react/jsx-no-comment-textnodes": "error",
  "react/jsx-no-duplicate-props": "error",
  "react/jsx-no-undef": "error",
  "react/no-children-prop": "error",
  "react/no-danger-with-children": "error",
  "react/no-direct-mutation-state": "error",
  "react/no-find-dom-node": "error",
  "react/no-is-mounted": "error",
  "react/no-render-return-value": "error",
  "react/no-string-refs": "error",
  "react/no-unescaped-entities": "error",
  "react/preserve-manual-memoization": "error",
  "react/purity": "error",
  "react/refs": "error",
  // oxlint 에서는 아직 nursery 묶음이지만 설정으로 켜면 돈다. lint-rules.test.ts 가 동작을 지킨다.
  "react/require-render-return": "error",
  "react/rules-of-hooks": "error",
  "react/set-state-in-effect": "error",
  "react/set-state-in-render": "error",
  "react/static-components": "error",
  "react/unsupported-syntax": "warn",
  "react/use-memo": "error",
};

export default {
  plugins: ["typescript", "react", "nextjs", "jsx-a11y", "import"],
  jsPlugins: ["./web/scripts/lint-plugin.mjs"],
  // 기본으로 켜지는 correctness 묶음을 끄고 위에 적은 규칙만 켠다.
  categories: { correctness: "off" },
  settings: { next: { rootDir: "web/" } },
  ignorePatterns: [
    "web/.next/**",
    "web/out/**",
    "web/build/**",
    "web/next-env.d.ts",
    "web/src/lib/contracts/generated/**",
    "web/src/themes/generated/**",
    "web/src/avatars/generated/**",
    "web/packages/shared/build/contracts/**",
    "**/node_modules/**",
    "**/dist/**",
  ],
  rules: COMMON_RULES,
  overrides: [
    {
      // eslint-config-next 처럼 브라우저와 Node 전역을 알린다. 전역 `window` 를 알아보는 규칙이 쓴다.
      // web/test 는 화면 코드가 아니라 저장소 공통 규칙만 건다.
      files: WEB_APP_FILES,
      env: { browser: true, node: true },
      rules: WEB_RULES,
    },

    {
      // rule-55: 라우트의 오류 응답과 본문 파싱을 검사한다.
      files: ["web/src/app/api/**/*.ts"],
      rules: {
        "fos/no-restricted-syntax": [
          "error",
          {
            selector:
              "CallExpression[callee.object.name='NextResponse'][callee.property.name='json'] > ObjectExpression.arguments:first-child > Property:matches([key.name='code'], [key.value='code'])",
            message:
              "오류 응답을 `NextResponse.json({ code, ... })` 로 직접 만들지 않는다. 오류 응답 도우미를 쓴다.",
          },
          {
            selector:
              "CallExpression[callee.property.name='json'][callee.object.name=/^(request|req)$/]",
            message:
              "요청 본문을 `request.json()` 으로 직접 읽지 않는다. 요청 본문 도우미를 쓴다.",
          },
        ],
      },
    },

    {
      // rule-55: 화면의 직접 fetch 호출을 검사한다.
      // 화면에서 fetch 를 꼭 써야 하는 파일이 생기면 아래 off 블록처럼 그 파일과 까닭을 적는다.
      files: [
        "web/src/components/**/*.{ts,tsx}",
        "web/src/app/**/*.tsx",
        "web/packages/*/src/components/**/*.{ts,tsx}",
      ],
      rules: {
        "no-restricted-globals": [
          "error",
          {
            name: "fetch",
            message:
              "화면에서 fetch 를 직접 부르지 않는다. lib/ 의 호출 함수를 거친다.",
          },
        ],
      },
    },

    {
      files: ["web/src/**/*.{ts,tsx}", "web/packages/*/src/**/*.{ts,tsx}"],
      rules: { "fos/workspace-imports": "error" },
    },

    {
      // rule-56: 화면 코드가 직접 적은 색을 검사한다. globals.css 는 토큰의 원본이라 보지 않는다.
      files: ["web/src/**/*.{ts,tsx}", "web/packages/*/src/**/*.{ts,tsx}"],
      rules: { "fos/theme-colors": "error" },
    },
    {
      // rule-56: 팩 파일은 토큰 값의 원본이다.
      files: ["web/src/themes/packs/**"],
      rules: { "fos/theme-colors": "off" },
    },

    {
      // rule-59: 브라우저 테스트와 화면 촬영의 고정 대기를 검사한다.
      files: ["web/test/browser/**/*.ts", "web/test/screenshots/**/*.ts"],
      rules: {
        "fos/no-restricted-syntax": [
          "error",
          {
            selector:
              "MemberExpression:matches([property.name='waitForTimeout'], [property.value='waitForTimeout'])",
            message:
              "고정 시간을 기다리지 않는다. 보이는 상태나 응답을 기다리고, 시간이 흘러야 하는 검사는 `page.clock` 으로 넘긴다.",
          },
        ],
      },
    },

    {
      // rule-59: 앱 코드는 상위 경로 대신 별칭으로 import 한다.
      files: ["web/src/**/*.{ts,tsx}"],
      rules: {
        "no-restricted-imports": [
          "error",
          {
            patterns: [
              {
                // ESLint 의 `group: ["../*"]` 와 같다. oxlint 의 group 은 `../../x` 를 잡지 않아 정규식으로 쓴다.
                regex: "^\\.\\./",
                message: "상위 경로 대신 `@/` 로 import 한다.",
              },
            ],
          },
        ],
      },
    },
    {
      // rule-59: 위 Node 런타임 모듈은 별칭 검사에서 제외한다. oxlint 의 override 에는 ignores 가 없어 규칙을 끈다.
      files: NODE_TEST_READ_FILES,
      rules: { "no-restricted-imports": "off" },
    },

    {
      // rule-42: 실패시키지 않는 경고다.
      files: ["web/src/**/*.{ts,tsx}", "web/packages/*/src/**/*.{ts,tsx}"],
      rules: {
        "max-lines-per-function": [
          "warn",
          { max: 150, skipBlankLines: true, skipComments: true },
        ],
      },
    },
  ],
};
