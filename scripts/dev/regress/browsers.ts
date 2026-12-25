// 이 슬롯에서 켜진 브라우저를 Control Plane 으로 모두 끈다.
import { adminToken, call } from "../../../infra/local/shared/api.ts";
import { RegressError } from "./error.ts";

/** 켜지거나 꺼지는 중인 브라우저가 끝나기를 기다리는 상한이다. 끄기 하나는 30초까지 걸린다. */
const STOP_WAIT_MS = 90_000;

/** 아직 꺼지지 않은 브라우저의 상태다. 서버는 다른 상태도 준다. */
const LIVE = new Set(["STARTING", "RUNNING", "STOPPING"]);

/** 이 슬롯에서 켜진 브라우저를 모두 관리자 끄기로 끈다. 켜지거나 꺼지는 중이면 끝날 때까지 기다린다. */
export async function stopRunningBrowsers(
  request: typeof call = call,
  token: string = adminToken(),
  pollMs = 1_000,
): Promise<void> {
  const deadline = Date.now() + STOP_WAIT_MS;
  for (;;) {
    const response = await request(token, "GET", "/admin/browsers");
    if (!response.ok)
      throw new RegressError(
        `켜진 브라우저를 읽지 못했다: HTTP ${response.status}`,
      );
    const rows = (await response.json()) as { id: number; status: string }[];
    const left = rows.filter(({ status }) => LIVE.has(status));
    if (left.length === 0) return;
    if (Date.now() > deadline)
      throw new RegressError("켜진 브라우저를 Control Plane 으로 끄지 못했다");
    // 다른 전이와 겹쳐 거절되면 다음 차례에 다시 읽는다
    for (const { id, status } of left)
      if (status === "RUNNING")
        await request(token, "POST", `/admin/browsers/${id}/stop`);
    await new Promise((done) => setTimeout(done, pollMs));
  }
}
