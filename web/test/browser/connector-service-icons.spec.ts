import { readFile } from "node:fs/promises";
import { expect, test } from "./fixtures.ts";

for (const theme of ["light", "dark"] as const) {
  test.describe(theme === "light" ? "밝은 카드" : "어두운 카드", () => {
    test("서비스 아이콘을 정상적으로 읽어 표시한다 @both", async ({
      page,
    }, testInfo) => {
      const connectors = await Promise.all(
        ["gmail", "tossinvest"].map(async (id) => {
          const root = new URL(`../../../connectors/${id}/`, import.meta.url);
          const manifest = JSON.parse(
            await readFile(new URL("assistant.json", root), "utf8"),
          );
          const icon = await readFile(new URL(manifest.icon, root));
          const mediaType = manifest.icon.endsWith(".png")
            ? "image/png"
            : "image/svg+xml";
          return {
            id,
            title: manifest.title,
            description: manifest.description,
            icon: `data:${mediaType};base64,${icon.toString("base64")}`,
            link: manifest.link,
            tier: "experimental",
            readmeUrl: manifest.readme_url,
            linkKind: manifest.link_kind ?? "service",
            myStatus: "DISCONNECTED",
            available: true,
            bindings: [],
            fields: [],
            tools: [],
          };
        }),
      );
      await page.addInitScript(
        (value) => localStorage.setItem("theme", value),
        theme,
      );
      await page.route("**/api/connectors", (route) =>
        route.fulfill({ json: connectors }),
      );
      await page.goto("/connections");
      await expect(page.locator("html")).toHaveClass(
        theme === "dark" ? /\bdark\b/ : /^(?!.*\bdark\b)/,
      );
      await expect(page.getByTestId("connector-icon")).toHaveCount(
        connectors.length,
      );
      // 구역 안의 카드는 서비스 이름 순이라 넣은 순서와 다르다. 카드는 제목으로, 아이콘은 그 카드 안에서 고른다.
      for (const connector of connectors) {
        const card = page.getByTestId("connector-card").filter({
          has: page.locator("[data-slot=card-title]", {
            hasText: connector.title,
          }),
        });
        await expect(card).toHaveCount(1);
        await card.getByTestId("connector-details").locator("summary").click();
        await expect(card.getByTestId("connector-link")).toHaveAttribute(
          "href",
          connector.link,
        );
        await expect(card.getByTestId("connector-readme-link")).toHaveAttribute(
          "href",
          connector.readmeUrl,
        );
        await expect(
          card.getByTestId("connector-readme-link"),
        ).toHaveAccessibleName(
          new RegExp(`플러그인 README.*${connector.title}.*새 탭`),
        );
        const icon = card.getByTestId("connector-icon");
        await expect(icon).toBeVisible();
        await expect(icon).toHaveAttribute("src", connector.icon);
        await expect
          .poll(() =>
            icon.evaluate(
              (element: HTMLImageElement) =>
                element.complete && element.naturalWidth > 0,
            ),
          )
          .toBe(true);
      }
      await page.screenshot({
        path: testInfo.outputPath(`connector-icons-${theme}.png`),
        fullPage: true,
        animations: "disabled",
      });
    });
  });
}
