// All settings come from the environment so nothing secret lives in the repo.
// Every value here is an assumption that can be changed without code edits.

const list = (v, d) => (v ? v.split(',').map((s) => s.trim()).filter(Boolean) : d);
const num = (v, d) => (v !== undefined && v !== '' && !Number.isNaN(Number(v)) ? Number(v) : d);

export function loadConfig(env = process.env) {
  return {
    port: num(env.PORT, 8787),
    // Anthropic: direct API or any compatible gateway (ANTHROPIC_BASE_URL).
    anthropicKey: env.ANTHROPIC_API_KEY || '',
    anthropicBaseUrl: env.ANTHROPIC_BASE_URL || undefined,
    // OpenRouter is the fallback (or primary when PROVIDER_ORDER says so).
    openrouterKey: env.OPENROUTER_API_KEY || '',
    openrouterBaseUrl: env.OPENROUTER_BASE_URL || 'https://openrouter.ai/api/v1',
    providerOrder: list(env.PROVIDER_ORDER, ['anthropic', 'openrouter']),
    // Model ladder: fast / standard / power.
    tiers: {
      fast: { anthropic: env.MODEL_FAST || 'claude-haiku-5-5', openrouter: env.OR_MODEL_FAST || 'anthropic/claude-haiku-5.5' },
      standard: { anthropic: env.MODEL_STANDARD || 'claude-sonnet-5-5', openrouter: env.OR_MODEL_STANDARD || 'anthropic/claude-sonnet-5.5' },
      power: { anthropic: env.MODEL_POWER || 'claude-sonnet-5-5', openrouter: env.OR_MODEL_POWER || 'anthropic/claude-sonnet-5.5' },
    },
    effort: env.MODEL_EFFORT || 'low',
    maxOutputTokens: num(env.MAX_OUTPUT_TOKENS, 8000),
    // Optional server-side refusal fallback (beta). Off unless set, e.g. "default".
    serverFallbacks: env.ANTHROPIC_FALLBACKS || '',
    // Per-device daily budget in US cents (rough estimate from token usage).
    dailyBudgetCents: num(env.DAILY_BUDGET_CENTS, 50),
    // Price table in cents per million tokens [input, output, cacheRead]; override with JSON.
    // Haiku 5.5 $0.10/$0.50, Sonnet 5.5 $2/$10 (cache read $0.10), power tier also Sonnet (Haiku + Sonnet only, by choice).
    prices: env.PRICES_JSON ? JSON.parse(env.PRICES_JSON) : {
      fast: [10, 50, 1],
      standard: [200, 1000, 10],
      power: [200, 1000, 10],
    },
    // App tokens allowed to call the proxy. Empty = open (local dev only).
    appTokens: list(env.SENFO_APP_TOKENS, []),
    maxBodyBytes: num(env.MAX_BODY_BYTES, 400_000),
  };
}
