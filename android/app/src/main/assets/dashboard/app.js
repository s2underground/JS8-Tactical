// JS8-Tactical mesh dashboard. Read-only: it only fetches the feed from the radio tablet that
// served this page. Everything in the feed came off the air, so it is treated as untrusted text:
// it is only ever placed with textContent / setAttribute (or drawn on the map's canvas), never
// parsed as HTML. The map is in map.js.
(function () {
  'use strict';

  var FEED = '/api/v1/feed';
  var POLL_MS = 10000;
  var MAX_ROWS = 400;
  var VIEWS = ['traffic', 'digest', 'map'];
  var MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

  var state = { data: null, lastOk: 0, view: 'traffic', failures: 0, skew: 0 };

  function $(id) { return document.getElementById(id); }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text !== undefined && text !== null) e.textContent = String(text);
    return e;
  }

  function clear(node) { while (node.firstChild) node.removeChild(node.firstChild); }

  function pad(n) { return n < 10 ? '0' + n : '' + n; }

  // The tablet's clock, not this device's: with no internet the two can be minutes apart.
  function now() { return Date.now() + state.skew; }

  function clock(ms) {
    var d = new Date(ms);
    return pad(d.getUTCHours()) + pad(d.getUTCMinutes()) + 'Z';
  }

  function dayNumber(ms) { return Math.floor(ms / 86400000); }

  function dayName(ms) {
    var back = dayNumber(now()) - dayNumber(ms);
    var d = new Date(ms);
    var date = d.getUTCDate() + ' ' + MONTHS[d.getUTCMonth()];
    return back === 0 ? 'Today, ' + date : back === 1 ? 'Yesterday, ' + date : date;
  }

  // "1432Z", with the date when it isn't today (UTC).
  function utc(ms) {
    if (!ms) return '';
    var d = new Date(ms);
    return (dayNumber(ms) === dayNumber(now()) ? '' : pad(d.getUTCDate()) + ' ' + MONTHS[d.getUTCMonth()].slice(0, 3) + ' ') + clock(ms);
  }

  function ago(ms) {
    if (!ms) return '';
    var s = Math.max(0, Math.round((now() - ms) / 1000));
    if (s < 60) return 'just now';
    if (s < 3600) return Math.round(s / 60) + ' min ago';
    if (s < 172800) return Math.round(s / 3600) + ' h ago';
    return Math.round(s / 86400) + ' days ago';
  }

  function snr(v) { return (v === null || v === undefined) ? '' : (v > 0 ? '+' : v < 0 ? '−' : '') + Math.abs(v) + ' dB'; }

  // ------------------------------------------------------------------ feed

  function load() {
    var ctl = ('AbortController' in window) ? new AbortController() : null;
    var timer = ctl ? setTimeout(function () { ctl.abort(); }, 8000) : null;
    fetch(FEED, { cache: 'no-store', credentials: 'same-origin', signal: ctl ? ctl.signal : undefined })
      .then(function (r) {
        if (!r.ok) throw new Error(r.status === 401 ? 'PIN needed, reload the page' : r.status === 429 ? 'too many wrong PINs, wait a few minutes' : r.status === 503 ? 'the tablet isn\'t ready yet' : 'HTTP ' + r.status);
        return r.json();
      }, function () { throw new Error('can\'t reach the radio tablet'); })
      .then(function (d) {
        if (!d || d.version !== 1) throw new Error('unexpected feed, reload the page');
        state.failures = 0;
        state.lastOk = Date.now();
        state.skew = d.generatedMs - Date.now();
        state.data = d;
        render();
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
    var line = $('status-text'), off = $('offline');
    clear(line);
    off.hidden = !error;
    $('status').className = 'status ' + (error ? 'bad' : 'ok');
    if (error) {
      line.textContent = 'Not updating';
      off.textContent = 'Not updating: ' + error + '. ' + (state.lastOk ? 'Last update ' + ago(state.lastOk + state.skew) + '. ' : '') + 'Trying again.';
      return;
    }
    var d = state.data;
    var last = d.traffic && d.traffic.length ? d.traffic[0].timeMs : 0;
    line.appendChild(el('span', 'quiet', (last ? 'Last traffic ' + ago(last) : 'Nothing heard yet') + ' · '));
    line.appendChild(document.createTextNode('Updated ' + clock(d.generatedMs)));
  }

  // ------------------------------------------------------------------ render

  function render() {
    var b = state.data.base || {}, box = $('base');
    clear(box);
    box.appendChild(el('b', null, b.call || 'No callsign set'));
    if (b.grid) box.appendChild(el('span', null, b.grid));
    if (b.band) box.appendChild(el('span', null, b.band));
    $('demo').hidden = !b.demo;
    renderTraffic();
    renderDigest();
    var stations = (state.data.stations || []).length;
    $('count-map').textContent = stations || '';
    window.JS8Map.update(state.data);
  }

  function words(m) {
    return ((m.from || '') + ' ' + (m.to || '') + ' ' + (m.text || '')).toUpperCase();
  }

  function renderTraffic() {
    var all = state.data.traffic || [];
    var q = $('filter').value.trim().toUpperCase();
    var showHb = $('show-hb').checked, showSent = $('show-sent').checked;
    var box = $('traffic-list');
    clear(box);
    var shown = 0, heard = 0, day = null, list = null;
    all.forEach(function (m) {
      if (!m.sent && !m.heartbeat) heard++;
      if (shown >= MAX_ROWS) return;
      if (m.heartbeat && !showHb) return;
      if (m.sent && !showSent) return;
      if (q && words(m).indexOf(q) < 0) return;
      shown++;
      if (dayNumber(m.timeMs) !== day) {
        day = dayNumber(m.timeMs);
        box.appendChild(el('h2', 'day', dayName(m.timeMs)));
        list = el('ol', 'traffic');
        box.appendChild(list);
      }
      list.appendChild(message(m));
    });
    var empty = $('traffic-empty');
    empty.hidden = shown > 0;
    empty.textContent = !all.length ? 'Nothing heard yet.' : q ? 'Nothing matches the filter.' : 'Only heartbeats or the base\'s own messages so far. Use the buttons above to show them.';
    $('count-traffic').textContent = heard || '';
  }

  function message(m) {
    var distress = /\b(MAYDAY|SOS|EMERGENCY|MEDEVAC)\b/.test((m.text || '').toUpperCase());
    var li = el('li', 'msg' + (m.sent ? ' sent' : '') + (m.heartbeat ? ' hb' : '') + (distress ? ' distress' : ''));
    li.appendChild(el('div', 'time', clock(m.timeMs)));
    var who = el('div', 'who');
    who.appendChild(m.from ? document.createTextNode(m.from) : el('span', 'nobody', 'unknown'));
    if (m.to) who.appendChild(el('span', 'to', ' → ' + m.to));
    li.appendChild(who);
    li.appendChild(el('div', 'snr', m.sent ? 'sent' : snr(m.snr)));
    var text = el('div', 'text');
    if (distress) text.appendChild(el('span', 'tag alert', 'distress word'));
    if (!m.complete) text.appendChild(el('span', 'tag partial', m.missingFrames > 0 ? m.missingFrames + ' part' + (m.missingFrames === 1 ? '' : 's') + ' missing' : 'incomplete'));
    text.appendChild(document.createTextNode(m.text || ''));
    li.appendChild(text);
    return li;
  }

  function renderDigest() {
    var box = $('digest-body'), g = state.data.digest, count = $('count-digest');
    clear(box);
    count.textContent = '';
    count.className = 'count';
    if (!g) { box.appendChild(el('p', 'empty', 'The digest isn\'t ready yet.')); return; }
    box.appendChild(el('h2', 'headline', g.headline));
    box.appendChild(el('p', 'window', g.window));
    var alerts = 0;
    var first = el('div', 'first'), columns = el('div', 'columns'), nothing = el('ul', 'nothing');
    (g.sections || []).forEach(function (s) {
      var tone = safeTone(s.tone);
      if (!s.lines || !s.lines.length) {
        var none = el('li');
        none.appendChild(el('b', null, s.title + ': '));
        none.appendChild(document.createTextNode(s.empty));
        nothing.appendChild(none);
        return;
      }
      var sec = el('div', 'section tone-' + tone);
      sec.appendChild(el('h2', null, s.title));
      var ul = el('ul');
      s.lines.forEach(function (l) {
        var t = safeTone(l.tone);
        if (t === 'RED' || t === 'AMBER') alerts++;
        var li = el('li', t === 'NEUTRAL' ? '' : 'dotted tone-' + t, l.text);
        if (l.detail) li.appendChild(el('span', 'detail', l.detail));
        ul.appendChild(li);
      });
      sec.appendChild(ul);
      // What needs attention stays on top; the rest flows into columns below it.
      (tone === 'RED' || tone === 'AMBER' ? first : columns).appendChild(sec);
    });
    if (first.firstChild) box.appendChild(first);
    if (columns.firstChild) box.appendChild(columns);
    if (nothing.firstChild) box.appendChild(nothing);
    if (alerts) { count.textContent = alerts; count.className = 'count alert'; }
  }

  function safeTone(t) { return /^(RED|AMBER|GREEN|NEUTRAL)$/.test(t) ? t : 'NEUTRAL'; }

  // ------------------------------------------------------------------ controls

  function show(view) {
    if (VIEWS.indexOf(view) < 0) view = 'traffic';
    state.view = view;
    VIEWS.forEach(function (v) {
      $('view-' + v).hidden = v !== view;
      $('tab-' + v).setAttribute('aria-selected', v === view ? 'true' : 'false');
    });
    document.body.className = 'on-' + view;
    // The map sizes itself to its box, which is only measurable once shown.
    if (view === 'map') window.JS8Map.shown();
    if (location.hash !== '#' + view) history.replaceState(null, '', '#' + view);
  }

  function start() {
    VIEWS.forEach(function (v) {
      $('tab-' + v).addEventListener('click', function () { show(v); window.scrollTo(0, 0); });
    });
    ['filter', 'show-hb', 'show-sent'].forEach(function (id) {
      $(id).addEventListener('input', function () { if (state.data) renderTraffic(); });
    });
    // Relative times ("3 min ago") move on between updates.
    setInterval(function () { if (state.data && !state.failures) status(); }, 15000);
    window.addEventListener('hashchange', function () { show(location.hash.slice(1)); });
    show(location.hash.slice(1));
    load();
  }

  window.JS8Dash = { $: $, el: el, clear: clear, now: now, utc: utc, ago: ago, snr: snr };
  // map.js is the next script; both are in place once the document is.
  document.addEventListener('DOMContentLoaded', start);
})();
