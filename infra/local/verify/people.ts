// 슬롯에 들어온 사람과, 그 사람으로 Control Plane 을 부를 토큰이다. 토큰은 슬롯이 만든 비밀값으로 만들고 출력하지 않는다.
import {
  LocalApiError,
  adminToken,
  call,
  firstAdminEmail,
  userToken,
} from "../shared/api.ts";

export type SlotPerson = {
  /** 출력에 쓰는 이름이다. 출력을 공개 문서에 옮겨도 되게 메일 주소와 이름을 넣지 않는다. */
  name: string;
  email: string;
  evaluation: boolean;
  token: string;
};

type PersonView = {
  id: number;
  email: string;
  enabled: boolean;
  joined: boolean;
  evaluation: boolean;
};

/**
 * 켜져 있고 한 번이라도 들어온 사람이다. 들어온 적이 없는 사람의 토큰으로 부르면 그 사용자가 새로 생기므로 뺀다.
 */
export async function slotPeople(
  request: typeof call = call,
): Promise<SlotPerson[]> {
  const response = await request(adminToken(), "GET", "/admin/people");
  if (!response.ok)
    throw new LocalApiError(
      `슬롯의 사용자를 읽지 못했다 (HTTP ${response.status})`,
    );
  const admin = firstAdminEmail().toLowerCase();
  return ((await response.json()) as PersonView[])
    .filter((it) => it.enabled && it.joined)
    .map((it) => ({
      name: it.evaluation
        ? "평가 사용자"
        : it.email.toLowerCase() === admin
          ? "관리자"
          : `사용자 ${it.id}`,
      email: it.email,
      evaluation: it.evaluation,
      token: userToken(it.email),
    }));
}
