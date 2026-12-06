import { dirname, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const web = fileURLToPath(new URL("../", import.meta.url));
const app = resolve(web, "src");
const packages = resolve(web, "packages");
const adminPackage = resolve(packages, "admin");
const adminRoutes = ["app/admin", "app/api/admin"].map((route) =>
  resolve(app, route),
);

function includes(directory, file) {
  const entry = relative(directory, file);
  return entry !== ".." && !entry.startsWith("../");
}

function messageFor(file, specifier) {
  const workspace = includes(packages, file);
  if (specifier.startsWith("@/")) {
    if (workspace) return "`@/` 별칭은 앱 코드에서만 쓴다.";
    if (specifier.slice(2).split(/[/\\]/).includes(".."))
      return "`@/` 별칭에는 상위 디렉터리 경로(`..`)를 쓸 수 없다.";
    return;
  }

  const adminImport =
    specifier === "@fos/admin" || specifier.startsWith("@fos/admin/");
  const mayUseAdmin =
    includes(adminPackage, file) ||
    adminRoutes.some((route) => includes(route, file));
  if (adminImport && !mayUseAdmin)
    return "관리자 패키지는 관리자 라우트에서만 가져온다.";

  if (!specifier.startsWith(".")) return;
  const target = resolve(dirname(file), specifier);
  if (workspace) {
    const owner = resolve(packages, relative(packages, file).split("/")[0]);
    if (!includes(owner, target))
      return "다른 패키지는 패키지 이름으로 가져온다.";
  } else if (includes(adminPackage, target)) {
    return "관리자 패키지는 패키지 이름으로 가져온다.";
  }
}

export const workspaceImportRule = {
  create(context) {
    function check(source, mustBeStatic = false) {
      const specifier =
        source?.type === "TemplateLiteral" && source.expressions.length === 0
          ? source.quasis[0].value.cooked
          : source?.value;
      const message =
        typeof specifier === "string"
          ? messageFor(context.filename, specifier)
          : mustBeStatic && "가져올 모듈의 경로는 문자열 리터럴로 적는다.";
      if (message) context.report({ node: source, message });
    }

    return {
      ImportDeclaration: (node) => check(node.source),
      ExportNamedDeclaration: (node) => check(node.source),
      ExportAllDeclaration: (node) => check(node.source),
      ImportExpression: (node) => check(node.source, true),
      TSImportType: (node) => check(node.source),
      TSExternalModuleReference: (node) => check(node.expression),
      "CallExpression[callee.name='require']": (node) =>
        check(node.arguments[0], node.arguments.length > 0),
    };
  },
};
