// 코드 규칙: rule-55, rule-59. oxlint 가 JS 플러그인으로 읽는 이 저장소의 규칙이다.
// oxlint 에 없는 규칙만 둔다. 설정은 저장소 root 의 oxlint.config.ts 가 갖고, 잡아야 할 위반은 web/test/node/lint-rules.test.ts 가 지킨다.
import { workspaceImportRule } from "./workspace-import-rule.mjs";

// ESLint 의 no-restricted-syntax 와 같은 옵션을 받는다. oxlint 는 이 규칙을 기본 제공하지 않는다.
// 옵션 하나는 `{ selector, message }` 이고 selector 는 ESLint 와 같은 esquery 문법이다.
const restrictedSyntaxRule = {
  meta: {
    schema: {
      type: "array",
      items: {
        type: "object",
        properties: {
          selector: { type: "string" },
          message: { type: "string" },
        },
        required: ["selector", "message"],
        additionalProperties: false,
      },
    },
  },
  create(context) {
    const handlers = {};
    for (const { selector, message } of context.options) {
      handlers[selector] = (node) => context.report({ node, message });
    }
    return handlers;
  },
};

// Next.js 의 ESLint 규칙 no-location-assign-relative-destination 을 옮긴 것이다(MIT, @next/eslint-plugin-next 16.4.6).
// oxlint 에 없고, 원래 플러그인을 불러오면 쓰지 않는 ESLint 가 peer 의존으로 함께 설치되어 옮겨 둔다.
// 원본과 달리 변수는 `const` 로 선언하며 바로 준 값만 따라간다.
const ABSOLUTE_URL = /^(?:[a-z][\d+.a-z-]*:|\/\/)/i;
const LOCATION_OWNERS = new Set(["window", "globalThis", "document", "self"]);

function isNamedMember(node, name) {
  if (node.type !== "MemberExpression") return false;
  return node.computed
    ? node.property.type === "Literal" && node.property.value === name
    : node.property.type === "Identifier" && node.property.name === name;
}

/** `location`, `window.location` 같은 식에서 맨 앞 전역 이름을 낸다. */
function locationRoot(node) {
  if (node.type === "Identifier" && node.name === "location") return node;
  if (
    isNamedMember(node, "location") &&
    node.object.type === "Identifier" &&
    LOCATION_OWNERS.has(node.object.name)
  )
    return node.object;
  return null;
}

/** 지역 변수로 가리지 않은 전역 이름인지 본다. */
function isGlobal(sourceCode, identifier) {
  const variable = sourceCode.scopeManager.scopes[0].set.get(identifier.name);
  if (!variable || variable.defs.length > 0) return false;
  return variable.references.some(
    (reference) => reference.identifier === identifier,
  );
}

/** 값의 앞부분을 코드만 보고 알 수 있으면 그 문자열을 낸다. */
function staticPrefix(node, sourceCode) {
  if (node.type === "Literal" && typeof node.value === "string")
    return node.value;
  if (node.type === "TemplateLiteral")
    return node.quasis[0].value.cooked ?? node.quasis[0].value.raw;
  if (node.type === "BinaryExpression" && node.operator === "+")
    return staticPrefix(node.left, sourceCode);
  if (node.type === "Identifier") {
    let scope = sourceCode.getScope(node);
    while (scope && !scope.set.has(node.name)) scope = scope.upper;
    const definition = scope?.set.get(node.name)?.defs.at(-1);
    if (definition?.type !== "Variable" || definition.parent.kind !== "const")
      return null;
    return definition.node.init
      ? staticPrefix(definition.node.init, sourceCode)
      : null;
  }
  return null;
}

const locationAssignRule = {
  create(context) {
    const { sourceCode } = context;
    function check(node, target, value, expression) {
      const root = locationRoot(target);
      if (!root || !isGlobal(sourceCode, root)) return;
      const prefix = staticPrefix(value, sourceCode);
      if (prefix === null || ABSOLUTE_URL.test(prefix)) return;
      context.report({
        node,
        message: `앱 안의 화면으로 갈 때 \`${expression}\` 를 쓰지 않는다. 렌더 중에는 \`redirect()\`, 이벤트 처리에서는 \`useRouter().push()\` 를 쓴다.`,
      });
    }
    return {
      CallExpression(node) {
        if (
          !isNamedMember(node.callee, "assign") ||
          node.arguments.length === 0
        )
          return;
        const [first] = node.arguments;
        if (first.type === "SpreadElement") return;
        check(
          node,
          node.callee.object,
          first,
          `${sourceCode.getText(node.callee)}()`,
        );
      },
      AssignmentExpression(node) {
        if (!isNamedMember(node.left, "href")) return;
        check(
          node,
          node.left.object,
          node.right,
          sourceCode.getText(node.left),
        );
      },
    };
  },
};

const plugin = {
  meta: { name: "fos" },
  rules: {
    "workspace-imports": workspaceImportRule,
    "no-restricted-syntax": restrictedSyntaxRule,
    "no-location-assign-relative-destination": locationAssignRule,
  },
};

export default plugin;
