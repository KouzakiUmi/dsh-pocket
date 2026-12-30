// Pi extension dialogs and other ACP prompts can offer several options with
// the same kind. Never turn a stale or ambiguous answer into the first grant.
export function patchAcpPermissions(source) {
  const start = source.indexOf('async function openAcpSession(');
  const end = source.indexOf('\n}\n', start);
  if (start < 0 || end < 0) throw new Error('Review ACP permission handling against the new bundle');
  let session = source.slice(start, end);
  const edit = (from, to) => {
    if (session.split(from).length !== 2) throw new Error('Review ACP permission handling near ' + from);
    session = session.replace(from, () => to);
  };
  edit('asked.options.find((option) => option.kind === "allow_once")',
    'acpPermissionChoice(asked.options, "allow_once", void 0, "optionId")');
  edit('const wanted = decision.kind === "reject" ? "reject" : decision.kind;\n' +
    '        const option = decision.kind === "allow-always" && decision.optionId !== void 0 ? pending.view.options.find((o) => o.id === decision.optionId) : pending.view.options.find((o) => o.kind === wanted);',
    'const option = acpPermissionChoice(pending.view.options, decision.kind, decision.optionId);');
  return source.slice(0, start) + acpPermissionChoice.toString() + '\n' + session + source.slice(end);
}

function acpPermissionChoice(options, kind, id, key = "id") {
  const matches = options.filter(option => option.kind === kind && (id === void 0 || option[key] === id));
  if (matches.length !== 1) return;
  const value = matches[0][key];
  // The response carries only an id, so it must be unique across kinds too.
  if (typeof value !== "string" || !value.trim() || options.some(option => option !== matches[0] && option[key] === value)) return;
  return matches[0];
}
