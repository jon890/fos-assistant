import { Notice } from "@/components/ui/notice";

/** 역할을 읽지 못해 관리자 영역을 열지 못했을 때의 안내다. */
export function UnknownRoleNotice() {
  return (
    <Notice variant="error" role="alert">
      계정 정보를 읽지 못했어요. 잠시 뒤 다시 열어 주세요.
    </Notice>
  );
}
