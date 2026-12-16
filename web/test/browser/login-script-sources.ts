import { readFileSync } from "node:fs";
import type { Page } from "@playwright/test";
import { loginForm } from "../../../browser-image/service/login-form.ts";
import { loginScreen } from "../../../browser-image/service/login-screen.ts";

export type LoginScriptSource = {
  name: string;
  evaluate(page: Page, command: unknown): Promise<unknown>;
  expression(command: unknown): string;
};

function sources(
  imageScript: (command: unknown) => unknown,
  legacyPath: string,
): LoginScriptSource[] {
  const legacy = readFileSync(new URL(legacyPath, import.meta.url), "utf8");
  const expression = (command: unknown) =>
    legacy.replace("__COMMAND__", JSON.stringify(command));

  return [
    {
      name: "이미지 TypeScript",
      evaluate: (page, command) => page.evaluate(imageScript, command),
      expression: (command) =>
        `(${imageScript.toString()})(${JSON.stringify(command)})`,
    },
    {
      name: "Control Plane JavaScript",
      evaluate: (page, command) => page.evaluate(expression(command)),
      expression,
    },
  ];
}

export const loginFormSources = sources(
  loginForm,
  "../../../backend/core/src/main/resources/browser/login-form.js",
);
export const loginScreenSources = sources(
  loginScreen,
  "../../../backend/core/src/main/resources/browser/login-screen.js",
);
