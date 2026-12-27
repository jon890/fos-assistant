// 합성 망의 IPv4 주소를 셈한다.

/** IPv4 주소를 32비트 정수로 바꾼다. */
export function ipv4ToNumber(text: string): number {
  const parts = text.split(".");
  if (
    parts.length !== 4 ||
    parts.some((part) => !/^\d{1,3}$/.test(part) || Number(part) > 255)
  )
    throw new Error(`IPv4 주소가 아니다: ${text}`);
  return parts.reduce((value, part) => value * 256 + Number(part), 0);
}

export function numberToIpv4(value: number): string {
  return [24, 16, 8, 0]
    .map((shift) => Math.floor(value / 2 ** shift) % 256)
    .join(".");
}

/** `a.b.c.d/n` 망 안에 주소가 있는지 본다. */
export function inSubnet(address: string, subnet: string): boolean {
  const [network, bits] = subnet.split("/");
  const prefix = Number(bits);
  if (!Number.isInteger(prefix) || prefix < 0 || prefix > 32)
    throw new Error(`망 표기가 아니다: ${subnet}`);
  const size = 2 ** (32 - prefix);
  const start = ipv4ToNumber(network);
  if (start % size !== 0)
    throw new Error(`망 주소에 호스트 비트가 있다: ${subnet}`);
  const value = ipv4ToNumber(address);
  return value >= start && value < start + size;
}
