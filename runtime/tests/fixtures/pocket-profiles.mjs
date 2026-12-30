// Follow the same shared Kotlin launch overlay for Web and safe mode. The
// optional source allows recovery probes to exercise older, standalone profiles.
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const sourceDir = new URL('../../../app/android/app/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/runtime/', import.meta.url);
const defaults = await readFile(new URL('LocalWebDefaults.kt', sourceDir), 'utf8');

export async function launchOverlay(safe, source) {
  source ??= safe ? await readFile(new URL('SafeMode.kt', sourceDir), 'utf8') : defaults;
  const key = safe ? 'OVERLAY_YAML' : 'YAML';
  const match = source.match(new RegExp('const val ' + key + ' = """([\\s\\S]*?)"""([^\\r\\n]*)'));
  assert.ok(match, 'Missing ' + key);
  if (safe && !match[2].trim()) return match[1];
  assert.equal(match[2].trim(), safe ? '+ LocalWebDefaults.REPORTING' : '+ REPORTING');
  const reporting = defaults.match(/const val REPORTING = """([\s\S]*?)"""/);
  assert.ok(reporting, 'Missing shared reporting policy');
  return match[1] + reporting[1];
}
