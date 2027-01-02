// IMAP 메일함 이름의 글자 표기(RFC 3501 의 modified UTF-7)다. 한글 메일함 이름이 이 표기로 온다.

export function encodeFolderName(name: string) {
  return name.replace(/&|[^\x20-\x7e]+/g, (run) =>
    run === "&"
      ? "&-"
      : `&${Buffer.from(run, "utf16le").swap16().toString("base64").replace(/=+$/, "").replaceAll("/", ",")}-`,
  );
}

export function decodeFolderName(raw: string) {
  return raw.replace(/&([^-]*)-/g, (_run, encoded: string) => {
    if (!encoded) return "&";
    const bytes = Buffer.from(encoded.replaceAll(",", "/"), "base64");
    return bytes
      .subarray(0, bytes.length - (bytes.length % 2))
      .swap16()
      .toString("utf16le");
  });
}
