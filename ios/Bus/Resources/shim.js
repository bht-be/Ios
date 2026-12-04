(function () {
  // Injecté avant la page : remplace fetch() pour les fichiers de l'appli (https://app.local/...) et recrée le pont « AppNative » de la version Android.
  var FILES = { "/stops.json": "__STOPS__" };
  var realFetch = window.fetch ? window.fetch.bind(window) : null;
  window.fetch = function (u, o) {
    try {
      var a = document.createElement('a');
      a.href = (typeof u === 'string') ? u : ((u && u.url) || '');
      if (a.host === 'app.local') {
        var p = a.pathname;
        if (FILES[p] !== undefined) return Promise.resolve(new Response(FILES[p], { status: 200, headers: { 'Content-Type': 'application/json' } }));
        return Promise.resolve(new Response('', { status: 404 }));
      }
    } catch (e) {}
    return realFetch ? realFetch(u, o) : Promise.reject(new Error('fetch indisponible'));
  };
  function post(o) { try { window.webkit.messageHandlers.native.postMessage(o); } catch (e) {} }
  window.AppNative = {
    mapOk: function () { post({ a: 'mapOk' }); },
    reload: function () { post({ a: 'reload' }); },
    log: function () { return window.__nlog || ''; },
    saveMap: function (h) { post({ a: 'save', name: 'map.html', content: h }); return 'OK : Fichiers › Bus › map.html'; },
    saveFile: function (n, m, c) { post({ a: 'save', name: n, content: c }); return 'OK : Fichiers › Bus › ' + n; },
    saveStops: function (c) { post({ a: 'save', name: 'stops-fix.json', content: c }); return 'Fichiers › Bus › stops-fix.json'; }
  };
})();
