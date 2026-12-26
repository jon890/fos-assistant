// 새 SQL 의 컬럼 정의와 테이블 옵션에서 COMMENT 를 확인한다.
// 실제 적용 후 스키마는 MysqlMigrationTest 가 확인한다.
const TOKEN =
  /\/\*[\s\S]*?\*\/|--(?=\s|$)[^\r\n]*|#[^\r\n]*|'(?:''|\\[\s\S]|[^'\\])*'|"(?:""|\\[\s\S]|[^"\\])*"|`(?:``|[^`])*`|[\w$\p{L}]+|[^\s]/gu;
const CONSTRAINT =
  /^(?:CONSTRAINT|PRIMARY|UNIQUE|FOREIGN|KEY|INDEX|CHECK|FULLTEXT|SPATIAL)$/i;

function sqlTokens(sql) {
  return (sql.match(TOKEN) ?? []).filter(
    (token) => !/^(?:\/\*|--|#)/.test(token),
  );
}

/** 타입의 길이, 함수 인자 등의 괄호 안에 있는 구분자는 무시한다. */
function splitAt(tokens, delimiter) {
  const parts = [[]];
  let depth = 0;
  for (const token of tokens) {
    if (token === delimiter && depth === 0) {
      parts.push([]);
      continue;
    }
    parts.at(-1).push(token);
    if (token === "(") depth++;
    if (token === ")") depth--;
  }
  return parts;
}

function closingParenthesis(tokens, start) {
  let depth = 0;
  for (let index = start; index < tokens.length; index++) {
    if (tokens[index] === "(") depth++;
    if (tokens[index] === ")" && --depth === 0) return index;
  }
  return -1;
}

function hasComment(tokens, allowEquals = false) {
  let depth = 0;
  for (let index = 0; index < tokens.length; index++) {
    const token = tokens[index];
    if (token === "(") depth++;
    if (token === ")") depth--;
    if (depth !== 0 || token.toUpperCase() !== "COMMENT") continue;
    const value =
      tokens[index + (allowEquals && tokens[index + 1] === "=" ? 2 : 1)];
    // information_schema 에서 MySQL TRIM 은 양끝의 공백 문자(스페이스)를 지운다.
    if (
      value &&
      /^['"]/.test(value) &&
      /[^ ]/.test(value.slice(1, -1).replace(/\\ /g, " "))
    )
      return true;
  }
  return false;
}

function missingColumnComments(table, definitions) {
  return definitions
    .filter(
      ([name, ...options]) =>
        name && !CONSTRAINT.test(name) && !hasComment(options),
    )
    .map(([name]) => "컬럼 " + table + "." + name);
}

export function missingMigrationComments(sql) {
  const missing = [];
  for (const [action, object, ...tokens] of splitAt(sqlTokens(sql), ";")) {
    if (object?.toUpperCase() !== "TABLE") continue;
    const optionalIf = tokens[0]?.toUpperCase() === "IF" ? 3 : 0;
    const qualifiedName = tokens[optionalIf + 1] === "." ? 3 : 1;
    const afterName = optionalIf + qualifiedName;
    const table = tokens.slice(optionalIf, afterName).join("");
    const body = tokens.slice(afterName);
    if (action.toUpperCase() === "CREATE" && body[0] === "(") {
      const end = closingParenthesis(body, 0);
      if (end < 0) continue;
      missing.push(
        ...missingColumnComments(table, splitAt(body.slice(1, end), ",")),
      );
      if (!hasComment(body.slice(end + 1), true))
        missing.push("테이블 " + table);
    }
    if (action.toUpperCase() === "ALTER") {
      for (const [operation, ...definition] of splitAt(body, ",")) {
        if (operation?.toUpperCase() !== "ADD") continue;
        if (definition[0]?.toUpperCase() === "COLUMN") definition.shift();
        const end =
          definition[0] === "(" ? closingParenthesis(definition, 0) : -1;
        const columns =
          end < 0 ? [definition] : splitAt(definition.slice(1, end), ",");
        missing.push(...missingColumnComments(table, columns));
      }
    }
  }
  return missing;
}
