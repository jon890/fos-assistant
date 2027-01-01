// Hosted synthetic product fixture. It never imports ordinary slot/account configuration.
import { randomBytes } from "node:crypto";
import {
  cpSync,
  lstatSync,
  mkdirSync,
  realpathSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import type { DisposableClaimView } from "../disposable-claims.ts";
import { fixtureBindMounts, type Role } from "../disposable-test/topology.ts";
import { fixtureDatabaseNames } from "../disposable-test/docker.ts";

export const PRODUCT_RESERVE_GIB = 4;
export const SENTINEL_RESERVE_GIB = 3;
export const HOST_RESERVE_GIB = 2;
export const PRODUCT_PORT = 9119;
export const PRODUCT_PROFILE = "local-admin";
export const EVAL_PROFILE = "evaluation";
export const SYNTHETIC_DASHBOARD_TOKEN = "fake-dashboard-token";

export type ProductInputs = {
  jar: string;
  webImage: string;
  authImage: string;
  jreImage: string;
  sourceCommit: string;
};
export type ProductSeed = {
  inputs: ProductInputs;
  email: string;
  jwt: string;
  auth: string;
  dbPassword: string;
  evalPassword: string;
};
function secret(): string {
  return randomBytes(32).toString("hex");
}
function privateFile(file: string, content: string): void {
  writeFileSync(file, content, { mode: 0o600, flag: "wx" });
}

export function productSeed(
  inputs: ProductInputs,
  claim: DisposableClaimView,
  repo: string,
): ProductSeed {
  if (
    !/^[0-9a-f]{40}$/.test(inputs.sourceCommit) ||
    claim.adminEmail !== "regress@quality.invalid" ||
    !/^sha256:[0-9a-f]{64}$/.test(inputs.webImage) ||
    !/^sha256:[0-9a-f]{64}$/.test(inputs.authImage) ||
    !/^(?:docker\.io\/library\/)?eclipse-temurin@sha256:[0-9a-f]{64}$/.test(
      inputs.jreImage,
    ) ||
    inputs.jar !== join(repo, "backend/app/build/libs/app.jar") ||
    realpathSync(inputs.jar) !== inputs.jar ||
    !lstatSync(inputs.jar).isFile()
  )
    throw new Error("synthetic product input invalid");
  const root = claim.dataRoot;
  for (const dir of [
    "product-artifacts",
    "product-artifacts/bundles",
    "product-private",
    "product-private/keys",
    "product-shared",
    "product-shared/attachments",
    "product-shared/artifacts",
    "product-shared/skills",
  ])
    mkdirSync(join(root, dir), { mode: 0o700 });
  cpSync(inputs.jar, join(root, "product-artifacts/app.jar"), {
    errorOnExist: true,
    force: false,
  });
  cpSync(
    join(repo, "test/e2e/fixtures/quality-bundles/e2e.json"),
    join(root, "product-artifacts/bundles/e2e.json"),
    { errorOnExist: true, force: false },
  );
  cpSync(
    join(
      repo,
      "backend/core/src/testFixtures/resources/pricing/models-dev-sample.json",
    ),
    join(root, "product-artifacts/pricing.json"),
    { errorOnExist: true, force: false },
  );
  const seed = {
    inputs,
    email: claim.adminEmail,
    jwt: secret(),
    auth: secret(),
    dbPassword: secret(),
    evalPassword: secret(),
  };
  privateFile(
    join(root, "product-private/kek.keys"),
    `fixture-kek:${randomBytes(32).toString("base64")}\n`,
  );
  return seed;
}

/** Names and grants are confined to two fresh schemas on this generation's very own MySQL. */
export function productDatabaseSql(
  generation: string,
  seed: ProductSeed,
): string {
  const db = fixtureDatabaseNames(generation);
  const valid = /^[0-9a-f]{64}$/;
  if (!valid.test(seed.dbPassword) || !valid.test(seed.evalPassword))
    throw new Error("synthetic DB password invalid");
  return `CREATE DATABASE ${db.app} CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE DATABASE ${db.evaluation} CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE USER 'fixture_app'@'%' IDENTIFIED BY '${seed.dbPassword}'; CREATE USER 'fixture_eval'@'%' IDENTIFIED BY '${seed.evalPassword}'; GRANT ALL PRIVILEGES ON ${db.app}.* TO 'fixture_app'@'%'; GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,ALTER,INDEX,REFERENCES ON ${db.evaluation}.* TO 'fixture_eval'@'%';`;
}

/** Only synthetic, fixed service/address definitions; no inheritance from host env or user config. */
export function productContainer(
  role: Role,
  seed: ProductSeed,
  claim: DisposableClaimView,
  project: string,
  node: string,
): { args: string[]; env: Record<string, string> } | undefined {
  if (
    role !== "backend" &&
    role !== "hermes" &&
    role !== "web" &&
    role !== "browser"
  )
    return undefined;
  if (project !== "fos-local-" + claim.slot)
    throw new Error("synthetic product project invalid");
  // A's browser is still only a synthetic marker, not Chromium. The fixture-only dependency image also encodes Auth.js cookies; the actual standalone Web image is unchanged.
  if (role === "browser")
    return {
      args: [
        "--memory",
        "256m",
        "--workdir",
        "/app",
        seed.inputs.authImage,
        "node",
        "-e",
        "setInterval(()=>{},1000)",
      ],
      env: {},
    };
  const db = fixtureDatabaseNames(claim.generation);
  const env: Record<string, string> =
    role === "backend"
      ? {
          SPRING_FLYWAY_ENABLED: "true",
          SPRING_JPA_HIBERNATE_DDL_AUTO: "validate",
          DB_URL: `jdbc:mysql://${project}-mysql:3306/${db.app}`,
          DB_USERNAME: "fixture_app",
          DB_PASSWORD: seed.dbPassword,
          EVAL_DB_URL: `jdbc:mysql://${project}-mysql:3306/${db.evaluation}`,
          EVAL_DB_USERNAME: "fixture_eval",
          EVAL_DB_PASSWORD: seed.evalPassword,
          ASSISTANT_JWT_SECRET: seed.jwt,
          ASSISTANT_FIRST_ADMIN_EMAIL: seed.email,
          ASSISTANT_FIRST_ADMIN_DISPLAY_NAME: "Synthetic Administrator",
          ASSISTANT_FIRST_ADMIN_HERMES_PROFILE: PRODUCT_PROFILE,
          HERMES_DASHBOARD_BASE_URL: `http://${project}-hermes:${PRODUCT_PORT}`,
          HERMES_SHARED_LISTENER_BASE_URL: `http://${project}-hermes:${PRODUCT_PORT}`,
          HERMES_DASHBOARD_TOKEN: SYNTHETIC_DASHBOARD_TOKEN,
          HERMES_PROFILE_KEY_DIR: "/data/private/keys",
          ASSISTANT_DATA_ENCRYPTION_KEK_FILE: "/data/private/kek.keys",
          ASSISTANT_DATA_ENCRYPTION_ACTIVE_KEK_ID: "fixture-kek",
          ASSISTANT_DATA_ENCRYPTION_REQUIRED: "true",
          ASSISTANT_ATTACHMENT_ROOT: "/data/shared/attachments",
          ASSISTANT_ATTACHMENT_AGENT_ROOT: "/data/shared/attachments",
          ASSISTANT_ARTIFACT_ROOT: "/data/shared/artifacts",
          ASSISTANT_ARTIFACT_AGENT_ROOT: "/data/shared/artifacts",
          ASSISTANT_SKILL_ROOT: "/data/shared/skills",
          ASSISTANT_SKILL_AGENT_ROOT: "/data/shared/skills",
          ASSISTANT_PRICING_CATALOG: "/product/pricing.json",
          ASSISTANT_PRICING_SYNC_CRON: "-",
          ASSISTANT_BROWSER_ENABLED: "false",
          ASSISTANT_TASKCATALOG_SUGGESTIONS_ENABLED: "false",
          ASSISTANT_PEOPLE_DEFAULTTOOLSETS: "",
          ASSISTANT_QUALITY_BUNDLE_LOCATION: "file:/product/bundles/",
          ASSISTANT_QUALITY_EVAL_TIMEOUT_OVERRIDE: "30s",
          ASSISTANT_RUNTIME_ACP_ENABLED: "false",
        }
      : role === "hermes"
        ? {
            FIXTURE_BACKEND_URL: `http://${project}-backend:8080`,
          }
        : {
            CONTROL_PLANE_BASE_URL: `http://${project}-backend:8080`,
            ASSISTANT_JWT_SECRET: seed.jwt,
            AUTH_SECRET: seed.auth,
            AUTH_GOOGLE_ID: "synthetic-invalid-not-an-account",
            AUTH_GOOGLE_SECRET: "synthetic-invalid-not-an-account",
            AUTH_TRUST_HOST: "true",
            AUTH_URL: `http://${project}-web:3000`,
            AUTH_COOKIE_PREFIX: `authjs-${claim.slot}`,
            NEXT_TELEMETRY_DISABLED: "1",
          };
  const mount = fixtureBindMounts(role, claim.dataRoot, true).flatMap((m) => [
    "--mount",
    `type=bind,source=${m.Source},target=${m.Destination}${m.RW ? "" : ",readonly"}`,
  ]);
  return {
    args: [
      "--memory",
      role === "backend" ? "1792m" : role === "web" ? "384m" : "256m",
      ...Object.keys(env).flatMap((key) => ["--env", key]),
      ...mount,
      ...(role === "backend"
        ? [
            seed.inputs.jreImage,
            "java",
            "-XX:MaxRAMPercentage=60",
            "-jar",
            "/product/app.jar",
          ]
        : role === "hermes"
          ? [
              node,
              "node",
              "/fixture/infra/local/stack/disposable-full/fake-runtime.ts",
            ]
          : [seed.inputs.webImage]),
    ],
    env,
  };
}
