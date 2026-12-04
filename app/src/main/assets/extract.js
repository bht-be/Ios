(function () {
  try {
    var m = document.querySelector('#map');
    if (!m) return JSON.stringify({ err: 'carte introuvable dans la page source' });
    function findId(g, at) {                       // numéro du bus (ex. 63207) : attributs, <title>, textes...
      var pri = [], oth = [];
      Object.keys(at).forEach(function (k) { (/id|bus|num|veh|immat|plate|matric/i.test(k) ? pri : oth).push(String(at[k])); });
      var tt = [].map.call(g.querySelectorAll('title,desc'), function (e) { return e.textContent; });
      var tx = [].map.call(g.querySelectorAll('text'), function (e) { return e.textContent; });
      var all = pri.concat(tt, oth, tx, [g.getAttribute('aria-label') || '']);
      for (var i = 0; i < all.length; i++) { var m = /\d{4,}/.exec(all[i]); if (m) return m[0]; }
      for (var j = 0; j < pri.length; j++) if (pri[j]) return pri[j];
      return '';
    }
    var buses = [].map.call(document.querySelectorAll('#buses .bus'), function (g) {
      var s = g.getAttribute('style') || '', tr = g.getAttribute('transform') || '';
      var t = /translate\(\s*(-?[\d.]+)(?:px)?[\s,]+(-?[\d.]+)/.exec(s) || /translate\(\s*(-?[\d.]+)[\s,]+(-?[\d.]+)/.exec(tr);
      if (!t) return null;
      var tx = g.querySelector('.bus-l') || g.querySelector('text');
      var lbl = tx ? tx.textContent.trim() : 'x';
      var c = g.querySelector('circle');
      var at = {};
      [].forEach.call(g.attributes, function (a) { if (a.name !== 'style' && a.name !== 'transform' && a.name !== 'class' && a.name !== 'data-l') at[a.name] = a.value; });
      var id = g.__aid || findId(g, at);
      if (id && !g.__aid && /\d{4,}/.test(id)) g.__aid = id;
      return { l: lbl ? (g.getAttribute('data-l') || '') : '', id: String(id), at: at, x: +t[1], y: +t[2], fill: c ? c.getAttribute('fill') : null };
    }).filter(Boolean);
    var deps = [].map.call(document.querySelectorAll('#deps .dep'), function (d) {
      var ch = d.querySelector('.chip');
      if (!ch) return null;
      var tt = ((d.querySelector('.t') || {}).textContent || '').trim();
      var mm = /approche/i.test(tt) ? 0 : +((/(\d+)\s*min/.exec(tt) || [0, 999])[1]);
      return { l: ch.textContent.trim(), to: ((d.querySelector('.to') || {}).textContent || '').trim(), t: tt, m: mm };
    }).filter(Boolean);

    /* ---- sonde : si aucun numéro n'est lisible dans le DOM, on « touche » un bus à la fois (comme un doigt sur TarikGo)
       et on lit le numéro qui apparaît dans la page. Une seule touche par lecture, 3 essais max par bus. ---- */
    var S = window.__aidS || (window.__aidS = { pend: null, i: 0, n: 0, ok: 0, last: '' });
    function nums() {
      var t = (document.body && (document.body.innerText || document.body.textContent)) || '', r = [], re = /(?:bus|حافلة|n°|no\.?|#)\s*[:°]?\s*(\d{4,})/ig, q;
      while ((q = re.exec(t))) r.push(q[1]);
      return r;
    }
    function fire(el, type, C) { try { el.dispatchEvent(new C(type, { bubbles: true, cancelable: true, view: window })); } catch (e) {} }
    try {
      var gs = [].slice.call(document.querySelectorAll('#buses .bus'));
      if (S.pend) {
        var pg = S.pend; S.pend = null;
        var now = nums(), nw = now.filter(function (x) { return S.before.indexOf(x) < 0; }), got = nw[0] || '';
        var dup = got && gs.some(function (x) { return x !== pg && x.__aid === got; });
        if (got && !dup) { pg.__aid = got; S.ok++; }
        else S.last = ((document.body && (document.body.innerText || document.body.textContent)) || '').replace(/\s+/g, ' ').slice(0, 160);
        var cl = document.querySelector('.close,.btn-close,[aria-label*="lose" i],[aria-label*="erm" i],[class*="close"]');
        if (cl) fire(cl, 'click', MouseEvent);
        try { document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); } catch (e) {}
      } else {
        var todo = gs.filter(function (x) { return !x.__aid && (x.__tries || 0) < 3; });
        if (todo.length) {
          var tg = todo[S.i++ % todo.length];
          tg.__tries = (tg.__tries || 0) + 1;
          S.before = nums(); S.n++; S.pend = tg;
          ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (ty) { fire(tg, ty, ty.indexOf('pointer') === 0 && window.PointerEvent ? PointerEvent : MouseEvent); });
        }
      }
    } catch (e) { S.last = 'sonde: ' + e; }
    var b0 = document.querySelector('#buses .bus');
    var out = { buses: buses, deps: deps, t: Date.now(), battrs: buses.length ? buses[0].at : null,
      bhtml: b0 ? b0.outerHTML.slice(0, 700) : null,
      bids: buses.filter(function (x) { return x.id; }).length,
      probe: { essais: S.n, trouves: S.ok, dernierTexte: S.last },
      bnum: ((document.body && document.body.innerText || '').match(/bus\s*n?°?\s*\d{4,}/ig) || []).slice(0, 3) };
    if (window.__needMap && m.querySelectorAll('.rt').length) {
      var c2 = m.cloneNode(true);
      var b = c2.querySelector('#buses');
      if (b) b.parentNode.removeChild(b);
      out.map = c2.innerHTML;
    }
    return JSON.stringify(out);
  } catch (e) {
    return JSON.stringify({ err: String(e) });
  }
})();
