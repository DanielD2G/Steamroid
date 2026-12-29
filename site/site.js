// The home screen: the focus moves with the arrows, the pointer or a controller, as in the app.
const tiles = [...document.querySelectorAll('.tile')];
const backs = [...document.querySelectorAll('.backs img')];
const play = document.querySelector('.play');
const [title, result] = document.querySelector('.now p').children;
let chosen = 0;

function choose(index, focus) {
  chosen = (index + tiles.length) % tiles.length;
  const tile = tiles[chosen];
  tiles.forEach(other => other.classList.toggle('on', other === tile));
  backs.forEach((back, i) => back.classList.toggle('on', i === chosen));
  title.textContent = tile.dataset.name;
  result.textContent = tile.dataset.result;
  play.href = tile.href;
  if (focus) tile.focus({ preventScroll: true });
  const shelf = tile.parentElement;
  shelf.scrollTo({ left: tile.offsetLeft - shelf.firstElementChild.offsetLeft, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
}

tiles.forEach((tile, i) => {
  tile.addEventListener('focus', () => i === chosen || choose(i));
  // The first press chooses a game and the second one opens it.
  let ready = false;
  tile.addEventListener('pointerdown', () => { ready = i === chosen; });
  tile.addEventListener('click', event => {
    if (event.detail && !ready) { event.preventDefault(); choose(i); }
  });
});
document.querySelector('.console').addEventListener('keydown', event => {
  const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
  if (step) { event.preventDefault(); choose(chosen + step, true); }
});

let held = false;
function pad() {
  const now = navigator.getGamepads().find(Boolean);
  if (!now) return;
  const side = now.buttons[15]?.pressed || now.axes[0] > .6 ? 1 : now.buttons[14]?.pressed || now.axes[0] < -.6 ? -1 : 0;
  const open = now.buttons[0]?.pressed;
  if (!held && side) choose(chosen + side, true);
  if (!held && open) location.href = play.href;
  held = Boolean(side || open);
  requestAnimationFrame(pad);
}
addEventListener('gamepadconnected', () => { held = true; requestAnimationFrame(pad); }, { once: true });

const clock = document.querySelector('.clock');
const tell = () => { clock.textContent = new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }); };
tell();
setInterval(tell, 10000);

// The tour: a side menu, with the screen of the chosen row beside it.
const tour = document.querySelector('.screens');
const options = [...tour.querySelectorAll('button')];
tour.classList.add('live');
for (const option of options) {
  option.addEventListener('click', () => options.forEach(other => other.setAttribute('aria-expanded', other === option)));
}

const find = document.querySelector('.find');
const search = find.querySelector('input');
const tabs = [...find.querySelectorAll('button')];
const rows = [...document.querySelectorAll('.games li')];
const none = document.querySelector('.none');
let filter = '';

function show() {
  const text = search.value.trim().toLowerCase();
  for (const row of rows) {
    row.hidden = (filter && row.dataset.status !== filter) || !row.dataset.search.includes(text);
  }
  none.hidden = rows.some(row => !row.hidden);
}

for (const tab of tabs) {
  tab.addEventListener('click', () => {
    filter = tab.dataset.filter;
    tabs.forEach(other => other.setAttribute('aria-pressed', other === tab));
    show();
  });
}
search.addEventListener('input', show);

// Up and down move through the list, as a D-pad does in the app.
document.querySelector('.games').addEventListener('keydown', event => {
  const step = { ArrowDown: 1, ArrowUp: -1 }[event.key];
  if (!step) return;
  const links = rows.filter(row => !row.hidden).map(row => row.firstElementChild);
  const next = links[links.indexOf(document.activeElement) + step];
  if (next) {
    event.preventDefault();
    next.focus();
  }
});

find.hidden = false;
show();
