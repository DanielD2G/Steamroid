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
