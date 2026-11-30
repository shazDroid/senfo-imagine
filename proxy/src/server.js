import http from 'node:http';
import { loadConfig } from './config.js';
import { anthropicProvider, openrouterProvider, ProviderError } from './providers.js';
import { route, costCents, Budget } from './router.js';

// Wire format back to the app (Server-Sent Events):
//   event: delta     data: {"t":"..."}
//   event: fallback  data: {"from":"anthropic","reason":"rate_limited"}
//   event: done      data: {"model","provider","tier","stop","usage":{...},"costCents","spentCents"}
//   event: error     data: {"code","message","retryable"}

const ROLES = new Set(['user', 'assistant']);

export function validate(body) {
  if (!body || typeof body !== 'object') return 'body must be a JSON object';
  if (!Array.isArray(body.messages) || body.messages.length === 0) return 'messages must be a non-empty array';
  if (body.messages.length > 60) return 'too many messages';
  for (const m of body.messages) {
    if (!m || !ROLES.has(m.role)) return 'message role must be user or assistant';
    if (typeof m.content !== 'string' && !Array.isArray(m.content)) return 'message content must be a string or blocks';
  }
  if (body.messages[0].role !== 'user') return 'first message must be from user';
  if (body.messages[body.messages.length - 1].role !== 'user') return 'last message must be from user (no prefill)';
  if (body.system !== undefined) {
    if (!Array.isArray(body.system)) return 'system must be an array of {text, cache}';
    for (const b of body.system) if (!b || typeof b.text !== 'string') return 'system blocks need text';
  }
  if (body.tier !== undefined && !['fast', 'standard', 'power'].includes(body.tier)) return 'tier must be fast, standard or power';
  if (body.maxTokens !== undefined && !(Number.isInteger(body.maxTokens) && body.maxTokens > 0)) return 'maxTokens must be a positive integer';
  return null;
}

export function createServer(cfg = loadConfig(), deps = {}) {
  const providers = deps.providers || [anthropicProvider(cfg), openrouterProvider(cfg)];
  const budget = deps.budget || new Budget(cfg.dailyBudgetCents);
  const log = deps.log || ((o) => console.log(JSON.stringify(o)));

  return http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://x');
    if (req.method === 'GET' && url.pathname === '/health') {
      return json(res, 200, { ok: true, providers: providers.filter((p) => p.enabled).map((p) => p.name) });
    }
    if (req.method !== 'POST' || url.pathname !== '/v1/generate') return json(res, 404, { error: 'not_found' });

    const token = (req.headers.authorization || '').replace(/^Bearer\s+/i, '');
    if (cfg.appTokens.length && !cfg.appTokens.includes(token)) return json(res, 401, { error: 'unauthorized' });
    const device = String(req.headers['x-senfo-device'] || '').slice(0, 64);
    if (!/^[A-Za-z0-9_-]{6,64}$/.test(device)) return json(res, 400, { error: 'bad_device', message: 'x-senfo-device header required' });
    if (!budget.allowed(device)) return json(res, 429, { error: 'budget_exceeded', message: 'Daily model budget used up', spentCents: round(budget.spent(device)) });

    let body;
    try {
      body = JSON.parse(await readBody(req, cfg.maxBodyBytes));
    } catch (e) {
      return json(res, e.code === 'too_large' ? 413 : 400, { error: e.code === 'too_large' ? 'too_large' : 'bad_json' });
    }
    const problem = validate(body);
    if (problem) return json(res, 400, { error: 'bad_request', message: problem });

    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache', connection: 'keep-alive', 'x-accel-buffering': 'no' });
    let aborted = false;
    res.on('close', () => { aborted = true; });
    const started = Date.now();
    try {
      for await (const ev of route(cfg, providers, body)) {
        if (aborted) break;
        if (ev.type === 'text') sse(res, 'delta', { t: ev.text });
        else if (ev.type === 'fallback') sse(res, 'fallback', { from: ev.from, reason: ev.reason });
        else if (ev.type === 'done') {
          const cents = costCents(cfg, ev.tier, ev.usage);
          budget.add(device, cents);
          sse(res, 'done', { model: ev.model, provider: ev.provider, tier: ev.tier, stop: ev.stop, usage: ev.usage, costCents: round(cents), spentCents: round(budget.spent(device)) });
          log({ at: 'done', device: device.slice(0, 6), tier: ev.tier, provider: ev.provider, ms: Date.now() - started, usage: ev.usage });
        }
      }
    } catch (e) {
      const pe = e instanceof ProviderError ? e : new ProviderError(String(e.message || e));
      log({ at: 'error', code: pe.code, status: pe.status, msg: pe.message.slice(0, 200) });
      if (!aborted) sse(res, 'error', { code: pe.code, message: pe.code === 'auth' ? 'Model provider rejected the server key' : pe.message.slice(0, 300), retryable: pe.retryable });
    }
    res.end();
  });
}

function sse(res, event, data) {
  res.write(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`);
}
function json(res, status, obj) {
  res.writeHead(status, { 'content-type': 'application/json' });
  res.end(JSON.stringify(obj));
}
function round(x) {
  return Math.round(x * 10000) / 10000;
}
function readBody(req, max) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (c) => {
      size += c.length;
      if (size <= max) chunks.push(c); // keep draining past the cap so the client gets a clean 413
    });
    req.on('end', () => {
      if (size > max) {
        const err = new Error('too large');
        err.code = 'too_large';
        reject(err);
      } else resolve(Buffer.concat(chunks).toString('utf8'));
    });
    req.on('error', reject);
  });
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const cfg = loadConfig();
  createServer(cfg).listen(cfg.port, () => console.log(`senfo-proxy listening on :${cfg.port}`));
}
