import { ProviderError } from './providers.js';

// Tries providers in order. Falls back only if the failure was retryable AND no text
// had been sent yet (we never splice two models' output into one stream).
export async function* route(cfg, providers, req) {
  const tier = cfg.tiers[req.tier] ? req.tier : 'standard';
  const ordered = cfg.providerOrder.map((n) => providers.find((p) => p.name === n)).filter((p) => p && p.enabled);
  if (!ordered.length) throw new ProviderError('no model provider configured', { code: 'not_configured' });
  let last;
  for (const p of ordered) {
    const model = cfg.tiers[tier][p.name];
    let sent = false;
    try {
      for await (const ev of p.stream(req, model)) {
        if (ev.type === 'text') sent = true;
        yield { ...ev, provider: p.name, tier };
      }
      return;
    } catch (e) {
      last = e;
      if (sent || !(e instanceof ProviderError) || !e.retryable) throw e;
      yield { type: 'fallback', from: p.name, reason: e.code };
    }
  }
  throw last;
}

export function costCents(cfg, tier, usage) {
  const [pin, pout, pread] = cfg.prices[tier] || cfg.prices.standard;
  // Cache writes bill at 1.25x input; reads at the model's cache-read price (10% of input if not given).
  const read = pread ?? pin * 0.1;
  return ((usage.input + usage.cacheWrite * 1.25) * pin + usage.cacheRead * read + usage.output * pout) / 1_000_000;
}

export class Budget {
  constructor(limitCents, now = () => Date.now()) {
    this.limit = limitCents;
    this.now = now;
    this.days = new Map();
  }
  key(device) {
    return `${device}:${new Date(this.now()).toISOString().slice(0, 10)}`;
  }
  spent(device) {
    return this.days.get(this.key(device)) || 0;
  }
  allowed(device) {
    return this.limit <= 0 || this.spent(device) < this.limit;
  }
  add(device, cents) {
    const k = this.key(device);
    this.days.set(k, (this.days.get(k) || 0) + cents);
    if (this.days.size > 50_000) {
      const today = new Date(this.now()).toISOString().slice(0, 10);
      for (const key of this.days.keys()) if (!key.endsWith(today)) this.days.delete(key);
    }
  }
}
