// pi-acp 0.0.36 uses inline terminal notifications. No terminal RPC or
// command execution is needed. Leave ordinary ACP tools and permissions alone.
export function patchPiTerminal(source) {
  const start = source.indexOf('var AcpTranslator = class {');
  const end = source.indexOf('\n};', start);
  if (start < 0 || end < 0) throw new Error('Review Pi terminal translation against the new bundle');
  let translator = source.slice(start, end);
  const edit = (from, to) => {
    if (translator.split(from).length !== 2) throw new Error('Review Pi terminal translation near ' + from);
    translator = translator.replace(from, () => to);
  };
  const open = '    this.tools.set(call.toolCallId, { step: this.step, name, todo, call: { toolCallId: call.toolCallId }, output: "" });';
  const emit = '    events.push({ type: "tool.call", seq: ++this.seq, turn: this.turn, step: this.step, callId: call.toolCallId, name, argsJson: JSON.stringify(acpToolInput(call)), presentation: todo ? { card: "todo" } : acpCallPresentation(call, this.paths), time: now() });';
  edit(open + '\n' + emit, `    const tool = { step: this.step, name, todo, call: { toolCallId: call.toolCallId }, output: "" };
    this.tools.set(call.toolCallId, tool);
    const id = call.toolCallId;
    if (this.agentKey === "pi" && call.kind === "execute" && typeof id === "string" && id &&
        call._meta?.terminal_info?.terminal_id === id &&
        call.content?.length === 1 && call.content[0]?.type === "terminal" && call.content[0].terminalId === id) {
      tool.pi = { pending: true };
    } else events.push(this.startTool(tool, call));`);
  edit('  toolUpdate(call) {', `  startTool(tool, call, update) {
    const { step, name, todo } = tool;
    const input = acpToolInput(call);
    const presentation = todo ? { card: "todo" } : acpCallPresentation(call, this.paths);
    if (tool.pi) {
      tool.pi.pending = false;
      // Only tool_execution_start has the complete live command. Pending
      // titles are partial arguments. A display label is never an approval.
      const command = call.rawInput != null ? string(input?.command) :
        update.status === "in_progress" && update.kind === "execute" ? string(update.title) : void 0;
      if (command?.trim() && (call.rawInput != null || command.trim().toLowerCase() !== "bash")) presentation.command = command;
    }
    return { type: "tool.call", seq: ++this.seq, turn: this.turn, step, callId: call.toolCallId, name, argsJson: JSON.stringify(input), presentation, time: now() };
  }
  toolUpdate(call) {`);
  const merge = '    tool.call = { ...tool.call, ...Object.fromEntries(Object.entries(call).filter(([, value]) => value != null)) };';
  edit(merge, `    const pi = tool.pi;
    const output = pi && call._meta?.terminal_output;
    const exit = pi && call._meta?.terminal_exit;
    if (pi && ((call.kind != null && call.kind !== "execute") ||
        [output, exit, call._meta?.terminal_info].some((part) => part != null && part.terminal_id !== call.toolCallId))) return [];
` + merge + `
    if (pi?.pending && tool.call.status === "pending") return [];
    const started = pi?.pending ? this.startTool(tool, tool.call, call) : void 0;
    if (Number.isSafeInteger(exit?.exit_code)) pi.exitCode = exit.exit_code;
    if (typeof exit?.signal === "string" && exit.signal) pi.signal = exit.signal;`);
  edit(`    const appended = text2.startsWith(tool.output) ? text2.slice(tool.output.length) : "";
    if (appended !== "") tool.output = text2;`, `    // _meta.terminal_output.data is a delta, not a cumulative snapshot.
    const appended = typeof output?.data === "string" ? piTerminalTail(output.data) :
      text2.startsWith(tool.output) ? text2.slice(tool.output.length) : "";
    if (appended !== "") tool.output = pi ? piTerminalTail(appended, tool.output, tool.call.status === "in_progress") : text2;`);
  const stream = '    const events = appended === "" ? [] : [{ type: "tool.output", callId: call.toolCallId, text: appended, time: now() }];';
  edit(stream, stream + '\n    if (started) events.unshift(started);');
  edit(`    const call = tool.call;
    const isError = call.status !== "completed";`, `    const pi = tool.pi;
    if (pi?.pending) {
      // The turn ended while arguments were still streaming. No execution.
      this.settledTools.add(callId);
      return [];
    }
    const call = pi ? { ...tool.call, rawOutput: tool.output || tool.call.rawOutput || "" } : tool.call;
    const isError = call.status !== "completed" || Boolean(pi?.exitCode || pi?.signal);`);
  const items = '    const items = tool.todo && !isError ? agyTodoItems(call.rawInput) : void 0;';
  edit(items, `    if (pi) {
      if (isError && text2) result.errorText = text2;
      // The adapter substitutes 1 when it cannot read Pi's real exit code.
      // Keep the original status line without reporting a conflicting code.
      const fallback = pi.exitCode === 1 && call.status === "failed" &&
        /(?:^|\\n\\n)Command exited with code [1-9]\\d*$/.test(text2);
      if (pi.exitCode !== void 0 && !fallback) result.presentation.exitCode = pi.exitCode;
      if (pi.signal) result.presentation.signal = pi.signal;
    }
` + items);
  return source.slice(0, start) + piTerminalTail.toString() + '\n' + translator + source.slice(end);
}

// Pi retains 50 KiB plus a tail often containing the full output file path.
// Bound both individual notifications and the aggregate, keeping UTF-8 intact.
function piTerminalTail(delta, previous = "", running = false) {
  let text = previous + delta;
  // A live Pi snapshot never exceeds 50 KiB or 2000 lines. When the
  // window shifts, pi-acp sends the entire new tail as its next delta.
  // Final deltas can be just the status/file footer, so always append them.
  if (running && previous && Buffer.byteLength(previous) <= 51200 &&
      (Buffer.byteLength(text) > 51200 || text.split("\n", 2002).length > (text.endsWith("\n") ? 2001 : 2000))) {
    text = delta;
  }
  const budget = 65536;
  if (text.length <= budget / 3) return text;
  const bytes = Buffer.from(text);
  if (bytes.length <= budget) return text;
  let first = bytes.length - budget + 4;
  while ((bytes[first] & 192) === 128) first++;
  return "…\n" + bytes.toString("utf8", first);
}
