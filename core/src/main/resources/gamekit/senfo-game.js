/* Senfo game kit: a tiny offline canvas engine for generated games.
 * The generated `game ... end` block defines setup(g), update(g, dt) and optional draw(g).
 * No network: the page is loaded with network blocked and talks to the app only through SenfoHost. */
(function () {
  'use strict';
  var cv = document.getElementById('c');
  var ctx = cv.getContext('2d');
  var dpr = Math.max(1, Math.min(3, window.devicePixelRatio || 1));
  var theme = window.SENFO_THEME || { bg: '#F6F4F0', ink: '#15171C', seed: '#6C5CE7' };
  var post = function (type, data) {
    try { if (window.SenfoHost && window.SenfoHost.post) window.SenfoHost.post(JSON.stringify({ type: type, data: data || null })); } catch (e) {}
    window.__senfoEvents = window.__senfoEvents || [];
    window.__senfoEvents.push({ type: type, data: data || null });
  };

  var g = {
    w: 0, h: 0, t: 0, frame: 0, score: 0, lives: 3, best: 0,
    tilt: { x: 0, y: 0 }, tap: { x: 0, y: 0, down: false, pressed: false }, keys: {},
    sprites: [], _timers: [], _texts: [], _over: null, _started: false, _error: null,
  };

  function resize() {
    g.w = window.innerWidth; g.h = window.innerHeight;
    cv.width = Math.round(g.w * dpr); cv.height = Math.round(g.h * dpr);
    cv.style.width = g.w + 'px'; cv.style.height = g.h + 'px';
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  window.addEventListener('resize', resize);
  resize();

  g.add = function (o) {
    o = o || {};
    var size = o.size || (o.emoji ? 40 : 30);
    var s = {
      x: 0, y: 0, w: size, h: size, vx: 0, vy: 0, ax: 0, ay: 0, shape: 'rect', color: theme.seed, tag: '', alive: true, angle: 0,
    };
    for (var k in o) s[k] = o[k];
    if (o.r && !o.w) { s.w = s.h = o.r * 2; s.shape = 'circle'; }
    g.sprites.push(s);
    return s;
  };
  g.remove = function (s) { if (s) s.alive = false; };
  g.all = function (tag) { return g.sprites.filter(function (s) { return s.alive && (!tag || s.tag === tag); }); };
  function overlap(a, b) {
    if (!a || !b || !a.alive || !b.alive) return false;
    var p = 0.15; // forgiving hitboxes feel better on touch screens
    return a.x + a.w * p < b.x + b.w * (1 - p) && a.x + a.w * (1 - p) > b.x + b.w * p &&
           a.y + a.h * p < b.y + b.h * (1 - p) && a.y + a.h * (1 - p) > b.y + b.h * p;
  }
  g.hits = function (a, b) {
    if (typeof b === 'string') { for (var i = 0; i < g.sprites.length; i++) { var s = g.sprites[i]; if (s !== a && s.tag === b && overlap(a, s)) return s; } return null; }
    return overlap(a, b);
  };
  g.text = function (str, x, y, size, color) { g._texts.push({ s: String(str), x: x, y: y, size: size || 24, color: color || theme.ink }); };
  g.rand = function (a, b) { return a + Math.random() * (b - a); };
  g.randInt = function (a, b) { return Math.floor(a + Math.random() * (b - a + 1)); };
  g.pick = function (list) { return list[Math.floor(Math.random() * list.length)]; };
  g.every = function (sec, fn) { g._timers.push({ sec: sec, fn: fn, acc: 0 }); };
  g.clamp = function (v, a, b) { return Math.max(a, Math.min(b, v)); };
  g.over = function (msg) {
    if (g._over) return;
    g._over = msg || 'Game over';
    g.best = Math.max(g.best, g.score);
    post('over', { score: g.score, message: g._over });
    g.sound('lose');
  };
  g.win = function (msg) { g._over = msg || 'You win!'; g.best = Math.max(g.best, g.score); post('win', { score: g.score }); g.sound('win'); };
  g.addScore = function (n) { g.score += (n || 1); post('score', { score: g.score }); };
  g.haptic = function () { post('haptic'); };

  var audio = null;
  g.sound = function (name) {
    try {
      audio = audio || new (window.AudioContext || window.webkitAudioContext)();
      var o = audio.createOscillator(), v = audio.createGain();
      var f = { pop: 660, hit: 180, win: 880, lose: 140, jump: 520, coin: 990 }[name] || 440;
      o.frequency.value = f; o.type = name === 'hit' || name === 'lose' ? 'square' : 'sine';
      v.gain.value = 0.06; o.connect(v); v.connect(audio.destination);
      o.start(); v.gain.exponentialRampToValueAtTime(0.0001, audio.currentTime + 0.18); o.stop(audio.currentTime + 0.2);
    } catch (e) {}
    if (name === 'hit' || name === 'lose') post('haptic');
  };

  // Input: touch/mouse taps, keyboard arrows simulate tilt on desktop, the phone bridge sets real tilt.
  function pt(e) { var t = e.touches ? e.touches[0] : e; return t ? { x: t.clientX, y: t.clientY } : null; }
  function down(e) { var p = pt(e); if (!p) return; g.tap.x = p.x; g.tap.y = p.y; g.tap.down = true; g.tap.pressed = true; if (g._over && g.t - overAt > 0.6) restart(); e.preventDefault && e.preventDefault(); }
  function move(e) { var p = pt(e); if (!p || !g.tap.down) return; g.tap.x = p.x; g.tap.y = p.y; }
  function up() { g.tap.down = false; }
  cv.addEventListener('touchstart', down, { passive: false }); cv.addEventListener('touchmove', move, { passive: true }); cv.addEventListener('touchend', up);
  cv.addEventListener('mousedown', down); cv.addEventListener('mousemove', move); window.addEventListener('mouseup', up);
  window.addEventListener('keydown', function (e) {
    g.keys[e.key] = true;
    if (e.key === 'ArrowLeft') g.tilt.x = -0.8; if (e.key === 'ArrowRight') g.tilt.x = 0.8;
    if (e.key === 'ArrowUp') g.tilt.y = -0.8; if (e.key === 'ArrowDown') g.tilt.y = 0.8;
    if (e.key === ' ') down({ clientX: g.w / 2, clientY: g.h / 2 });
  });
  window.addEventListener('keyup', function (e) { g.keys[e.key] = false; if (e.key.indexOf('Arrow') === 0) { g.tilt.x = 0; g.tilt.y = 0; } });
  window.senfoTilt = function (x, y) { g.tilt.x = Math.max(-1, Math.min(1, x)); g.tilt.y = Math.max(-1, Math.min(1, y)); };

  function fail(msg) {
    g._error = String(msg).slice(0, 200);
    post('error', { message: g._error });
  }
  window.onerror = function (m) { fail(m); return true; };

  var overAt = 0;
  function restart() {
    g.sprites = []; g._timers = []; g.score = 0; g.lives = 3; g._over = null; g.t = 0; g.frame = 0;
    try { if (typeof setup === 'function') setup(g); } catch (e) { fail(e.message); }
    post('start');
  }

  function step(dt) {
    g._texts = [];
    if (!g._over && !g._error) {
      g.t += dt; g.frame++;
      try { if (typeof update === 'function') update(g, dt); } catch (e) { fail(e.message); }
      for (var i = 0; i < g._timers.length; i++) { var tm = g._timers[i]; tm.acc += dt; while (tm.acc >= tm.sec) { tm.acc -= tm.sec; try { tm.fn(g); } catch (e) { fail(e.message); } } }
      for (var j = 0; j < g.sprites.length; j++) {
        var s = g.sprites[j];
        s.vx += s.ax * dt; s.vy += s.ay * dt; s.x += s.vx * dt; s.y += s.vy * dt;
        if (s.wrap) { if (s.x > g.w) s.x = -s.w; if (s.x < -s.w) s.x = g.w; }
        if (s.bounce) { if (s.x < 0 || s.x + s.w > g.w) { s.vx = -s.vx; s.x = g.clamp(s.x, 0, g.w - s.w); } if (s.y < 0 || s.y + s.h > g.h) { s.vy = -s.vy; s.y = g.clamp(s.y, 0, g.h - s.h); } }
        if (s.y > g.h + 200 || s.y < -400 || s.x < -400 || s.x > g.w + 400) s.alive = false;
      }
      g.sprites = g.sprites.filter(function (s) { return s.alive; });
      if (g._over) overAt = g.t;
    }
    g.tap.pressed = false;
  }

  function draw() {
    ctx.fillStyle = theme.bg; ctx.fillRect(0, 0, g.w, g.h);
    for (var i = 0; i < g.sprites.length; i++) {
      var s = g.sprites[i];
      ctx.save();
      if (s.emoji) {
        ctx.font = Math.round(s.h) + 'px "Noto Color Emoji", "Apple Color Emoji", sans-serif';
        ctx.textBaseline = 'top'; ctx.textAlign = 'left';
        if (s.angle) { ctx.translate(s.x + s.w / 2, s.y + s.h / 2); ctx.rotate(s.angle); ctx.fillText(s.emoji, -s.w / 2, -s.h / 2); }
        else ctx.fillText(s.emoji, s.x, s.y);
      } else {
        ctx.fillStyle = s.color;
        if (s.shape === 'circle') { ctx.beginPath(); ctx.arc(s.x + s.w / 2, s.y + s.h / 2, s.w / 2, 0, Math.PI * 2); ctx.fill(); }
        else { var r = Math.min(10, s.w / 4, s.h / 4); ctx.beginPath(); if (ctx.roundRect) ctx.roundRect(s.x, s.y, s.w, s.h, r); else ctx.rect(s.x, s.y, s.w, s.h); ctx.fill(); }
      }
      ctx.restore();
    }
    try { if (typeof draw_ === 'function') draw_(g); else if (typeof window.draw === 'function' && window.draw !== draw) window.draw(g); } catch (e) { fail(e.message); }
    for (var t = 0; t < g._texts.length; t++) { var x = g._texts[t]; ctx.fillStyle = x.color; ctx.font = 'bold ' + x.size + 'px sans-serif'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.fillText(x.s, x.x, x.y); }
    // HUD
    ctx.textAlign = 'left'; ctx.textBaseline = 'top'; ctx.fillStyle = theme.ink; ctx.font = 'bold 22px sans-serif';
    ctx.fillText('★ ' + g.score, 16, 14);
    ctx.textAlign = 'right'; ctx.fillText(g.lives > 0 && g.lives < 10 ? Array(g.lives + 1).join('♥') : '', g.w - 16, 14);
    if (g._over || g._error) {
      ctx.fillStyle = 'rgba(0,0,0,0.45)'; ctx.fillRect(0, 0, g.w, g.h);
      ctx.fillStyle = '#fff'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
      ctx.font = 'bold 34px sans-serif'; ctx.fillText(g._error ? 'Oops' : g._over, g.w / 2, g.h / 2 - 30);
      ctx.font = '18px sans-serif'; ctx.fillText(g._error ? g._error : 'Score ' + g.score + ' · best ' + g.best, g.w / 2, g.h / 2 + 10);
      if (!g._error) ctx.fillText('Tap to play again', g.w / 2, g.h / 2 + 44);
    }
  }

  var last = 0;
  function frame(ts) {
    var dt = last ? Math.min(0.05, (ts - last) / 1000) : 0.016;
    last = ts;
    step(dt); draw();
    window.requestAnimationFrame(frame);
  }
  window.__senfo = g;
  window.__senfoStep = function (n, dt) { for (var i = 0; i < n; i++) step(dt || 0.016); draw(); };
  restart();
  window.requestAnimationFrame(frame);
})();
