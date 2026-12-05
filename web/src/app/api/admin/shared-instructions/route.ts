import { sharedInstructionRead } from "@/app/api/admin/shared-instructions/route-helper";

/** 관리자. 그룹의 공통 지침 절 목록이다. 읽지 못한 줄이 있으면 500 `SHARED_INSTRUCTION_UNREADABLE` 을 그대로 넘긴다. */
export async function GET() {
  return sharedInstructionRead();
}
