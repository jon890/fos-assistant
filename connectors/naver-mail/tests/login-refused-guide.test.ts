import { expect, test } from "bun:test";
import { join } from "node:path";

const root = join(import.meta.dir, "..");

const LOGIN_REFUSED_GUIDE =
  "reason 이 login_refused 면 기다리라고만 하지 않고 IMAP 설정, 애플리케이션 비밀번호, 네이버의 계정 보호 조치를 확인하게 합니다. 비밀번호가 틀린 경우에만 새 비밀번호로 다시 연결하면 바로 됩니다.";

test("로그인 거절 안내는 계정 보호 조치도 확인하게 하고, 바로 된다는 말은 비밀번호가 틀린 경우로 좁힌다", async () => {
  const manifest = (await Bun.file(join(root, "assistant.json")).json()) as {
    default_tool_policy: string;
    tools: Record<
      string,
      { risk: string; attended_only: boolean; description: string }
    >;
  };
  const skill = await Bun.file(join(root, "skills/naver-mail/SKILL.md")).text();
  const readme = await Bun.file(join(root, "README.md")).text();
  const design = await Bun.file(
    join(root, "../../docs/features/connectors/naver-mail/design.md"),
  ).text();

  expect(manifest.default_tool_policy).toBe("deny");
  for (const [name, tool] of Object.entries(manifest.tools)) {
    expect(tool.risk, name).toBe("READ");
    expect(tool.attended_only, name).toBe(true);
    expect(tool.description, name).toContain(LOGIN_REFUSED_GUIDE);
  }

  expect(skill).toContain("네이버의 계정 보호 조치");
  expect(skill).toContain(
    "비밀번호가 틀린 경우에만 새 비밀번호로 다시 연결하면 바로 다시 찾을 수 있다",
  );
  expect(skill).not.toContain(
    "비밀번호를 새로 만들어 다시 연결하면 바로 다시 찾을 수 있다",
  );

  expect(readme).toContain(
    "네이버가 계정을 보호 조치했는지도 네이버에서 확인해요",
  );
  expect(readme).toContain(
    "비밀번호가 틀린 경우에만 새 비밀번호로 다시 연결하면 바로 쓸 수 있고",
  );
  expect(design).toContain(
    "바로 다시 연결하면 된다는 말은 비밀번호가 틀린 경우로 좁힌다.",
  );
});
