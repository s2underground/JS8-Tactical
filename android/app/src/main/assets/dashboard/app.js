// JS8-Tactical mesh dashboard. Read-only: it only fetches the feed from the radio tablet that
// served this page. Everything in the feed came off the air, so it is treated as untrusted text:
// it is only ever placed with textContent / setAttribute, never parsed as HTML.
(function () {
  'use strict';

  var FEED = '/api/v1/feed';
  var POLL_MS = 10000;
  var SVG = 'http://www.w3.org/2000/svg';
  var MAX_ROWS = 400;

  var state = { data: null, lastOk: 0, view: 'traffic', extent: 'all', failures: 0 };

  function $(id) { return document.getElementById(id); }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text !== undefined && text !== null) e.textContent = String(text);
    return e;
  }

  function svg(tag, attrs, text) {
    var e = document.createElementNS(SVG, tag);
    Object.keys(attrs || {}).forEach(function (k) { e.setAttribute(k, String(attrs[k])); });
    if (text !== undefined) e.textContent = String(text);
    return e;
  }

  function clear(node) { while (node.firstChild) node.removeChild(node.firstChild); }

  function pad(n) { return n < 10 ? '0' + n : '' + n; }

  // "1432Z", with the date when it isn't today (UTC).
  function utc(ms) {
    if (!ms) return '';
    var d = new Date(ms), now = new Date();
    var t = pad(d.getUTCHours()) + pad(d.getUTCMinutes()) + 'Z';
    if (d.getUTCFullYear() !== now.getUTCFullYear() || d.getUTCMonth() !== now.getUTCMonth() || d.getUTCDate() !== now.getUTCDate()) {
      t = pad(d.getUTCDate()) + ' ' + ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'][d.getUTCMonth()] + ' ' + t;
    }
    return t;
  }

  function ago(ms) {
    if (!ms) return '';
    var s = Math.max(0, Math.round((Date.now() - ms) / 1000));
    if (s < 60) return s + ' s ago';
    if (s < 3600) return Math.round(s / 60) + ' min ago';
    if (s < 172800) return Math.round(s / 3600) + ' h ago';
    return Math.round(s / 86400) + ' days ago';
  }

  function snr(v) { return (v === null || v === undefined) ? '' : (v > 0 ? '+' : '') + v + ' dB'; }

  // ------------------------------------------------------------------ feed

  function load() {
    var ctl = ('AbortController' in window) ? new AbortController() : null;
    var timer = ctl ? setTimeout(function () { ctl.abort(); }, 8000) : null;
    fetch(FEED, { cache: 'no-store', credentials: 'same-origin', signal: ctl ? ctl.signal : undefined })
      .then(function (r) {
        if (!r.ok) throw new Error(r.status === 401 ? 'PIN needed: reload the page' : r.status === 429 ? 'Too many wrong PINs: wait a few minutes' : 'HTTP ' + r.status);
        return r.json();
      })
      .then(function (d) {
        if (!d || d.version !== 1) throw new Error('unexpected feed');
        state.failures = 0;
        state.lastOk = Date.now();
        var changed = !state.data || state.data.generatedMs !== d.generatedMs;
        state.data = d;
        if (changed) render();
        status();
      })
      .catch(function (e) {
        state.failures++;
        status(e && e.message ? e.message : 'connection lost');
      })
      .then(function () {
        if (timer) clearTimeout(timer);
        setTimeout(load, state.failures > 3 ? POLL_MS * 3 : POLL_MS);
      });
  }

  function status(error) {
    var s = $('status');
    if (error) {
      s.className = 'status bad';
      s.textContent = 'Not updating (' + error + ')' + (state.lastOk ? ' · last update ' + ago(state.lastOk) : '') + ' · retrying';
      return;
    }
    s.className = 'status';
    var d = state.data;
    var last = d && d.traffic && d.traffic.length ? d.traffic[0].timeMs : 0;
    s.textContent = 'Updated ' + utc(d.generatedMs) + (last ? ' · last traffic ' + ago(last) : ' · nothing heard yet');
  }

  // ------------------------------------------------------------------ render

  function render() {
    var d = state.data;
    var b = d.base || {};
    $('base').textContent = [b.call || 'No callsign set', b.grid, b.band].filter(Boolean).join(' · ');
    $('demo').hidden = !b.demo;
    renderTraffic();
    renderDigest();
    renderMap();
  }

  function words(m) {
    return ((m.from || '') + ' ' + (m.to || '') + ' ' + (m.text || '')).toUpperCase();
  }

  function renderTraffic() {
    var d = state.data;
    var q = $('filter').value.trim().toUpperCase();
    var showHb = $('show-hb').checked, showSent = $('show-sent').checked;
    var list = $('traffic');
    clear(list);
    var shown = 0;
    var heardCount = 0;
    (d.traffic || []).forEach(function (m) {
      if (!m.sent && !m.heartbeat) heardCount++;
      if (shown >= MAX_ROWS) return;
      if (m.heartbeat && !showHb) return;
      if (m.sent && !showSent) return;
      if (q && words(m).indexOf(q) < 0) return;
      shown++;
      var li = el('li', 'msg' + (m.sent ? ' sent' : '') + (m.heartbeat ? ' hb' : ''));
      li.appendChild(el('div', 'time', utc(m.timeMs)));
      var who = el('div', 'who');
      who.appendChild(document.createTextNode(m.from || '(sender not heard)'));
      if (m.to) {
        who.appendChild(el('span', 'arrow', ' → '));
        who.appendChild(document.createTextNode(m.to));
      }
      if (!m.complete) {
        who.appendChild(el('span', 'tag partial', m.missingFrames > 0 ? m.missingFrames + ' part' + (m.missingFrames === 1 ? '' : 's') + ' missing' : 'incomplete'));
      }
      if (/\b(MAYDAY|SOS|EMERGENCY|MEDEVAC)\b/.test((m.text || '').toUpperCase())) who.appendChild(el('span', 'tag alert', 'distress word'));
      li.appendChild(who);
      li.appendChild(el('div', 'meta', m.sent ? '' : snr(m.snr)));
      li.appendChild(el('div', 'text', m.text));
      list.appendChild(li);
    });
    $('traffic-empty').hidden = shown > 0;
    $('traffic-empty').textContent = (d.traffic || []).length ? 'Nothing matches the filter.' : 'Nothing heard yet.';
    $('count-traffic').textContent = heardCount ? '(' + heardCount + ')' : '';
  }

  function renderDigest() {
    var d = state.data, box = $('digest');
    clear(box);
    var g = d.digest;
    var count = $('count-digest');
    count.textContent = '';
    count.className = 'count';
    if (!g) { box.appendChild(el('p', 'empty', 'The digest isn\'t ready yet.')); return; }
    box.appendChild(el('div', 'headline', g.headline));
    box.appendChild(el('div', 'window', g.window));
    var alerts = 0;
    (g.sections || []).forEach(function (s) {
      var sec = el('div', 'section tone-' + safeTone(s.tone));
      sec.appendChild(el('h2', null, s.title));
      if (!s.lines || !s.lines.length) {
        sec.appendChild(el('div', 'detail', s.empty));
      } else {
        var ul = el('ul');
        s.lines.forEach(function (l) {
          if (l.tone === 'RED' || l.tone === 'AMBER') alerts++;
          var li = el('li', 'tone-' + safeTone(l.tone), l.text);
          if (l.detail) li.appendChild(el('span', 'detail', ' (' + l.detail + ')'));
          ul.appendChild(li);
        });
        sec.appendChild(ul);
      }
      box.appendChild(sec);
    });
    if (alerts) { count.textContent = '(' + alerts + ')'; count.className = 'count alert'; }
  }

  function safeTone(t) { return /^(RED|AMBER|GREEN|NEUTRAL)$/.test(t) ? t : 'NEUTRAL'; }

  // ------------------------------------------------------------------ map

  var R = 6371;
  function rad(x) { return x * Math.PI / 180; }

  function distanceKm(a, b) {
    var dLat = rad(b.lat - a.lat), dLon = rad(b.lon - a.lon);
    var h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
    return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
  }

  function bearing(a, b) {
    var y = Math.sin(rad(b.lon - a.lon)) * Math.cos(rad(b.lat));
    var x = Math.cos(rad(a.lat)) * Math.sin(rad(b.lat)) - Math.sin(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.cos(rad(b.lon - a.lon));
    return (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
  }

  function niceStep(span) {
    var steps = [0.5, 1, 2, 5, 10, 15, 20, 30, 45, 60];
    for (var i = 0; i < steps.length; i++) if (span / steps[i] <= 8) return steps[i];
    return 90;
  }

  function renderMap() {
    var d = state.data, map = $('map');
    clear(map);
    var b = d.base || {};
    var base = (typeof b.lat === 'number' && typeof b.lon === 'number') ? { lat: b.lat, lon: b.lon } : null;
    var stations = (d.stations || []).filter(function (s) { return typeof s.lat === 'number' && typeof s.lon === 'number'; });
    var near = state.extent === 'near' && base;
    var shown = stations.filter(function (s) { return !near || distanceKm(base, s) <= 1500; });
    var byCall = {};
    stations.forEach(function (s) { byCall[s.call] = s; });

    var pts = shown.slice();
    if (base) pts.push(base);
    $('count-map').textContent = stations.length ? '(' + stations.length + ')' : '';
    if (!pts.length) {
      map.setAttribute('viewBox', '0 0 800 300');
      map.appendChild(svg('text', { x: 400, y: 150, 'text-anchor': 'middle', 'class': 'gratlabel' }, 'No stations with a grid yet.'));
      renderTable(stations, base);
      return;
    }
    var minLat = Infinity, maxLat = -Infinity, minLon = Infinity, maxLon = -Infinity;
    pts.forEach(function (p) {
      minLat = Math.min(minLat, p.lat); maxLat = Math.max(maxLat, p.lat);
      minLon = Math.min(minLon, p.lon); maxLon = Math.max(maxLon, p.lon);
    });
    // At least a few degrees across, plus a margin, so one station isn't a single dot in a void.
    var padLat = Math.max(1.5, (maxLat - minLat) * 0.12), padLon = Math.max(2.5, (maxLon - minLon) * 0.12);
    minLat = Math.max(-85, minLat - padLat); maxLat = Math.min(85, maxLat + padLat);
    minLon = Math.max(-180, minLon - padLon); maxLon = Math.min(180, maxLon + padLon);
    var k = Math.cos(rad((minLat + maxLat) / 2));
    // One viewBox unit per screen pixel, so labels stay readable on a phone.
    var W = Math.max(300, Math.round(map.getBoundingClientRect().width || 1000));
    var H = W * (maxLat - minLat) / ((maxLon - minLon) * k);
    H = Math.max(Math.min(220, W), Math.min(window.innerHeight * 0.7, H));
    map.setAttribute('viewBox', '0 0 ' + W + ' ' + Math.round(H));
    function X(lon) { return (lon - minLon) / (maxLon - minLon) * W; }
    function Y(lat) { return (maxLat - lat) / (maxLat - minLat) * H; }

    // Graticule
    var g = svg('g');
    var stepLat = niceStep(maxLat - minLat), stepLon = niceStep(maxLon - minLon);
    for (var la = Math.ceil(minLat / stepLat) * stepLat; la <= maxLat; la += stepLat) {
      g.appendChild(svg('line', { x1: 0, x2: W, y1: Y(la), y2: Y(la), 'class': 'grat' }));
      g.appendChild(svg('text', { x: 4, y: Y(la) - 3, 'class': 'gratlabel' }, Math.abs(la) + (la >= 0 ? '°N' : '°S')));
    }
    for (var lo = Math.ceil(minLon / stepLon) * stepLon; lo <= maxLon; lo += stepLon) {
      g.appendChild(svg('line', { x1: X(lo), x2: X(lo), y1: 0, y2: H, 'class': 'grat' }));
      g.appendChild(svg('text', { x: X(lo) + 3, y: H - 4, 'class': 'gratlabel' }, Math.abs(lo) + (lo >= 0 ? '°E' : '°W')));
    }
    map.appendChild(g);

    // Contacts between other stations
    if ($('show-links').checked) {
      var lg = svg('g');
      (d.links || []).forEach(function (l) {
        var a = byCall[l.a], c = byCall[l.b];
        if (!a || !c || shown.indexOf(a) < 0 || shown.indexOf(c) < 0) return;
        var line = svg('line', { x1: X(a.lon), y1: Y(a.lat), x2: X(c.lon), y2: Y(c.lat), 'class': 'link' });
        line.appendChild(svg('title', {}, l.a + ' ⇄ ' + l.b + (l.snr !== null && l.snr !== undefined ? ' · ' + snr(l.snr) : '') + ' · ' + ago(l.lastHeardMs)));
        lg.appendChild(line);
      });
      map.appendChild(lg);
    }

    // Who the base worked
    if (base) {
      var wg = svg('g');
      shown.forEach(function (s) {
        if (s.worked) wg.appendChild(svg('line', { x1: X(base.lon), y1: Y(base.lat), x2: X(s.lon), y2: Y(s.lat), 'class': 'worked-line' }));
      });
      map.appendChild(wg);
    }

    // Stations, oldest first so the most recent are drawn on top
    var sg = svg('g');
    shown.slice().sort(function (a, c) { return a.lastHeardMs - c.lastHeardMs; }).forEach(function (s) {
      var cls = s.approx ? 'approx' : (s.worked ? 'worked' : 'heard');
      var dot = svg('circle', { cx: X(s.lon), cy: Y(s.lat), r: s.worked ? 6 : 5, 'class': 'dot ' + cls });
      dot.appendChild(svg('title', {}, s.call + ' · ' + s.grid + (s.approx ? ' (licence address)' : '') + ' · ' + snr(s.snr) + ' · ' + ago(s.lastHeardMs)));
      sg.appendChild(dot);
      sg.appendChild(svg('text', { x: X(s.lon) + 8, y: Y(s.lat) + 4, 'class': 'label' }, s.call));
    });
    if (base) {
      var bx = X(base.lon), by = Y(base.lat);
      var mark = svg('rect', { x: bx - 7, y: by - 7, width: 14, height: 14, 'class': 'dot base' });
      mark.appendChild(svg('title', {}, 'Base: ' + (b.call || '') + ' · ' + (b.grid || '')));
      sg.appendChild(mark);
      sg.appendChild(svg('text', { x: bx + 10, y: by - 8, 'class': 'label base' }, b.call || 'BASE'));
    }
    map.appendChild(sg);
    renderTable(stations, base);
  }

  function renderTable(stations, base) {
    var body = $('stations');
    clear(body);
    stations.slice().sort(function (a, c) { return c.lastHeardMs - a.lastHeardMs; }).forEach(function (s) {
      var tr = el('tr', s.worked ? 'worked' : '');
      tr.appendChild(el('td', null, s.call + (s.worked ? ' ✓' : '')));
      tr.appendChild(el('td', null, s.grid + (s.approx ? ' (approx.)' : '')));
      tr.appendChild(el('td', null, base ? Math.round(distanceKm(base, s)) + ' km' : ''));
      tr.appendChild(el('td', null, base ? Math.round(bearing(base, s)) + '°' : ''));
      tr.appendChild(el('td', null, utc(s.lastHeardMs) + ' · ' + ago(s.lastHeardMs)));
      tr.appendChild(el('td', null, snr(s.snr)));
      tr.appendChild(el('td', null, (s.bands || []).join(' ')));
      body.appendChild(tr);
    });
  }

  // ------------------------------------------------------------------ controls

  function show(view) {
    if (['traffic', 'digest', 'map'].indexOf(view) < 0) view = 'traffic';
    state.view = view;
    ['traffic', 'digest', 'map'].forEach(function (v) {
      $('view-' + v).hidden = v !== view;
      $('tab-' + v).setAttribute('aria-selected', v === view ? 'true' : 'false');
    });
    // The map sizes itself to its box, which is only measurable once shown.
    if (view === 'map' && state.data) renderMap();
    if (location.hash !== '#' + view) history.replaceState(null, '', '#' + view);
  }

  Array.prototype.forEach.call(document.querySelectorAll('.tabs button'), function (btn) {
    btn.addEventListener('click', function () { show(btn.getAttribute('data-view')); });
  });
  ['filter', 'show-hb', 'show-sent'].forEach(function (id) {
    $(id).addEventListener('input', function () { if (state.data) renderTraffic(); });
  });
  $('show-links').addEventListener('change', function () { if (state.data) renderMap(); });
  $('extent-all').addEventListener('click', function () { setExtent('all'); });
  $('extent-near').addEventListener('click', function () { setExtent('near'); });
  function setExtent(e) {
    state.extent = e;
    $('extent-all').className = e === 'all' ? 'on' : '';
    $('extent-near').className = e === 'near' ? 'on' : '';
    if (state.data) renderMap();
  }
  var resizeTimer = null;
  window.addEventListener('resize', function () {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () { if (state.data && state.view === 'map') renderMap(); }, 200);
  });
  // Relative times ("3 min ago") move on between updates.
  setInterval(function () { if (state.data && !state.failures) status(); }, 15000);

  window.addEventListener('hashchange', function () { show((location.hash || '#traffic').slice(1)); });
  show((location.hash || '#traffic').slice(1));
  load();
})();
