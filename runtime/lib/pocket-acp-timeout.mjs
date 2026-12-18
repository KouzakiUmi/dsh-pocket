// Bound only configuration requests. AcpConnection removes aborted waiters
// from pending so a delayed reply cannot apply an obsolete snapshot.
export function patchAcpTimeout(source) {
  const before = `      if (connection !== agent) throw new Error("The agent connection was replaced");
      receive?.(result);
    });`;
  const after = `      if (connection !== agent) throw new Error("The agent connection was replaced");
      receive?.(result);
    }, void 0, AbortSignal.timeout(10_000));`;
  if (source.split(before).length !== 2 || !source.includes('request(method, params, receive, receiveError, signal)')) {
    throw new Error('Review the ACP config timeout and cancellation support against the new bundle');
  }
  return source.replace(before, after);
}
