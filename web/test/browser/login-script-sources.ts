import type { Page } from "@playwright/test";
import { loginForm } from "../../../browser-image/service/login-form.ts";
import { loginScreenExpression } from "../../../browser-image/service/login-screen.ts";

export type LoginScriptSource = {
  name: string;
  evaluate(page: Page, command: unknown): Promise<unknown>;
  expression(command: unknown): string;
};

function source(script: (command: unknown) => unknown): LoginScriptSource {
  return {
    name: "브라우저 서비스",
    evaluate: (page, command) => page.evaluate(script, command),
    expression: (command) =>
      `(${script.toString()})(${JSON.stringify(command)})`,
  };
}

export const loginFormSources = [source(loginForm)];
export const loginScreenSources: LoginScriptSource[] = [
  {
    name: "브라우저 서비스",
    evaluate: (page, command) => page.evaluate(loginScreenExpression(command)),
    expression: loginScreenExpression,
  },
];
