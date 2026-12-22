// The dashboard's map: stations on country, state and lake outlines, drawn on a canvas. No tiles and
// no library, so it works with no internet. The outlines (map.json, built by
// scripts/dashboard-map.py) are fetched the first time the map is opened; without them the stations
// are drawn on grid squares alone.
(function () {
  'use strict';

  var D = window.JS8Dash, $ = D.$, el = D.el;
  var OUTLINES = '/map.json';
  var UNIT = 100000; // the world's width in outline coordinates: big enough for the canvas's arithmetic
  var NEAR_KM = 1500;
  var MAX_LAT = 85.05;
  var LABEL_FONT = '600 12px ui-monospace, "SF Mono", Menlo, Consolas, "Roboto Mono", monospace';

  var canvas = $('map-canvas'), ctx = canvas.getContext('2d');
  var data = null, base = null, stations = [], squares = [], links = [];
  var outlines = null, asked = false;
  var hours = 0, sort = 'recent', fit = 'all'; // fit: 'all', 'near', or null once the viewer moved the map
  var W = 0, H = 0, view = { x: 0.5, y: 0.5, z: 1000 }; // centre in world widths, z = pixels per world
  var selected = null, hover = null; // a square's key
  var colours = null, queued = false;

  // ------------------------------------------------------------------ geometry

  function rad(d) { return d * Math.PI / 180; }

  function km(a, b) {
    var dLat = rad(b.lat - a.lat), dLon = rad(b.lon - a.lon);
    var h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
    return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(h)));
  }

  function bearing(a, b) {
    var y = Math.sin(rad(b.lon - a.lon)) * Math.cos(rad(b.lat));
    var x = Math.cos(rad(a.lat)) * Math.sin(rad(b.lat)) - Math.sin(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.cos(rad(b.lon - a.lon));
    return (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
  }

  // Web Mercator, the world 1 wide and 1 high: the same projection as the app's own map.
  function worldX(lon) { return (lon + 180) / 360; }
  function worldY(lat) {
    var s = Math.sin(rad(Math.max(-MAX_LAT, Math.min(MAX_LAT, lat))));
    return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
  }

  // The copy of x nearest to ref, so a map centred on the Pacific isn't cut at 180°.
  function wrap(x, ref) { return x + Math.round(ref - x); }

  function sx(x) { return (x - view.x) * view.z + W / 2; }
  function sy(y) { return (y - view.y) * view.z + H / 2; }

  // The great circle from a to b, as world points.
  function arc(a, b) {
    var d = km(a, b) / 6371, n = Math.max(1, Math.min(32, Math.ceil(d * 24))), pts = [[a.x, a.y]];
    for (var i = 1; i < n; i++) {
      var f = i / n, p = Math.sin((1 - f) * d) / Math.sin(d), q = Math.sin(f * d) / Math.sin(d);
      var x = p * Math.cos(rad(a.lat)) * Math.cos(rad(a.lon)) + q * Math.cos(rad(b.lat)) * Math.cos(rad(b.lon));
      var y = p * Math.cos(rad(a.lat)) * Math.sin(rad(a.lon)) + q * Math.cos(rad(b.lat)) * Math.sin(rad(b.lon));
      var z = p * Math.sin(rad(a.lat)) + q * Math.sin(rad(b.lat));
      var lon = Math.atan2(y, x) * 180 / Math.PI, lat = Math.atan2(z, Math.sqrt(x * x + y * y)) * 180 / Math.PI;
      pts.push([wrap(worldX(lon), pts[i - 1][0]), worldY(lat)]);
    }
    pts.push([wrap(worldX(b.lon), pts[pts.length - 1][0]), b.y]);
    return pts;
  }

  // ------------------------------------------------------------------ outlines

  function loadOutlines() {
    if (asked) return;
    asked = true;
    fetch(OUTLINES, { credentials: 'same-origin' })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); })
      .then(function (m) { outlines = prepare(m); redraw(); })
      .catch(function () { setTimeout(function () { asked = false; if (!$('view-map').hidden) loadOutlines(); }, 15000); });
  }

  function prepare(m) {
    if (!m || m.version !== 1) throw new Error('unexpected outlines');
    var arcs = m.arcs.map(function (flat) {
      var pts = [], x = 0, y = 0;
      for (var i = 0; i < flat.length; i += 2) {
        x += flat[i];
        y += flat[i + 1];
        pts.push([worldX(x / m.scale) * UNIT, worldY(y / m.scale) * UNIT, Math.abs(x) === 180 * m.scale || y < -MAX_LAT * m.scale]);
      }
      return pts;
    });
    function shape(rings) {
      var box = [Infinity, Infinity, -Infinity, -Infinity], path = new Path2D(), pen = false;
      rings.forEach(function (n) {
        var pts = n >= 0 ? arcs[n] : arcs[-1 - n].slice().reverse();
        pts.forEach(function (p) {
          box = [Math.min(box[0], p[0]), Math.min(box[1], p[1]), Math.max(box[2], p[0]), Math.max(box[3], p[1])];
          if (pen) path.lineTo(p[0], p[1]); else path.moveTo(p[0], p[1]);
          pen = true;
        });
      });
      return { path: path, box: box };
    }
    // Borders are stroked arc by arc: a shared border once, and never along 180° or the bottom edge,
    // where a shape is only cut, not bounded.
    function line(n) {
      var pts = arcs[n], s = shape([n]), path = new Path2D();
      pts.forEach(function (p, i) {
        if (i && !(p[2] && pts[i - 1][2])) path.lineTo(p[0], p[1]); else path.moveTo(p[0], p[1]);
      });
      return { path: path, box: s.box };
    }
    var used = {};
    m.land.forEach(function (ring) { ring.forEach(function (n) { used[n >= 0 ? n : -1 - n] = true; }); });
    return {
      land: m.land.map(shape),
      lakes: m.lakes.map(shape),
      borders: Object.keys(used).map(function (n) { return line(+n); }),
      states: m.states.map(line)
    };
  }

  // ------------------------------------------------------------------ data

  function update(d) {
    data = d;
    var b = d.base || {};
    base = isPlace(b) ? { call: b.call || 'BASE', grid: b.grid, lat: b.lat, lon: b.lon, x: worldX(b.lon), y: worldY(b.lat) } : null;
    refresh();
  }

  function isPlace(p) { return typeof p.lat === 'number' && typeof p.lon === 'number'; }

  // Rebuilds what is shown from the feed and the choices above the map.
  function refresh() {
    if (!data) return;
    var since = hours ? data.generatedMs - hours * 3600000 : 0;
    var all = (data.stations || []).filter(isPlace);
    var ref = base ? base.x : middle(all);
    // No prototype: a "callsign" off the air could be a word like "constructor".
    var byCall = Object.create(null), byKey = Object.create(null);
    stations = all.filter(function (s) { return s.lastHeardMs >= since; }).map(function (s) {
      var p = {
        call: s.call, grid: s.grid, lat: s.lat, lon: s.lon, snr: s.snr, approx: s.approx, worked: s.worked, bands: s.bands || [],
        lastHeardMs: s.lastHeardMs, x: wrap(worldX(s.lon), ref), y: worldY(s.lat), key: s.lat + ',' + s.lon,
        km: base ? km(base, s) : null, links: []
      };
      byCall[p.call] = p;
      return p;
    }).sort(function (a, c) { return c.lastHeardMs - a.lastHeardMs; });

    // Stations in the same square share a point: one dot, with how many.
    squares = [];
    stations.forEach(function (s) {
      var q = byKey[s.key];
      if (!q) {
        q = byKey[s.key] = { key: s.key, lat: s.lat, lon: s.lon, x: s.x, y: s.y, stations: [], worked: false, approx: true };
        squares.push(q);
      }
      q.stations.push(s);
      q.worked = q.worked || s.worked;
      q.approx = q.approx && s.approx;
    });

    links = [];
    (data.links || []).forEach(function (l) {
      var a = byCall[l.a], c = byCall[l.b];
      if (!a || !c || l.lastHeardMs < since) return;
      a.links.push({ call: c.call, snr: l.snr });
      c.links.push({ call: a.call, snr: l.snr });
      if (a.key !== c.key) links.push({ a: a, b: c, points: arc(a, c) });
    });
    squares.forEach(function (q) { if (q.worked && base) q.path = arc(base, q); });

    if (selected && !byKey[selected]) selected = null;
    if (hover && !byKey[hover]) hover = null;
    var note = $('map-note');
    note.hidden = stations.length > 0;
    note.textContent = all.length ? 'No stations in the last ' + (hours === 1 ? 'hour' : hours + ' hours') + '.' : 'No stations with a grid square yet.';
    $('fit-near').hidden = !base;
    $('sorts').hidden = !base;
    renderList();
    renderCard();
    if (fit) refit();
    redraw();
  }

  // The middle of the longitudes, as a direction, so stations either side of 180° stay together.
  function middle(list) {
    var x = 0, y = 0;
    list.forEach(function (s) { x += Math.cos(rad(s.lon)); y += Math.sin(rad(s.lon)); });
    return worldX(Math.atan2(y, x) * 180 / Math.PI);
  }

  // ------------------------------------------------------------------ view

  function measure() {
    var box = $('mapwrap').getBoundingClientRect(), ratio = window.devicePixelRatio || 1;
    if (!box.width) return false;
    W = $('mapwrap').clientWidth;
    H = $('mapwrap').clientHeight;
    if (canvas.width !== Math.round(W * ratio) || canvas.height !== Math.round(H * ratio)) {
      canvas.width = Math.round(W * ratio);
      canvas.height = Math.round(H * ratio);
    }
    return true;
  }

  function limit() {
    view.z = Math.max(W, H, Math.min(W * 120, view.z)); // the whole world, to about 3° across
    view.y = Math.max(H / 2 / view.z, Math.min(1 - H / 2 / view.z, view.y));
  }

  function refit() {
    if (!W) return;
    var pts = squares.filter(function (q) { return fit !== 'near' || km(base, q) <= NEAR_KM; });
    if (base) pts = pts.concat([base]);
    if (!pts.length) {
      view = { x: 0.5, y: 0.4, z: W };
      limit();
      return;
    }
    var x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
    pts.forEach(function (p) {
      x0 = Math.min(x0, p.x); x1 = Math.max(x1, p.x);
      y0 = Math.min(y0, p.y); y1 = Math.max(y1, p.y);
    });
    // Room for the callsigns, and for the buttons along the top. Never closer than about 25°: a few
    // dots need a coast or some borders around them to say where they are.
    var side = Math.min(60, W * 0.12), top = 64, bottom = 30;
    view.z = Math.min((W - 2 * side) / Math.max(x1 - x0, 0.07), (H - top - bottom) / Math.max(y1 - y0, 0.045));
    view.x = (x0 + x1) / 2;
    view.y = (y0 + y1) / 2 - (top - bottom) / 2 / view.z;
    limit();
  }

  function zoom(factor, px, py) {
    if (px === undefined) { px = W / 2; py = H / 2; }
    var x = view.x + (px - W / 2) / view.z, y = view.y + (py - H / 2) / view.z;
    view.z *= factor;
    limit();
    view.x = x - (px - W / 2) / view.z;
    view.y = y - (py - H / 2) / view.z;
    limit();
    fit = null;
    redraw();
  }

  // ------------------------------------------------------------------ drawing

  function redraw() {
    if (queued) return;
    queued = true;
    requestAnimationFrame(function () { queued = false; draw(); });
  }

  function readColours() {
    var css = getComputedStyle(document.documentElement);
    colours = {};
    ['bg', 'text', 'muted', 'base', 'worked', 'heard', 'water', 'land', 'border', 'state', 'grid', 'link', 'on-fill'].forEach(function (n) {
      colours[n] = css.getPropertyValue('--' + n).trim();
    });
  }

  function draw() {
    if (!data || $('view-map').hidden || !measure()) return;
    if (!colours) readColours();
    var ratio = canvas.width / W;
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    ctx.globalAlpha = 1;
    ctx.setLineDash([]);
    ctx.fillStyle = colours.water;
    ctx.fillRect(0, 0, W, H);
    if (outlines) drawOutlines(ratio);
    if ($('show-grid').checked || !outlines) drawGrid();
    drawLines();
    drawStations();
  }

  function drawOutlines(ratio) {
    var k = view.z / UNIT, left = view.x - W / 2 / view.z, right = view.x + W / 2 / view.z;
    var top = (view.y - H / 2 / view.z) * UNIT, bottom = (view.y + H / 2 / view.z) * UNIT;
    // Once per copy of the world in sight.
    for (var copy = Math.floor(left); copy <= Math.floor(right); copy++) {
      var x0 = (left - copy) * UNIT, x1 = (right - copy) * UNIT;
      var each = function (shapes, paint) {
        shapes.forEach(function (s) {
          if (s.box[2] >= x0 && s.box[0] <= x1 && s.box[3] >= top && s.box[1] <= bottom) paint(s.path);
        });
      };
      var fill = function (p) { ctx.fill(p); }, stroke = function (p) { ctx.stroke(p); };
      ctx.save();
      ctx.setTransform(ratio * k, 0, 0, ratio * k, ratio * (W / 2 + (copy - view.x) * view.z), ratio * (H / 2 - view.y * view.z));
      ctx.lineJoin = 'round';
      ctx.fillStyle = colours.land;
      each(outlines.land, fill);
      ctx.strokeStyle = colours.state;
      ctx.lineWidth = 1 / k;
      if (view.z > 2500) each(outlines.states, stroke);
      ctx.fillStyle = colours.water;
      each(outlines.lakes, fill);
      ctx.strokeStyle = colours.border;
      each(outlines.borders, stroke);
      ctx.restore();
    }
  }

  // Maidenhead grid: 20° × 10° fields, and the 2° × 1° squares inside them once there is room.
  function drawGrid() {
    var perDegree = view.z / 360, fine = perDegree * 2 >= 46;
    var stepX = fine ? 2 : 20, stepY = fine ? 1 : 10;
    var west = (view.x - W / 2 / view.z) * 360 - 180, east = (view.x + W / 2 / view.z) * 360 - 180;
    ctx.strokeStyle = colours.grid;
    ctx.fillStyle = colours.muted;
    ctx.font = (fine ? 11 : 13) + 'px system-ui, sans-serif';
    ctx.textAlign = 'left';
    ctx.textBaseline = 'top';
    ctx.lineWidth = 1;
    ctx.globalAlpha = 0.7;
    for (var lon = Math.floor(west / stepX) * stepX; lon <= east; lon += stepX) {
      var x = sx(worldX(lon));
      line([[x, 0], [x, H]]);
      for (var lat = -80; lat < 85; lat += stepY) {
        var y = sy(worldY(lat + stepY));
        if (y > H || y < -200) continue;
        var l = ((lon + 180) % 360 + 360) % 360, m = lat + 90;
        var name = String.fromCharCode(65 + Math.floor(l / 20), 65 + Math.floor(m / 10)) + (fine ? Math.floor(l % 20 / 2) + '' + Math.floor(m % 10) : '');
        ctx.fillText(name, x + 4, y + 4);
      }
    }
    for (var la = -80; la <= 85; la += stepY) line([[0, sy(worldY(la))], [W, sy(worldY(la))]]);
    ctx.globalAlpha = 1;
  }

  function line(pts) {
    ctx.beginPath();
    pts.forEach(function (p, i) { if (i) ctx.lineTo(p[0], p[1]); else ctx.moveTo(p[0], p[1]); });
    ctx.stroke();
  }

  function world(pts) { line(pts.map(function (p) { return [sx(p[0]), sy(p[1])]; })); }

  function drawLines() {
    ctx.lineWidth = 1.5;
    ctx.strokeStyle = colours.worked;
    squares.forEach(function (q) {
      if (!q.path) return;
      ctx.globalAlpha = !selected ? 0.55 : q.key === selected ? 1 : 0.15;
      world(q.path);
    });
    // Other stations' contacts: all of them when asked for, always those of the chosen station.
    var every = $('show-links').checked;
    var some = links.some(function (l) { return every || l.a.key === selected || l.b.key === selected; });
    $('legend-links').hidden = !some;
    ctx.strokeStyle = colours.link;
    ctx.setLineDash([5, 4]);
    links.forEach(function (l) {
      var mine = l.a.key === selected || l.b.key === selected;
      if (!mine && !every) return;
      ctx.globalAlpha = mine ? 1 : selected ? 0.15 : 0.6;
      world(l.points);
    });
    ctx.setLineDash([]);
    ctx.globalAlpha = 1;
  }

  function radius(q) { return (q.stations.length > 1 ? 9 : q.worked ? 6 : 5) - (W < 500 ? 1 : 0); }

  // Who is lit while a station is chosen: it, and the stations it was heard working.
  function related() {
    if (!selected) return null;
    var lit = {};
    lit[selected] = true;
    links.forEach(function (l) {
      if (l.a.key === selected) lit[l.b.key] = true;
      if (l.b.key === selected) lit[l.a.key] = true;
    });
    return lit;
  }

  function drawStations() {
    var lit = related(), taken = [];
    var seen = squares.filter(function (q) { var x = sx(q.x), y = sy(q.y); return x > -20 && x < W + 20 && y > -20 && y < H + 20; });
    // The most recent are drawn last, on top.
    seen.slice().reverse().forEach(function (q) {
      var x = sx(q.x), y = sy(q.y), r = radius(q);
      taken.push([x - r - 1, y - r - 1, x + r + 1, y + r + 1]);
      ctx.globalAlpha = !lit || lit[q.key] ? 1 : 0.3;
      ctx.beginPath();
      ctx.arc(x, y, r, 0, 2 * Math.PI);
      ctx.fillStyle = q.worked ? colours.worked : colours.heard;
      ctx.strokeStyle = colours.water;
      ctx.lineWidth = 3;
      ctx.stroke();
      if (q.approx) {
        ctx.fillStyle = colours.land;
        ctx.fill();
        ctx.strokeStyle = q.worked ? colours.worked : colours.heard;
        ctx.lineWidth = 2;
        ctx.stroke();
      } else {
        ctx.fill();
      }
      if (q.stations.length > 1) {
        ctx.fillStyle = q.approx ? colours.text : colours['on-fill'];
        ctx.font = '700 11px system-ui, sans-serif';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(String(q.stations.length), x, y + 0.5);
      }
      if (q.key === selected || q.key === hover) {
        ctx.beginPath();
        ctx.arc(x, y, r + 4, 0, 2 * Math.PI);
        ctx.strokeStyle = colours.text;
        ctx.lineWidth = 2;
        ctx.stroke();
      }
    });
    ctx.globalAlpha = 1;
    if (base) {
      var bx = sx(base.x), by = sy(base.y);
      ctx.fillStyle = colours.base;
      ctx.strokeStyle = colours.water;
      ctx.lineWidth = 3;
      ctx.strokeRect(bx - 7, by - 7, 14, 14);
      ctx.fillRect(bx - 7, by - 7, 14, 14);
      taken.push([bx - 8, by - 8, bx + 8, by + 8]);
      label(base.call, bx, by, 8, colours.base, taken, true);
    }
    // Callsigns where they fit: the chosen station and its contacts, then who the base worked, then
    // the most recent. The rest appear on zooming in, and are all in the list.
    function rank(q) { return q.key === selected || q.key === hover ? 0 : lit && lit[q.key] ? 1 : q.worked ? 2 : 3; }
    seen.map(function (q, i) { return { q: q, i: i, rank: rank(q) }; })
      .sort(function (a, b) { return a.rank - b.rank || a.i - b.i; })
      .forEach(function (o) {
        if (lit && !lit[o.q.key] && o.rank > 1) return;
        var n = o.q.stations.length;
        label(o.q.stations[0].call + (n > 1 ? ' +' + (n - 1) : ''), sx(o.q.x), sy(o.q.y), radius(o.q), colours.text, taken, o.rank === 0);
      });
  }

  // Writes text beside a dot in the first free place: right, left, below, above. With must, on the
  // right even if it covers something.
  function label(text, x, y, r, colour, taken, must) {
    ctx.font = LABEL_FONT;
    var w = ctx.measureText(text).width, g = r + 4;
    var spots = [[x + g, y - 7], [x - g - w, y - 7], [x - w / 2, y + g - 1], [x - w / 2, y - g - 13]];
    var spot = null;
    for (var i = 0; i < spots.length && !spot; i++) {
      var a = [spots[i][0] - 2, spots[i][1], spots[i][0] + w + 2, spots[i][1] + 14];
      if (a[0] < 0 || a[2] > W || a[1] < 0 || a[3] > H) continue;
      if (!taken.some(function (t) { return a[0] < t[2] && a[2] > t[0] && a[1] < t[3] && a[3] > t[1]; })) spot = a;
    }
    if (!spot) {
      if (!must) return;
      spot = [spots[0][0] - 2, spots[0][1], spots[0][0] + w + 2, spots[0][1] + 14];
    }
    taken.push(spot);
    ctx.textAlign = 'left';
    ctx.textBaseline = 'middle';
    ctx.lineJoin = 'round';
    ctx.lineWidth = 3.5;
    ctx.strokeStyle = colours.water;
    ctx.strokeText(text, spot[0] + 2, spot[1] + 7.5);
    ctx.fillStyle = colour;
    ctx.fillText(text, spot[0] + 2, spot[1] + 7.5);
  }

  // ------------------------------------------------------------------ list and card

  function where(s) {
    return base ? Math.round(s.km) + ' km · ' + Math.round(bearing(base, s)) % 360 + '°' : '';
  }

  function keyClass(s) { return 'key ' + (s.approx ? 'approx' : s.worked ? 'worked' : 'heard') + '-key'; }

  function renderList() {
    var list = $('stations'), scroll = list.scrollTop;
    var focus = list.contains(document.activeElement) ? document.activeElement.getAttribute('data-call') : null;
    D.clear(list);
    var rows = stations.slice();
    if (sort === 'near' && base) rows.sort(function (a, b) { return a.km - b.km; });
    rows.forEach(function (s) {
      var li = el('li'), b = el('button');
      b.type = 'button';
      b.setAttribute('data-call', s.call);
      b.setAttribute('data-key', s.key);
      b.setAttribute('aria-pressed', s.key === selected ? 'true' : 'false');
      b.appendChild(el('span', keyClass(s)));
      b.appendChild(el('span', 'call', s.call));
      b.appendChild(el('span', 'right', D.ago(s.lastHeardMs)));
      b.appendChild(el('span', 'where', [s.grid, where(s)].filter(Boolean).join(' · ')));
      b.appendChild(el('span', 'right', D.snr(s.snr)));
      b.addEventListener('click', function () { choose(s.key === selected ? null : s.key, true); });
      li.appendChild(b);
      list.appendChild(li);
      if (s.call === focus) b.focus({ preventScroll: true });
    });
    list.scrollTop = scroll;
    $('count-shown').textContent = stations.length || '';
  }

  function renderCard() {
    var card = $('card'), q = squares.filter(function (s) { return s.key === selected; })[0];
    D.clear(card);
    card.hidden = !q;
    if (!q) return;
    var close = el('button', 'close', '×');
    close.type = 'button';
    close.setAttribute('aria-label', 'Close');
    close.addEventListener('click', function () { choose(null); });
    card.appendChild(close);
    q.stations.forEach(function (s) {
      var part = el('div', 'part');
      part.appendChild(el('h3', null, s.call));
      part.appendChild(el('div', null, [s.grid, where(s)].filter(Boolean).join(' · ')));
      part.appendChild(el('div', null, [D.snr(s.snr), s.bands.join(', ')].filter(Boolean).join(' · ')));
      part.appendChild(el('div', 'sub', 'Heard ' + D.utc(s.lastHeardMs) + ', ' + D.ago(s.lastHeardMs)));
      if (s.worked) part.appendChild(el('div', 'sub', 'Worked by the base'));
      if (s.approx) part.appendChild(el('div', 'sub', 'Placed from the licence address, not a grid it sent'));
      if (s.links.length) {
        var some = s.links.slice(0, 5).map(function (l) { return l.call + (D.snr(l.snr) ? ' (' + D.snr(l.snr) + ')' : ''); });
        part.appendChild(el('div', 'sub', 'In contact with ' + some.join(', ') + (s.links.length > 5 ? ' and ' + (s.links.length - 5) + ' more' : '')));
      }
      card.appendChild(part);
    });
  }

  function choose(key, fromList) {
    selected = key;
    Array.prototype.forEach.call(document.querySelectorAll('#stations button'), function (b) {
      var on = b.getAttribute('data-key') === key;
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      if (on && !fromList && $('stations').scrollHeight > $('stations').clientHeight) b.scrollIntoView({ block: 'nearest' });
    });
    renderCard();
    var q = squares.filter(function (s) { return s.key === key; })[0];
    if (q && fromList) {
      var x = sx(q.x), y = sy(q.y);
      if (x < 20 || x > W - 60 || y < 20 || y > H - 20) {
        view.x = q.x;
        view.y = q.y;
        fit = null;
        limit();
      }
      // On a phone the list is below the map: bring the map back into sight.
      var box = $('mapwrap').getBoundingClientRect();
      if (box.top < 0 || box.bottom > window.innerHeight) $('mapwrap').scrollIntoView({ block: 'center' });
    }
    redraw();
  }

  // ------------------------------------------------------------------ controls

  function hit(x, y) {
    var best = null, near = 18;
    squares.forEach(function (q) {
      var dx = sx(q.x) - x, dy = sy(q.y) - y, d = Math.sqrt(dx * dx + dy * dy);
      if (d < near) { near = d; best = q.key; }
    });
    return best;
  }

  var fingers = {}, moved = 0, spread = 0;

  function at(e) {
    var box = canvas.getBoundingClientRect();
    return { x: e.clientX - box.left, y: e.clientY - box.top };
  }

  function grip() {
    var ids = Object.keys(fingers), a = fingers[ids[0]], b = fingers[ids[1]] || a;
    return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2, d: Math.sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)), n: ids.length };
  }

  canvas.addEventListener('pointerdown', function (e) {
    if (e.button || Object.keys(fingers).length > 1) return;
    if (!Object.keys(fingers).length) moved = 0;
    fingers[e.pointerId] = at(e);
    canvas.setPointerCapture(e.pointerId);
    spread = grip().d;
  });
  canvas.addEventListener('pointermove', function (e) {
    var p = at(e);
    if (!fingers[e.pointerId]) {
      if (e.pointerType !== 'mouse') return;
      var over = hit(p.x, p.y);
      canvas.className = over ? 'over' : '';
      if (over !== hover) { hover = over; redraw(); }
      return;
    }
    var was = grip();
    fingers[e.pointerId] = p;
    var is = grip();
    moved += Math.abs(is.x - was.x) + Math.abs(is.y - was.y) + Math.abs(is.d - was.d);
    if (moved < 6) { fingers[e.pointerId] = p; return; }
    canvas.className = 'moving';
    view.x -= (is.x - was.x) / view.z;
    view.y -= (is.y - was.y) / view.z;
    limit();
    fit = null;
    if (is.n > 1 && spread > 0 && is.d > 0) { zoom(is.d / spread, is.x, is.y); spread = is.d; }
    redraw();
  });
  function release(e) {
    if (!fingers[e.pointerId]) return;
    var p = at(e);
    delete fingers[e.pointerId];
    if (Object.keys(fingers).length) { spread = 0; return; }
    canvas.className = '';
    if (e.type === 'pointerup' && moved < 6) { var key = hit(p.x, p.y); choose(key === selected ? null : key); }
  }
  canvas.addEventListener('pointerup', release);
  canvas.addEventListener('pointercancel', release);
  canvas.addEventListener('pointerleave', function () { if (hover) { hover = null; redraw(); } });
  canvas.addEventListener('wheel', function (e) {
    e.preventDefault();
    var p = at(e), step = e.deltaMode === 1 ? e.deltaY * 30 : e.deltaY;
    zoom(Math.exp(-Math.max(-300, Math.min(300, step)) * 0.0022), p.x, p.y);
  }, { passive: false });

  $('zoom-in').addEventListener('click', function () { zoom(1.6); });
  $('zoom-out').addEventListener('click', function () { zoom(1 / 1.6); });
  ['all', 'near'].forEach(function (f) {
    $('fit-' + f).addEventListener('click', function () { fit = f; refit(); redraw(); });
  });
  ['show-links', 'show-grid'].forEach(function (id) { $(id).addEventListener('change', redraw); });

  function pick(group, attribute, act) {
    var buttons = $(group).querySelectorAll('button');
    Array.prototype.forEach.call(buttons, function (b) {
      b.addEventListener('click', function () {
        Array.prototype.forEach.call(buttons, function (o) { o.setAttribute('aria-pressed', o === b ? 'true' : 'false'); });
        act(b.getAttribute(attribute));
      });
    });
  }
  pick('ages', 'data-hours', function (h) { hours = +h; refresh(); });
  pick('sorts', 'data-sort', function (s) { sort = s; $('stations').scrollTop = 0; renderList(); });

  function resized() {
    if (!measure()) return;
    if (fit) refit(); else limit();
    redraw();
  }
  if ('ResizeObserver' in window) new ResizeObserver(resized).observe($('mapwrap'));
  else window.addEventListener('resize', resized);
  var dark = window.matchMedia('(prefers-color-scheme: dark)');
  if (dark.addEventListener) dark.addEventListener('change', function () { colours = null; redraw(); });
  document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && selected) choose(null); });

  window.JS8Map = {
    update: update,
    shown: function () { loadOutlines(); resized(); }
  };
})();
