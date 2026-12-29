// Moves around a page with a controller. The launcher calls window.steamroidPad and taps where press() says.
(() => {
  if (window.steamroidPad) return;
  const SELECTOR = 'a[href],button,input:not([type=hidden]),select,textarea,summary,[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=radio],[onclick],[tabindex]:not([tabindex="-1"])';
  const EDGE = 90;
  let current = null;
  let shownFor = 0;
  let tapping = false;

  const ring = document.createElement('div');
  ring.style.cssText = 'position:fixed;pointer-events:none;z-index:2147483647;border:3px solid #fff;border-radius:6px;box-shadow:0 0 0 1px rgba(0,0,0,.6),0 0 18px rgba(26,159,255,.55);opacity:0;transition:left .13s ease-out,top .13s ease-out,width .13s ease-out,height .13s ease-out,opacity .15s';

  const box = (e) => {
    const r = e.getBoundingClientRect();
    if (r.width > 1 && r.height > 1) return r;
    // A link around a picture or a card can have no size of its own.
    const c = e.firstElementChild;
    return c ? c.getBoundingClientRect() : r;
  };

  const usable = (e) => {
    if (e.disabled || e.closest('[aria-hidden=true],[inert]')) return false;
    const r = box(e);
    if (r.width < 8 || r.height < 8 || r.right < 0 || r.left > innerWidth) return false;
    const s = getComputedStyle(e);
    return s.visibility !== 'hidden' && s.display !== 'none' && Number(s.opacity) > 0.05 && s.pointerEvents !== 'none';
  };

  // What the player can touch at a point, so nothing under a menu or a sticky bar is chosen.
  const onTop = (e, r) => {
    const x = Math.min(Math.max(r.left + r.width / 2, 1), innerWidth - 2);
    for (const y of [r.top + r.height / 2, r.top + 6, r.bottom - 6]) {
      if (y < 0 || y >= innerHeight) continue;
      const hit = document.elementFromPoint(x, y);
      if (hit && (e.contains(hit) || hit.contains(e))) return y;
    }
    return null;
  };

  const place = () => {
    if (!current || !current.isConnected || performance.now() > shownFor) { ring.style.opacity = 0; return; }
    const r = box(current);
    ring.style.left = r.left - 5 + 'px';
    ring.style.top = r.top - 5 + 'px';
    ring.style.width = r.width + 4 + 'px';
    ring.style.height = r.height + 4 + 'px';
    ring.style.opacity = 1;
    requestAnimationFrame(place);
  };

  const mark = (e) => {
    current = e;
    if (!ring.isConnected) document.documentElement.appendChild(ring);
    const resting = performance.now() > shownFor;
    shownFor = performance.now() + 60000;
    e.style.outline = 'none';
    e.focus({ preventScroll: true });
    const r = box(e);
    if (r.top < EDGE) scrollBy({ top: r.top - innerHeight * 0.35, behavior: 'smooth' });
    else if (r.bottom > innerHeight - EDGE) scrollBy({ top: Math.min(r.bottom - innerHeight * 0.65, r.top - EDGE), behavior: 'smooth' });
    // Rows that scroll sideways on their own.
    if (r.left < 0 || r.right > innerWidth) e.scrollIntoView({ block: 'nearest', inline: 'center', behavior: 'smooth' });
    if (resting) requestAnimationFrame(place);
  };

  const all = () => [...document.querySelectorAll(SELECTOR)].filter(usable);

  const first = () => {
    const seen = all().map((e) => [e, box(e)]).filter(([e, r]) => r.top >= 0 && r.bottom <= innerHeight && onTop(e, r) !== null);
    seen.sort((a, b) => a[1].top - b[1].top || a[1].left - b[1].left);
    return seen.length ? seen[0][0] : null;
  };

  const nearest = (way) => {
    const from = box(current);
    const flat = way === 'left' || way === 'right';
    const reach = innerHeight * 0.9;
    let best = null;
    let least = Infinity;
    for (const e of all()) {
      if (e === current || e.contains(current) || current.contains(e)) continue;
      const r = box(e);
      if (r.top > innerHeight + reach || r.bottom < -reach) continue;
      const ahead = { left: from.left - r.right, right: r.left - from.right, up: from.top - r.bottom, down: r.top - from.bottom }[way];
      const step = { left: from.left - r.left, right: r.right - from.right, up: from.top - r.top, down: r.bottom - from.bottom }[way];
      if (ahead < -6 || step < 4) continue;
      const apart = flat
        ? Math.max(0, r.top - from.bottom, from.top - r.bottom)
        : Math.max(0, r.left - from.right, from.left - r.right);
      if (flat && apart > 0) continue;
      const centre = flat
        ? Math.abs(r.top + r.height / 2 - from.top - from.height / 2)
        : Math.abs(r.left + r.width / 2 - from.left - from.width / 2);
      const cost = Math.max(0, ahead) + apart * 2 + centre * 0.25;
      if (cost >= least) continue;
      if (r.top < innerHeight && r.bottom > 0 && onTop(e, r) === null) continue;
      least = cost;
      best = e;
    }
    return best;
  };

  const scroller = () => {
    for (let e = current && current.isConnected ? current : null; e; e = e.parentElement)
      if (e.scrollHeight > e.clientHeight + 4 && /auto|scroll/.test(getComputedStyle(e).overflowY)) return e;
    return document.scrollingElement || document.documentElement;
  };

  window.steamroidPad = {
    // Answers 'edge' when there is nothing further that way.
    move(way) {
      if (!current || !current.isConnected || !usable(current)) {
        const e = first();
        if (e) { mark(e); return 'moved'; }
      } else {
        const e = nearest(way);
        if (e) { mark(e); return 'moved'; }
      }
      if (way === 'left' || way === 'right') return 'edge';
      const s = scroller();
      const before = s.scrollTop;
      const room = way === 'down' ? s.scrollHeight - s.clientHeight - before : before;
      if (room < 2) return 'edge';
      s.scrollBy({ top: (way === 'down' ? 1 : -1) * innerHeight * 0.6, behavior: 'smooth' });
      return 'scrolled';
    },
    // Where to tap for what is chosen, in CSS pixels of the view.
    press() {
      if (!current || !current.isConnected) return null;
      const r = box(current);
      const y = onTop(current, r);
      if (y === null) return null;
      shownFor = performance.now() + 60000;
      const v = window.visualViewport;
      tapping = true;
      setTimeout(() => { tapping = false; }, 500);
      const x = Math.min(Math.max(r.left + r.width / 2, 1), innerWidth - 2);
      return [(x - v.offsetLeft) / v.width, (y - v.offsetTop) / v.height];
    },
    scroll(by) { scroller().scrollBy({ top: by * innerHeight, behavior: 'smooth' }); },
    rest() { shownFor = 0; ring.style.opacity = 0; },
  };
  addEventListener('touchstart', (e) => { if (e.isTrusted && !tapping) window.steamroidPad.rest(); }, { passive: true, capture: true });
})();
