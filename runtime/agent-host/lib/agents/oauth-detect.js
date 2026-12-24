// Read-only local official OAuth probe per external agent backend.
// Inspects only each CLI's own local credential store without spawning
// processes or letting an active third-party channel mask sign-in state.
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { createRequire } from 'node:module';
import { homedir } from 'node:os';
import { dirname, join, resolve } from 'node:path';

const require = createRequire(import.meta.url);
const DatabaseSync = (() => {
  try { return require('node:sqlite').DatabaseSync; } catch { return undefined; }
})();

const NATIVE_PROTOCOL = {
  claude: 'anthropic',
  codex: 'responses',
  'acp:agy': 'gemini',
  'acp:qwen': 'openai',
};

/** The native wire protocol a backend speaks before any gateway translation. */
export function nativeProtocolOf(backendId) {
  return NATIVE_PROTOCOL[backendId] ?? 'multi';
}

const isRecord = value => typeof value === 'object' && value !== null && !Array.isArray(value);

function resolveHome(env, home) {
  if (home) return home;
  if (env === process.env) return homedir();
  return env.HOME || env.USERPROFILE || homedir();
}

function expandTilde(path, home) {
  if (path === '~') return home;
  if (path?.startsWith('~/')) return join(home, path.slice(2));
  if (path?.startsWith('~\\')) return join(home, path.slice(2));
  return path;
}

const nonEmpty = value => typeof value === 'string' && value.trim().length > 0;
const finiteNumber = value => typeof value === 'number' && Number.isFinite(value);

function readJsonQuiet(file, { jsonc = false, maxBytes } = {}) {
  let source;
  try {
    if (maxBytes !== undefined && statSync(file).size > maxBytes) return undefined;
    source = readFileSync(file, 'utf8');
  } catch {
    return undefined;
  }
  if (maxBytes !== undefined && Buffer.byteLength(source) > maxBytes) return undefined;
  const text = jsonc
    ? source.replace(/^\uFEFF/, '')
      .replace(/"(?:\\.|[^"\\])*"|\/\/[^\n]*/g, match => (match[0] === '"' ? match : ''))
      .replace(/"(?:\\.|[^"\\])*"|,(\s*[}\]])/g, (match, tail) => tail ?? match)
    : source.replace(/^\uFEFF/, '');
  try {
    const parsed = JSON.parse(text);
    return isRecord(parsed) ? parsed : undefined;
  } catch {
    return undefined;
  }
}

function readTextQuiet(file, maxBytes) {
  try {
    if (maxBytes !== undefined && statSync(file).size > maxBytes) return undefined;
    const source = readFileSync(file, 'utf8');
    if (maxBytes !== undefined && Buffer.byteLength(source) > maxBytes) return undefined;
    return source;
  } catch { return undefined; }
}

const TERMINAL_CREDENTIAL_MAX_BYTES = 64 * 1024;

function detectPerch(env, home, platform) {
  const configured = env.PERCH_CLI_AUTH_DIR?.trim();
  if (platform === 'darwin' && !configured) return { status: 'unknown', detail: 'keychain' };
  const dir = expandTilde(configured, home) || join(home, '.perch');
  const session = readJsonQuiet(join(dir, 'cli-auth-session.json'), { maxBytes: TERMINAL_CREDENTIAL_MAX_BYTES });
  if (isRecord(session) && nonEmpty(session.accessToken)) return { status: 'ok', detail: 'oauth-file' };
  return { status: 'missing' };
}

function devinKeyFromToml(text) {
  if (text === undefined) return false;
  for (const line of text.split(/\r?\n/)) {
    const match = /^\s*windsurf_api_key\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s#]+))/u.exec(line);
    if (match && nonEmpty(match[1] ?? match[2] ?? match[3])) return true;
  }
  return false;
}

function detectDevin(env, home, platform) {
  const dataHome = expandTilde(env.XDG_DATA_HOME?.trim(), home) || join(home, '.local', 'share');
  const candidates = [join(dataHome, 'devin', 'credentials.toml')];
  if (platform === 'win32' && env.APPDATA?.trim()) {
    candidates.push(join(env.APPDATA.trim(), 'devin', 'credentials.toml'));
  }
  for (const file of candidates) {
    if (devinKeyFromToml(readTextQuiet(file, TERMINAL_CREDENTIAL_MAX_BYTES))) {
      return { status: 'ok', detail: 'credentials-file' };
    }
  }
  return { status: 'missing' };
}

function detectClaude(env, home, platform) {
  if (env.CLAUDE_CODE_OAUTH_TOKEN?.trim()) return { status: 'ok', detail: 'oauth-env' };
  const configDir = expandTilde(env.CLAUDE_CONFIG_DIR?.trim(), home) || join(home, '.claude');
  const creds = readJsonQuiet(join(configDir, '.credentials.json'));
  if (creds && Object.keys(creds).length > 0) return { status: 'ok', detail: 'credentials-file' };
  if (platform === 'darwin') return { status: 'unknown', detail: 'keychain' };
  return { status: 'missing' };
}

function detectCodex(env, home) {
  const codexHome = expandTilde(env.CODEX_HOME?.trim(), home) || join(home, '.codex');
  const auth = readJsonQuiet(join(codexHome, 'auth.json'));
  if (auth && Object.keys(auth).length > 0) {
    return { status: 'ok', detail: isRecord(auth.tokens) ? 'oauth-file' : 'auth-file' };
  }
  const config = readTextQuiet(join(codexHome, 'config.toml'));
  if (config && /^\s*cli_auth_credentials_store\s*=\s*["'](?:keyring|auto)["']/mu.test(config)) {
    return { status: 'unknown', detail: 'keyring' };
  }
  return { status: 'missing' };
}

const PI_API_ENV_NAMES = new Set([
  'ANTHROPIC_API_KEY', 'ANTHROPIC_AUTH_TOKEN', 'ANTHROPIC_OAUTH_TOKEN',
  'ANT_LING_API_KEY', 'OPENAI_API_KEY', 'DEEPSEEK_API_KEY', 'NVIDIA_API_KEY', 'GEMINI_API_KEY',
  'COPILOT_GITHUB_TOKEN', 'MISTRAL_API_KEY', 'GROQ_API_KEY', 'CEREBRAS_API_KEY', 'XAI_API_KEY',
  'OPENROUTER_API_KEY', 'AI_GATEWAY_API_KEY', 'ZAI_API_KEY', 'ZAI_CODING_CN_API_KEY',
  'OPENCODE_API_KEY', 'RADIUS_API_KEY', 'TYPESAFE_API_KEY', 'HF_TOKEN', 'FIREWORKS_API_KEY',
  'TOGETHER_API_KEY', 'BASETEN_API_KEY', 'KIMI_API_KEY', 'META_API_KEY', 'MINIMAX_API_KEY',
  'MINIMAX_CN_API_KEY', 'MOONSHOT_API_KEY',
  'QWEN_TOKEN_PLAN_TEAM_API_KEY', 'QWEN_TOKEN_PLAN_TEAM_CN_API_KEY',
  'QWEN_TOKEN_PLAN_INDIVIDUAL_API_KEY', 'QWEN_TOKEN_PLAN_INDIVIDUAL_CN_API_KEY',
  'XIAOMI_API_KEY', 'XIAOMI_TOKEN_PLAN_CN_API_KEY', 'XIAOMI_TOKEN_PLAN_AMS_API_KEY',
  'XIAOMI_TOKEN_PLAN_SGP_API_KEY',
]);

function piAgentDir(env, home) {
  const configured = expandTilde(env.PI_CODING_AGENT_DIR?.trim(), home);
  return configured || join(home, '.pi', 'agent');
}

function validPiOAuth(entry) {
  if (!isRecord(entry) || entry.type !== 'oauth' || !nonEmpty(entry.access)) return false;
  // Pi 1.10 requires refresh/expires as well. Keep accepting the old
  // access-only fixture shape when neither optional field was written.
  if (!Object.hasOwn(entry, 'refresh') && !Object.hasOwn(entry, 'expires')) return true;
  return typeof entry.refresh === 'string' && nonEmpty(entry.refresh) && finiteNumber(entry.expires);
}

function validPiApiKey(entry) {
  if (!isRecord(entry) || entry.type !== 'api_key') return false;
  if (!(entry.key === undefined || typeof entry.key === 'string')) return false;
  if (!(entry.env === undefined || (isRecord(entry.env) && Object.values(entry.env).every(value => typeof value === 'string')))) {
    return false;
  }
  return true;
}

function isPiAuthFile(record) {
  if (record === undefined) return true; // Missing auth.json is an empty store.
  return Object.values(record).every(entry => validPiOAuth(entry) || validPiApiKey(entry));
}

function piEnvConfigured(env) {
  for (const name of PI_API_ENV_NAMES) {
    if (nonEmpty(env[name])) return true;
  }
  // Workload identity federation is a configured API credential, not an account login.
  return nonEmpty(env.ANTHROPIC_FEDERATION_RULE_ID) &&
    nonEmpty(env.ANTHROPIC_ORGANIZATION_ID) &&
    nonEmpty(env.ANTHROPIC_IDENTITY_TOKEN_FILE);
}

function detectPiBackedUpProviders(env, home, dataDir) {
  if (!dataDir) return [];
  const dshHome = expandTilde(env.DSH_HOME?.trim(), home) || join(home, '.dsh');
  const credsText = readTextQuiet(join(dshHome, '.credentials.yaml'));
  if (!credsText) return [];
  const scope = createHash('sha256').update(resolve(dirname(dirname(dataDir)))).digest('hex').slice(0, 8).toUpperCase();
  const re = new RegExp(`^[ \\t]+["']?CHANNEL_DSH_GO_${scope}_PI_OAUTH_BACKUP_([A-Z0-9_]+)_TOKEN["']?[ \\t]*:[ \\t]*\\S`, 'gm');
  const providers = [];
  for (const match of credsText.matchAll(re)) providers.push(match[1].toLowerCase());
  return providers;
}

function detectPiState(env, home, dataDir) {
  const agentDir = piAgentDir(env, home);
  const authPath = join(agentDir, 'auth.json');
  const authExists = existsSync(authPath);
  const authRecord = readJsonQuiet(authPath, { jsonc: true });
  const auth = isPiAuthFile(authRecord) && isRecord(authRecord) ? authRecord : {};
  const legacyBackup = dataDir ? (readJsonQuiet(join(dataDir, 'oauth-backup.json')) ?? {}) : {};
  const providers = new Set(detectPiBackedUpProviders(env, home, dataDir));
  let configured = providers.size > 0;

  for (const source of [auth, legacyBackup]) {
    for (const [provider, entry] of Object.entries(source)) {
      if (validPiOAuth(entry)) {
        providers.add(provider);
        configured = true;
      } else if (validPiApiKey(entry) && (nonEmpty(entry.key) || (isRecord(entry.env) && Object.keys(entry.env).length > 0))) {
        configured = true;
      }
    }
  }

  // Pi 1.10 migrates these legacy stores only while auth.json does not exist.
  if (!authExists) {
    const legacyOAuth = readJsonQuiet(join(agentDir, 'oauth.json'), { jsonc: true });
    if (isRecord(legacyOAuth)) {
      for (const [provider, entry] of Object.entries(legacyOAuth)) {
        if (!isRecord(entry)) continue;
        const migrated = { ...entry, type: 'oauth' };
        if (validPiOAuth(migrated)) {
          providers.add(provider);
          configured = true;
        }
      }
    }
    const settings = readJsonQuiet(join(agentDir, 'settings.json'), { jsonc: true });
    if (isRecord(settings?.apiKeys) && Object.values(settings.apiKeys).some(nonEmpty)) configured = true;
  }

  const models = readJsonQuiet(join(agentDir, 'models.json'), { jsonc: true });
  if (isRecord(models?.providers)) {
    for (const provider of Object.values(models.providers)) {
      if (!isRecord(provider)) continue;
      if (nonEmpty(provider.baseUrl) || nonEmpty(provider.apiKey) ||
          (Array.isArray(provider.models) && provider.models.length > 0)) {
        configured = true;
        break;
      }
    }
  }
  if (piEnvConfigured(env)) configured = true;
  return { providers, configured };
}

function detectPi(env, home, dataDir) {
  const { providers } = detectPiState(env, home, dataDir);
  if (providers.size > 0) return { status: 'ok', detail: [...providers].sort().join(',') };
  return { status: 'missing' };
}

const QWEN_OAUTH_BASE_URL = 'https://auth.qwen.ai';
const QWEN_OAUTH_CLIENT_ID = 'qwen-code-cli';
const QWEN_CREDENTIAL_MAX_BYTES = 64 * 1024;
const QWEN_SETTINGS_MAX_BYTES = 256 * 1024;
const QWEN_API_AUTH_TYPES = new Set(['openai', 'openai-responses', 'anthropic', 'gemini', 'vertex-ai']);
const QWEN_PROVIDER_KEY_NAMES = new Set([
  'DASHSCOPE_API_KEY', 'BAILIAN_CODING_PLAN_API_KEY', 'BAILIAN_TOKEN_PLAN_API_KEY',
  'QWENCLOUD_API_KEY', 'QWENCLOUD_TOKEN_PLAN_API_KEY', 'QWEN_TOKEN_PLAN_API_KEY',
  'QWEN_TOKEN_PLAN_TEAM_API_KEY', 'QWEN_TOKEN_PLAN_TEAM_CN_API_KEY',
  'QWEN_TOKEN_PLAN_INDIVIDUAL_API_KEY', 'QWEN_TOKEN_PLAN_INDIVIDUAL_CN_API_KEY',
  'QWEN_CODE_API_KEY', 'QWEN_API_KEY',
]);
const QWEN_GLOBAL_KEY_NAMES = new Set([
  'OPENAI_API_KEY', 'ANTHROPIC_API_KEY', 'GEMINI_API_KEY', 'GOOGLE_API_KEY',
  'OPENROUTER_API_KEY', 'MODELSCOPE_API_KEY', 'DEEPSEEK_API_KEY', 'MOONSHOT_API_KEY', 'KIMI_API_KEY',
]);
const QWEN_PROVIDER_KEY_ENV = /^(?:QWEN|QWENCLOUD|DASHSCOPE|BAILIAN).*(?:API_KEY|TOKEN)$/i;

function qwenHome(env, home) {
  return expandTilde(env.QWEN_HOME?.trim(), home) || join(home, '.qwen');
}

function validQwenOAuth(record) {
  if (!isRecord(record) || !nonEmpty(record.access_token)) return false;
  const optionalFields = ['refresh_token', 'token_type', 'expiry_date'];
  if (!optionalFields.some(key => Object.hasOwn(record, key))) return true; // Existing minimal fixture shape.
  return nonEmpty(record.refresh_token) && nonEmpty(record.token_type) &&
    typeof record.expiry_date === 'number' && Number.isFinite(record.expiry_date) && record.expiry_date > 0;
}

function validQwenSubscription(record) {
  if (!isRecord(record) || !nonEmpty(record.revision)) return false;
  if (record.baseUrl !== QWEN_OAUTH_BASE_URL || record.clientId !== QWEN_OAUTH_CLIENT_ID) return false;
  const tokens = record.tokens;
  if (!isRecord(tokens)) return false;
  if (!nonEmpty(tokens.access_token) || !nonEmpty(tokens.refresh_token)) return false;
  if (tokens.token_type !== undefined && tokens.token_type !== 'Bearer') return false;
  if (tokens.scope !== undefined && typeof tokens.scope !== 'string') return false;
  if (tokens.expires_in !== undefined &&
      !(typeof tokens.expires_in === 'number' && Number.isFinite(tokens.expires_in) && tokens.expires_in > 0)) {
    return false;
  }
  if (tokens.expiresAt !== undefined && !finiteNumber(tokens.expiresAt)) return false;
  return true;
}

function qwenOfficialCreds(dir) {
  const oauth = readJsonQuiet(join(dir, 'oauth_creds.json'), { maxBytes: QWEN_CREDENTIAL_MAX_BYTES });
  if (validQwenOAuth(oauth)) return true;
  const subscription = readJsonQuiet(join(dir, 'subscription_credentials.json'), { maxBytes: QWEN_SETTINGS_MAX_BYTES });
  return validQwenSubscription(subscription);
}

function detectQwen(env, home) {
  if (qwenOfficialCreds(qwenHome(env, home))) return { status: 'ok', detail: 'oauth-file' };
  return { status: 'missing' };
}

function envHasAnyKey(env, names) {
  for (const name of names) if (nonEmpty(env[name])) return true;
  return false;
}

function envHasQwenProviderKey(env) {
  if (envHasAnyKey(env, QWEN_PROVIDER_KEY_NAMES)) return true;
  for (const [key, value] of Object.entries(env)) {
    if (nonEmpty(value) && QWEN_PROVIDER_KEY_ENV.test(key)) return true;
  }
  return false;
}

function envSelectsQwenApi(env) {
  const wantsResponses = nonEmpty(env.OPENAI_WIRE_API) && env.OPENAI_WIRE_API.trim().toLowerCase() === 'responses';
  if (nonEmpty(env.OPENAI_API_KEY) && (nonEmpty(env.OPENAI_MODEL) || nonEmpty(env.QWEN_MODEL)) &&
      (nonEmpty(env.OPENAI_BASE_URL) || wantsResponses)) return true;
  if (nonEmpty(env.GEMINI_API_KEY) && nonEmpty(env.GEMINI_MODEL)) return true;
  if ((nonEmpty(env.GOOGLE_API_KEY) || nonEmpty(env.GOOGLE_CLOUD_PROJECT)) && nonEmpty(env.GOOGLE_MODEL)) return true;
  if (nonEmpty(env.ANTHROPIC_API_KEY) && nonEmpty(env.ANTHROPIC_MODEL) && nonEmpty(env.ANTHROPIC_BASE_URL)) return true;
  return false;
}

function settingsEnvHasQwenKey(settingsEnv) {
  if (!isRecord(settingsEnv)) return false;
  for (const [key, value] of Object.entries(settingsEnv)) {
    if (!nonEmpty(value)) continue;
    if (QWEN_PROVIDER_KEY_NAMES.has(key) || QWEN_GLOBAL_KEY_NAMES.has(key) ||
        /(?:^|_)(?:API_KEY|TOKEN)$/i.test(key)) return true;
  }
  return false;
}

function qwenModelProvidersConfigured(providers, settingsEnv, env) {
  if (!isRecord(providers)) return false;
  const defaults = {
    openai: 'OPENAI_API_KEY',
    'openai-responses': 'OPENAI_API_KEY',
    anthropic: 'ANTHROPIC_API_KEY',
    gemini: 'GEMINI_API_KEY',
    'vertex-ai': 'GOOGLE_API_KEY',
  };
  for (const [protocol, list] of Object.entries(providers)) {
    if (!Array.isArray(list)) continue;
    for (const model of list) {
      if (!isRecord(model) || !nonEmpty(model.id)) continue;
      if (nonEmpty(model.baseUrl)) return true;
      const envKey = nonEmpty(model.envKey) ? model.envKey.trim() : defaults[protocol];
      if (envKey && (nonEmpty(settingsEnv?.[envKey]) || nonEmpty(env[envKey]))) return true;
    }
  }
  return false;
}

function qwenCliConfigured(env, home) {
  const dir = qwenHome(env, home);
  if (qwenOfficialCreds(dir)) return true;
  if (envSelectsQwenApi(env) || envHasQwenProviderKey(env)) return true;
  const settings = readJsonQuiet(join(dir, 'settings.json'), { maxBytes: QWEN_SETTINGS_MAX_BYTES });
  if (!settings) return false;
  const settingsEnv = isRecord(settings.env) ? settings.env : undefined;
  const auth = isRecord(settings.security) && isRecord(settings.security.auth) ? settings.security.auth : undefined;
  if (nonEmpty(auth?.apiKey)) return true;
  if (settingsEnvHasQwenKey(settingsEnv)) return true;
  const selected = nonEmpty(auth?.selectedType) ? auth.selectedType.trim() : undefined;
  if (selected && QWEN_API_AUTH_TYPES.has(selected) &&
      (envHasQwenProviderKey(env) || envHasAnyKey(env, QWEN_GLOBAL_KEY_NAMES))) return true;
  return qwenModelProvidersConfigured(settings.modelProviders, settingsEnv, env);
}

function openCodeDataDirs(env, home, platform) {
  const dirs = [expandTilde(env.XDG_DATA_HOME?.trim(), home) || join(home, '.local', 'share')];
  if (platform === 'win32') {
    if (env.LOCALAPPDATA?.trim()) dirs.push(env.LOCALAPPDATA.trim());
    else if (env.APPDATA?.trim()) dirs.push(env.APPDATA.trim());
  }
  return [...new Set(dirs)];
}

function openCodeDatabaseCandidates(env, dirs) {
  const candidates = [];
  const configured = env.OPENCODE_DB?.trim();
  if (configured && configured !== ':memory:') candidates.push(resolve(dirs[0], 'opencode', configured));
  for (const dir of dirs) {
    try {
      const openCodeDir = join(dir, 'opencode');
      for (const entry of readdirSync(openCodeDir, { withFileTypes: true })) {
        if (entry.isFile() && /^opencode(?:-[A-Za-z0-9._-]+)?\.db$/.test(entry.name)) {
          candidates.push(join(openCodeDir, entry.name));
        }
      }
    } catch { /* No OpenCode database in this data directory. */ }
  }
  return [...new Set(candidates)];
}

function detectOpenCodeDatabase(file) {
  if (!DatabaseSync) return undefined;
  let db;
  try {
    db = new DatabaseSync(file, { readOnly: true });
    const rows = db.prepare('SELECT value FROM credential LIMIT 256').all();
    let apiKey = false;
    for (const row of rows) {
      let value;
      try { value = JSON.parse(row.value); } catch { continue; }
      if (!isRecord(value)) continue;
      if (value.type === 'oauth') return { status: 'ok', detail: 'sqlite' };
      if (value.type === 'key' && nonEmpty(value.key)) apiKey = true;
    }
    return apiKey ? { status: 'missing', detail: 'api-key' } : undefined;
  } catch {
    return undefined;
  } finally {
    try { db?.close(); } catch { /* Already closed or unusable. */ }
  }
}

function detectOpenCode(env, home, platform) {
  const dirs = openCodeDataDirs(env, home, platform);
  let apiKey = false;
  for (const dir of dirs) {
    const auth = readJsonQuiet(join(dir, 'opencode', 'auth.json'), { maxBytes: TERMINAL_CREDENTIAL_MAX_BYTES });
    if (!auth) continue;
    const providers = Object.entries(auth)
      .filter(([, entry]) => isRecord(entry) && (entry.type === 'oauth' || Boolean(entry.refresh || entry.access)))
      .map(([provider]) => provider);
    if (providers.length > 0) return { status: 'ok', detail: providers.sort().join(',') };
    if (Object.values(auth).some(entry => isRecord(entry) && entry.type === 'api' && nonEmpty(entry.key))) apiKey = true;
  }
  for (const file of openCodeDatabaseCandidates(env, dirs)) {
    const found = detectOpenCodeDatabase(file);
    if (found?.status === 'ok') return found;
    if (found?.detail === 'api-key') apiKey = true;
  }
  return apiKey ? { status: 'missing', detail: 'api-key' } : { status: 'missing' };
}

/**
 * Independent local OAuth status for a backend.
 * Returns `{ status: 'ok'|'missing'|'unknown', detail?: string }`.
 */
export function detectOAuth(backendId, { env = process.env, home, platform = process.platform, dataDir, cachedStatus, cachedDetail } = {}) {
  const resolvedHome = resolveHome(env, home);
  switch (backendId) {
    case 'claude': return detectClaude(env, resolvedHome, platform);
    case 'codex': return detectCodex(env, resolvedHome);
    case 'acp:agy':
      if (cachedStatus === 'ok' || cachedStatus === 'missing') return { status: cachedStatus, detail: 'cli-status' };
      return { status: 'unknown' };
    case 'acp:kiro':
      if (cachedStatus === 'ok' || cachedStatus === 'missing') {
        return { status: cachedStatus, detail: cachedDetail ?? 'cli-status' };
      }
      return { status: 'unknown' };
    case 'acp:pi': return detectPi(env, resolvedHome, dataDir);
    case 'acp:qwen': return detectQwen(env, resolvedHome);
    case 'acp:opencode': return detectOpenCode(env, resolvedHome, platform);
    case 'acp:perch': return detectPerch(env, resolvedHome, platform);
    case 'acp:devin': return detectDevin(env, resolvedHome, platform);
    default: return { status: 'unknown' };
  }
}

/**
 * Whether a recognized local CLI config exists (official account credentials or
 * API-key / Token Plan configuration). This never upgrades the official
 * `oauth`/`auth` status; callers expose it only as an optional `cliConfigured`.
 */
export function detectCliConfig(backendId, { env = process.env, home, platform = process.platform, dataDir } = {}) {
  const resolvedHome = resolveHome(env, home);
  switch (backendId) {
    case 'acp:qwen': return qwenCliConfigured(env, resolvedHome);
    case 'acp:pi': return detectPiState(env, resolvedHome, dataDir).configured;
    case 'acp:opencode': {
      const result = detectOpenCode(env, resolvedHome, platform);
      return result.status === 'ok' || result.detail === 'api-key';
    }
    case 'acp:devin':
      return nonEmpty(env.WINDSURF_API_KEY) || detectDevin(env, resolvedHome, platform).status === 'ok';
    default: return detectOAuth(backendId, { env, home: resolvedHome, platform, dataDir }).status === 'ok';
  }
}
