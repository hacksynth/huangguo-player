import { PluginError, callPlugin, evaluateModule, instantiate, hostGetText } from './host.js';

const DEFAULT_SOURCES = [
  'https://raw.githubusercontent.com/hacksynth/huangguo-plugin/main/manifest.json',
  'https://cdn.jsdelivr.net/gh/hacksynth/huangguo-plugin@main/manifest.json',
];
const PAGE = 24;

const $ = (s) => document.querySelector(s);
const $views = $('#views');
const $title = $('#title');
const $back = $('#back');
const $source = $('#source');

// ---- 小工具 -----------------------------------------------------------------

function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  if (attrs) {
    for (const [k, v] of Object.entries(attrs)) {
      if (v == null || v === false) continue;
      if (k === 'class') el.className = v;
      else if (k === 'text') el.textContent = v;
      else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
      else el.setAttribute(k, v === true ? '' : v);
    }
  }
  for (const c of kids.flat()) {
    if (c == null || c === false) continue;
    el.append(c.nodeType ? c : document.createTextNode(String(c)));
  }
  return el;
}

let toastTimer = 0;
function toast(msg) {
  const t = $('#toast');
  t.textContent = msg;
  t.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove('show'), 2200);
}

function errText(e) {
  if (!e) return '未知错误';
  const map = {
    NETWORK: '网络错误',
    TIMEOUT: '请求超时',
    NOT_FOUND: '内容不存在',
    UPSTREAM_CHANGED: '站点改版了，请更新插件',
    UNSUPPORTED: '不支持',
    CONTENT_LOCKED: '暂不可播',
  };
  const head = map[e.code] || e.code || '';
  return head && e.message && e.message !== e.code ? head + '：' + e.message : e.message || head || String(e);
}

function stateBox(text) {
  return h('div', { class: 'state', text });
}

function errBox(e, retry) {
  return h('div', { class: 'state' }, h('div', { text: errText(e) }), retry ? h('button', { onclick: retry, text: '重试' }) : null);
}

function fmtCount(n) {
  if (n == null) return '';
  if (n >= 1e8) return (n / 1e8).toFixed(1) + '亿';
  if (n >= 1e4) return (n / 1e4).toFixed(1) + '万';
  return String(n);
}

function epName(ep) {
  if (!ep) return '';
  const l = ep.label || ep.title || ep.id;
  return /^\d+$/.test(String(l)) ? '第' + l + '集' : String(l);
}

// ---- 插件注册表 -------------------------------------------------------------

let registry = JSON.parse(localStorage.getItem('hg:plugins') || '[]');
let plugins = []; // { meta, api, endpoint, rec }
let curId = localStorage.getItem('hg:cur') || '';

function saveRegistry() {
  localStorage.setItem('hg:plugins', JSON.stringify(registry));
}

function matureOn() {
  return localStorage.getItem('hg:mature') === '1';
}

function visiblePlugins() {
  return plugins.filter((p) => matureOn() || !p.meta.mature);
}

function cur() {
  const vis = visiblePlugins();
  return vis.find((p) => p.meta.id === curId) || vis[0] || null;
}

function has(p, cap, method) {
  return !!(p && p.api && p.api[cap] && typeof p.api[cap][method] === 'function');
}

async function loadAll() {
  const out = [];
  for (const rec of registry) {
    try {
      const mod = await evaluateModule(rec.source);
      const inst = await instantiate(mod);
      out.push(Object.assign(inst, { rec }));
      rec.error = '';
    } catch (e) {
      rec.error = errText(e);
      console.error('加载插件失败', rec.id, e);
    }
  }
  plugins = out;
}

async function importFrom(url) {
  const text = await hostGetText(url);
  const trimmed = text.trim();
  const entries = [];
  if (trimmed.startsWith('{')) {
    let m;
    try {
      m = JSON.parse(trimmed);
    } catch (e) {
      throw new PluginError('INVALID_ARGUMENT', 'manifest.json 不是合法 JSON');
    }
    for (const p of m.plugins || []) {
      if (p && p.url) entries.push({ url: new URL(p.url, url).toString(), manifestUrl: url });
    }
    if (!entries.length) throw new PluginError('INVALID_ARGUMENT', '插件列表是空的');
  } else {
    entries.push({ url, manifestUrl: '', source: text });
  }
  const added = [];
  for (const e of entries) {
    const source = e.source != null ? e.source : await hostGetText(e.url);
    const mod = await evaluateModule(source);
    const m = mod.meta;
    const rec = {
      id: m.id,
      name: m.name || m.id,
      version: m.version || '',
      url: e.url,
      manifestUrl: e.manifestUrl,
      mature: !!m.mature,
      source,
    };
    const i = registry.findIndex((r) => r.id === rec.id);
    if (i >= 0) registry[i] = rec;
    else registry.push(rec);
    added.push(rec);
  }
  saveRegistry();
  await loadAll();
  return added;
}

// ---- 观看记录 ---------------------------------------------------------------

function getHistory() {
  try {
    return JSON.parse(localStorage.getItem('hg:hist') || '[]');
  } catch (e) {
    return [];
  }
}

function findHist(pid, id) {
  return getHistory().find((x) => x.pid === pid && x.id === id) || null;
}

function saveHist(plugin, d, pl, ep, posMs, durMs, finished) {
  const list = getHistory();
  const i = list.findIndex((x) => x.pid === plugin.meta.id && x.id === d.id);
  const old = i >= 0 ? list.splice(i, 1)[0] : null;
  const seen = new Set((old && old.seen) || []);
  if (finished) seen.add(ep.id);
  list.unshift({
    pid: plugin.meta.id,
    id: d.id,
    title: d.title,
    cover: d.cover || null,
    playlistId: pl.id,
    epId: ep.id,
    epLabel: epName(ep),
    posMs: posMs || 0,
    durMs: durMs || 0,
    seen: Array.from(seen).slice(-500),
    at: Date.now(),
  });
  localStorage.setItem('hg:hist', JSON.stringify(list.slice(0, 200)));
}

// ---- 图片 -------------------------------------------------------------------

function imgSrc(ref, plugin) {
  if (!ref || !plugin) return '';
  const obj = typeof ref === 'string' ? { url: ref } : ref;
  let url = obj.url;
  if (!url || typeof url !== 'string') return '';
  if (url.startsWith('data:')) return url;
  const base = (plugin.endpoint && plugin.endpoint.url) || '';
  try {
    url = new URL(url, base ? base + '/' : undefined).toString();
  } catch (e) {
    return '';
  }
  const p = new URLSearchParams();
  p.set('u', url);
  p.set('h', JSON.stringify(Object.assign({}, plugin.meta.defaultHeaders || {}, obj.headers || {})));
  const t = obj.transform;
  if (t && t.type === 'aes-cbc' && t.key && t.iv) {
    p.set('k', t.key);
    p.set('iv', t.iv);
    p.set('pad', t.padding || 'pkcs7');
  }
  return '/hgimg?' + p.toString();
}

function img(ref, plugin) {
  const src = imgSrc(ref, plugin);
  return src ? h('img', { src, loading: 'lazy', alt: '' }) : null;
}

// ---- 视图栈 -----------------------------------------------------------------

const TABS = ['feed', 'home', 'catalog', 'search', 'plugins'];
const DEFAULT_TAB = 'feed';
let tab = DEFAULT_TAB;
let shownView = null;
let stacks = {};

function push(view, t) {
  const name = t || tab;
  view.el.classList.add('view');
  $views.append(view.el);
  (stacks[name] = stacks[name] || []).push(view);
  if (name === tab) render();
  if (view.afterPush) view.afterPush();
}

function render() {
  const s = stacks[tab] || [];
  const top = s[s.length - 1];
  for (const el of $views.children) el.classList.toggle('active', !!top && el === top.el);
  $title.textContent = (top && top.title) || 'HG Player';
  $back.classList.toggle('show', s.length > 1);
  for (const b of document.querySelectorAll('#nav button')) b.classList.toggle('on', b.dataset.tab === tab);
  document.body.classList.toggle('immersive', !!(top && top.immersive));
  document.body.classList.toggle('nonav', !!(top && top.nonav));
  if (shownView !== top) {
    const old = shownView;
    shownView = top || null;
    if (old && old.onHide) old.onHide();
    if (top && top.onShow && !document.hidden) top.onShow();
  }
}

document.addEventListener('visibilitychange', () => {
  if (!shownView) return;
  if (document.hidden) shownView.onHide && shownView.onHide();
  else shownView.onShow && shownView.onShow();
});

function showTab(t) {
  tab = t;
  if (!stacks[t] || !stacks[t].length) {
    stacks[t] = [];
    push(buildRoot(t), t);
  }
  render();
}

function back() {
  const s = stacks[tab] || [];
  if (s.length > 1) {
    const v = s.pop();
    if (v.onHide) v.onHide();
    if (shownView === v) shownView = null;
    v.el.remove();
    if (v.dispose) v.dispose();
    render();
    return true;
  }
  if (tab !== DEFAULT_TAB && navVisible(DEFAULT_TAB)) {
    showTab(DEFAULT_TAB);
    return true;
  }
  return false;
}
window.__hgBack = back;

function resetAll() {
  shownView = null;
  for (const k of Object.keys(stacks)) for (const v of stacks[k]) {
    if (v.onHide) v.onHide();
    v.el.remove();
    if (v.dispose) v.dispose();
  }
  stacks = {};
  refreshChrome();
  if (!navVisible(tab)) tab = navVisible(DEFAULT_TAB) ? DEFAULT_TAB : 'home';
  showTab(tab);
}

function navVisible(t) {
  const p = cur();
  if (t === 'plugins') return true;
  if (!p) return t === 'home';
  if (t === 'home') return true;
  if (t === 'feed') return has(p, 'feed', 'list') || has(p, 'home', 'getSections');
  if (t === 'catalog') return has(p, 'catalog', 'list');
  if (t === 'search') return has(p, 'search', 'search');
  if (t === 'articles') return has(p, 'articles', 'list');
  return false;
}

function refreshChrome() {
  const vis = visiblePlugins();
  $source.replaceChildren(...vis.map((p) => h('option', { value: p.meta.id, text: p.meta.name || p.meta.id })));
  const c = cur();
  if (c) $source.value = c.meta.id;
  $source.style.display = vis.length > 1 ? '' : 'none';
  for (const b of document.querySelectorAll('#nav button')) b.hidden = !navVisible(b.dataset.tab);
}

function buildRoot(t) {
  const p = cur();
  if (t === 'plugins') return pluginsView();
  if (!p) {
    const el = h('div', null, stateBox(plugins.length ? '可用插件都含成人内容，需要在插件页打开开关。' : '还没有插件。'),
      h('div', { class: 'state' }, h('button', { onclick: () => showTab('plugins'), text: '去插件页' })));
    return { el, title: 'HG Player' };
  }
  if (t === 'feed') return feedView(p);
  if (t === 'home') return homeView(p);
  if (t === 'catalog') return catalogView(p);
  if (t === 'search') return searchView(p);
  if (t === 'articles') return articlesView(p);
  return { el: h('div'), title: '' };
}

// ---- 卡片与分页网格 ---------------------------------------------------------

function card(item, plugin, opts) {
  const o = opts || {};
  const hist = findHist(plugin.meta.id, item.id);
  const sub = [];
  if (o.sub) sub.push(o.sub);
  else {
    if (item.episodeCount) sub.push(item.episodeCount + '集');
    if (item.status === 'finished') sub.push('完结');
    else if (item.status === 'ongoing') sub.push('连载');
    if (item.stats && item.stats.plays) sub.push(fmtCount(item.stats.plays) + '播放');
  }
  const pic = h('div', { class: 'pic' },
    img(o.wide && item.backdrop ? item.backdrop : item.cover, plugin),
    item.badge ? h('span', { class: 'badge', text: item.badge }) : null,
    hist && !o.sub ? h('span', { class: 'corner', text: '看到' + hist.epLabel }) : null,
    o.progress ? h('div', { class: 'prog', style: 'width:' + Math.round(o.progress * 100) + '%' }) : null
  );
  return h('div', { class: 'card', onclick: () => openDetail(item, plugin) },
    pic, h('div', { class: 't', text: item.title || '' }), sub.length ? h('div', { class: 's', text: sub.join(' · ') }) : null);
}

function nearViewport(el) {
  if (!el.offsetParent) return false;
  const r = el.getBoundingClientRect();
  return r.top < window.innerHeight + 400;
}

function paged(loadPage, renderItem, container) {
  const wrap = h('div');
  const list = container || h('div', { class: 'grid' });
  const st = h('div', { class: 'state' });
  const sentinel = h('div', { class: 'sentinel' });
  wrap.append(list, st, sentinel);
  let cursor;
  let done = false;
  let busy = false;
  const seen = new Set();

  async function more() {
    if (busy || done) return;
    busy = true;
    st.replaceChildren('加载中…');
    try {
      const page = await loadPage(cursor);
      const items = (page && Array.isArray(page.items) && page.items) || [];
      for (const it of items) {
        const key = it && (it.id != null ? String(it.id) : null);
        if (!key || seen.has(key)) continue;
        seen.add(key);
        list.append(renderItem(it));
      }
      cursor = page && page.next;
      if (!cursor || !items.length) done = true;
      st.replaceChildren(done ? (seen.size ? '没有更多了' : '暂无内容') : '');
    } catch (e) {
      busy = false;
      st.replaceChildren(errBox(e, more));
      return;
    }
    busy = false;
    if (!done && nearViewport(sentinel)) more();
  }

  const io = new IntersectionObserver((es) => {
    if (es.some((e) => e.isIntersecting)) more();
  }, { rootMargin: '400px' });
  io.observe(sentinel);
  more();
  wrap.dispose = () => io.disconnect();
  return wrap;
}

function gridView(title, plugin, loadPage) {
  const g = paged(loadPage, (it) => card(it, plugin));
  return { el: h('div', null, g), title, dispose: g.dispose };
}

// ---- 首页 -------------------------------------------------------------------

let refreshContinue = () => {};

function continueRow(plugin) {
  const list = getHistory().filter((x) => x.pid === plugin.meta.id).slice(0, 15);
  if (!list.length) return null;
  const row = h('div', { class: 'row' });
  for (const x of list) {
    const progress = x.durMs > 0 ? Math.min(x.posMs / x.durMs, 1) : 0;
    row.append(card({ id: x.id, title: x.title, cover: x.cover }, plugin, { sub: '看到' + x.epLabel, progress }));
  }
  return h('div', { class: 'sec' }, h('div', { class: 'sec-h' }, h('h2', { text: '继续观看' })), row);
}

function homeView(plugin) {
  const el = h('div');
  const contSlot = h('div');
  const body = h('div');
  el.append(contSlot, body);
  refreshContinue = () => contSlot.replaceChildren(continueRow(plugin) || '');
  refreshContinue();

  async function load() {
    body.replaceChildren(stateBox('加载中…'));
    try {
      if (!has(plugin, 'home', 'getSections')) {
        if (has(plugin, 'feed', 'list')) {
          body.replaceChildren(paged((c) => callPlugin(plugin, 'feed', 'list', { cursor: c, limit: PAGE }), (it) => card(it, plugin)));
          return;
        }
        body.replaceChildren(stateBox('这个插件没有首页，去分类或搜索看看。'));
        return;
      }
      const res = await callPlugin(plugin, 'home', 'getSections', {});
      const sections = (res && res.items) || [];
      body.replaceChildren();
      for (const s of sections) {
        if (!s || !Array.isArray(s.items) || !s.items.length) continue;
        const layout = s.layout || 'row';
        let box;
        if (layout === 'grid' || layout === 'list') {
          box = h('div', { class: 'grid' }, s.items.slice(0, 12).map((it) => card(it, plugin)));
        } else {
          box = h('div', { class: 'row' + (layout === 'banner' ? ' banner' : '') },
            s.items.map((it) => card(it, plugin, { wide: layout === 'banner' })));
        }
        const canMore = s.more && has(plugin, 'home', 'listSection');
        body.append(h('div', { class: 'sec' },
          h('div', { class: 'sec-h' }, h('h2', { text: s.title || '' }),
            canMore ? h('button', {
              text: '更多 ›',
              onclick: () => push(gridView(s.title || '更多', plugin,
                (c) => callPlugin(plugin, 'home', 'listSection', { sectionId: s.id, cursor: c, limit: PAGE }))),
            }) : null),
          box));
      }
      if (has(plugin, 'articles', 'list')) {
        body.append(h('div', { class: 'sec' }, h('div', { class: 'sec-h' }, h('h2', { text: '图文专栏' }),
          h('button', { text: '进入 ›', onclick: () => push(articlesView(plugin)) }))));
      }
      if (!body.children.length) body.append(stateBox('首页没有内容'));
    } catch (e) {
      body.replaceChildren(errBox(e, load));
    }
  }
  load();
  const v = { el, title: plugin.meta.name || '首页', onShow: () => refreshContinue() };
  return v;
}

// ---- 分类 -------------------------------------------------------------------

function catalogView(plugin) {
  const el = h('div');
  const catChips = h('div', { class: 'chips' });
  const sortChips = h('div', { class: 'chips' });
  const holder = h('div');
  el.append(catChips, sortChips, holder);
  let cats = [];
  let cat = null;
  let sort = '';
  let current = null;

  function chip(label, on, onclick) {
    return h('button', { class: 'chip' + (on ? ' on' : ''), text: label, onclick });
  }

  async function sortsOf(c) {
    if (Array.isArray(c.sorts)) return c.sorts;
    if (has(plugin, 'catalog', 'getFilters')) {
      try {
        const f = await callPlugin(plugin, 'catalog', 'getFilters', { categoryId: c.id });
        return (f && f.sorts) || [];
      } catch (e) {}
    }
    return [];
  }

  async function select(c, s) {
    cat = c;
    catChips.replaceChildren(...cats.map((x) => chip(x.label, x === cat, () => select(x))));
    const sorts = await sortsOf(c);
    sort = s != null ? s : sorts.length ? sorts[0].id : '';
    sortChips.replaceChildren(...sorts.map((x) => chip(x.label, x.id === sort, () => select(c, x.id))));
    sortChips.style.display = sorts.length ? '' : 'none';
    if (current && current.dispose) current.dispose();
    current = paged((cursor) => callPlugin(plugin, 'catalog', 'list', { categoryId: c.id, sort: sort || undefined, cursor, limit: PAGE }),
      (it) => card(it, plugin));
    holder.replaceChildren(current);
  }

  async function load() {
    holder.replaceChildren(stateBox('加载中…'));
    try {
      const raw = has(plugin, 'catalog', 'getCategories') ? await callPlugin(plugin, 'catalog', 'getCategories', {}) : [{ id: 'all', label: '全部' }];
      cats = [];
      for (const c of raw || []) {
        if (!c) continue;
        if (Array.isArray(c.children) && c.children.length) {
          for (const k of c.children) cats.push({ id: k.id, label: k.label, sorts: k.sorts || c.sorts });
        } else cats.push(c);
      }
      if (!cats.length) return holder.replaceChildren(stateBox('没有分类'));
      select(cats[0]);
    } catch (e) {
      holder.replaceChildren(errBox(e, load));
    }
  }
  load();
  return { el, title: '分类', dispose: () => current && current.dispose && current.dispose() };
}

// ---- 搜索 -------------------------------------------------------------------

async function openLink(url) {
  for (const p of visiblePlugins()) {
    if (!has(p, 'media', 'matchUrl')) continue;
    try {
      const m = await callPlugin(p, 'media', 'matchUrl', { url });
      if (m && m.mediaId) {
        if (cur() !== p) {
          curId = p.meta.id;
          localStorage.setItem('hg:cur', curId);
          resetAll();
        }
        openDetail({ id: m.mediaId, title: '详情' }, p, m.episodeId);
        return true;
      }
    } catch (e) {}
  }
  return false;
}

window.__hgOpenLink = async (url) => {
  await booted;
  if (!(await openLink(url))) toast('没有插件能识别这个链接');
};

function searchView(plugin) {
  const el = h('div');
  const input = h('input', { type: 'search', placeholder: '搜索片名，或粘贴链接', enterkeyhint: 'search' });
  const form = h('form', { class: 'search-bar' }, input, h('button', { class: 'btn', type: 'submit', text: '搜索' }));
  const hot = h('div');
  const results = h('div');
  el.append(form, hot, results);
  let current = null;

  async function run(q) {
    q = q.trim();
    if (!q) return;
    input.value = q;
    input.blur();
    if (/^https?:\/\//i.test(q)) {
      if (await openLink(q)) return;
    }
    const hist = JSON.parse(localStorage.getItem('hg:sq') || '[]').filter((x) => x !== q);
    hist.unshift(q);
    localStorage.setItem('hg:sq', JSON.stringify(hist.slice(0, 12)));
    hot.style.display = 'none';
    if (current && current.dispose) current.dispose();
    current = paged((cursor) => callPlugin(plugin, 'search', 'search', { query: q, cursor, limit: PAGE }), (it) => card(it, plugin));
    results.replaceChildren(current);
  }

  form.addEventListener('submit', (e) => {
    e.preventDefault();
    run(input.value);
  });
  input.addEventListener('input', () => {
    if (!input.value) {
      hot.style.display = '';
      results.replaceChildren();
      renderHot();
    }
  });

  let trending = [];
  function renderHot() {
    const hist = JSON.parse(localStorage.getItem('hg:sq') || '[]');
    hot.replaceChildren(
      hist.length ? h('h3', { text: '搜索历史' }) : null,
      hist.length ? h('div', { class: 'chips', style: 'flex-wrap:wrap' }, hist.map((w) => h('button', { class: 'chip', text: w, onclick: () => run(w) }))) : null,
      trending.length ? h('h3', { text: '热搜' }) : null,
      trending.length ? h('div', { class: 'chips', style: 'flex-wrap:wrap' }, trending.map((w) => h('button', { class: 'chip', text: w, onclick: () => run(w) }))) : null
    );
  }
  renderHot();
  if (has(plugin, 'search', 'trending')) {
    callPlugin(plugin, 'search', 'trending', {}).then((w) => {
      trending = (Array.isArray(w) ? w : (w && w.items) || []).map((x) => (typeof x === 'string' ? x : x && (x.word || x.title))).filter(Boolean).slice(0, 20);
      renderHot();
    }).catch(() => {});
  }
  return { el, title: '搜索', dispose: () => current && current.dispose && current.dispose() };
}

// ---- 详情与播放 -------------------------------------------------------------

let playing = null;
let activeDetail = null;

function openDetail(item, plugin, autoEpisodeId) {
  const el = h('div');
  const view = { el, title: item.title || '详情' };
  push(view);

  async function load() {
    el.replaceChildren(stateBox('加载中…'));
    try {
      const d = await callPlugin(plugin, 'media', 'getDetail', { id: item.id });
      if (!d) throw new PluginError("UPSTREAM_CHANGED", "详情为空");
      if (!d.id) d.id = item.id;
      view.title = d.title || view.title;
      render();
      const r = renderDetail(el, plugin, d);
      view.refresh = r;
      view.onShow = () => r();
      activeDetail = { plugin, id: d.id, refresh: r };
      if (autoEpisodeId) {
        for (const pl of d.playlists || []) {
          const ep = (pl.episodes || []).find((x) => x.id === String(autoEpisodeId));
          if (ep) return play(plugin, d, pl, ep, 0);
        }
      }
    } catch (e) {
      el.replaceChildren(errBox(e, load));
    }
  }
  load();
}

function renderDetail(el, plugin, d) {
  const playlists = (d.playlists || []).filter((p) => p && Array.isArray(p.episodes));
  let plIndex = 0;
  const hist0 = findHist(plugin.meta.id, d.id);
  if (hist0) {
    const i = playlists.findIndex((p) => p.id === hist0.playlistId);
    if (i >= 0) plIndex = i;
  }

  const metaLine = [];
  if (d.year) metaLine.push(d.year);
  if (d.status === 'finished') metaLine.push('已完结');
  else if (d.status === 'ongoing') metaLine.push('连载中');
  if (d.episodeCount) metaLine.push(d.episodeCount + '集');
  if (d.score) metaLine.push(d.score + '分');
  const stats = [];
  if (d.stats) {
    if (d.stats.plays != null) stats.push(fmtCount(d.stats.plays) + '播放');
    if (d.stats.likes != null) stats.push(fmtCount(d.stats.likes) + '赞');
    if (d.stats.favorites != null) stats.push(fmtCount(d.stats.favorites) + '收藏');
  }

  const head = h('div', { class: 'detail-head' },
    h('div', { class: 'pic' }, img(d.cover, plugin)),
    h('div', { class: 'info' },
      h('h2', { text: d.title || '' }),
      metaLine.length ? h('div', { class: 'meta', text: metaLine.join(' · ') }) : null,
      stats.length ? h('div', { class: 'meta', text: stats.join(' · ') }) : null,
      d.author && d.author.name ? h('div', { class: 'meta', text: '作者：' + d.author.name }) : null,
      Array.isArray(d.people) && d.people.length ? h('div', { class: 'meta', text: '演员：' + d.people.map((p) => p.name).join('、') }) : null));

  const tags = Array.isArray(d.tags) && d.tags.length
    ? h('div', { class: 'chips', style: 'flex-wrap:wrap;margin-top:12px' }, d.tags.map((t) => h('span', { class: 'chip', text: t })))
    : null;
  const desc = d.description ? h('div', { class: 'desc clamp', text: d.description, onclick: (e) => e.currentTarget.classList.toggle('clamp') }) : null;

  const resumeSlot = h('div');
  const plTabs = h('div', { class: 'chips' });
  const eps = h('div', { class: 'eps' });
  el.replaceChildren(head, tags, desc, resumeSlot, plTabs, eps);

  function paint() {
    const hist = findHist(plugin.meta.id, d.id);
    const seen = new Set((hist && hist.seen) || []);
    const pl = playlists[plIndex];
    resumeSlot.replaceChildren();
    if (hist) {
      const hpl = playlists.find((p) => p.id === hist.playlistId) || pl;
      const hep = hpl && hpl.episodes.find((x) => x.id === hist.epId);
      if (hep) {
        resumeSlot.append(h('button', {
          class: 'btn resume',
          text: '继续播放 ' + epName(hep) + (hist.posMs > 5000 ? '（' + Math.floor(hist.posMs / 60000) + ':' + String(Math.floor(hist.posMs / 1000) % 60).padStart(2, '0') + '）' : ''),
          onclick: () => play(plugin, d, hpl, hep, hist.posMs),
        }));
      }
    } else if (pl && pl.episodes.length) {
      const first = pl.episodes.find((x) => !x.locked);
      if (first) resumeSlot.append(h('button', { class: 'btn resume', text: '开始播放', onclick: () => play(plugin, d, pl, first, 0) }));
    }
    plTabs.style.display = playlists.length > 1 ? '' : 'none';
    plTabs.replaceChildren(...playlists.map((p, i) => h('button', {
      class: 'chip' + (i === plIndex ? ' on' : ''),
      text: p.label || p.id,
      onclick: () => {
        plIndex = i;
        paint();
      },
    })));
    eps.replaceChildren();
    if (!pl) {
      eps.append(stateBox('没有分集'));
      return;
    }
    for (const ep of pl.episodes) {
      const isCur = hist && hist.playlistId === pl.id && hist.epId === ep.id;
      eps.append(h('button', {
        class: 'ep' + (isCur ? ' cur' : seen.has(ep.id) ? ' seen' : ''),
        text: ep.label || ep.title || ep.id,
        title: ep.title || '',
        disabled: !!ep.locked,
        onclick: () => play(plugin, d, pl, ep, isCur && hist ? hist.posMs : 0),
      }));
    }
  }
  paint();
  return paint;
}

function nextEpisode(pl, ep) {
  const list = pl.episodes || [];
  const i = list.findIndex((x) => x.id === ep.id);
  for (let j = i + 1; j < list.length; j++) if (!list[j].locked) return list[j];
  return null;
}

function play(plugin, d, pl, ep, startMs) {
  if (ep.locked) return toast(ep.lockReason || '暂不可播');
  push(seriesView(plugin, d, pl, ep, startMs || 0));
}

// ---- 竖屏连刷（TikTok 式） --------------------------------------------------

let nativeReturn = null;
window.__hgPlayerClosed = (ended, pos, dur) => {
  if (nativeReturn) nativeReturn(ended, pos, dur);
};

function mediaUrl(stream) {
  return '/hgmedia?u=' + encodeURIComponent(stream.url) + '&h=' + encodeURIComponent(JSON.stringify(stream.headers || {}));
}

function pickStreams(plugin, info) {
  const all = ((info && info.streams) || [])
    .filter((s) => s && s.url && (!s.kind || s.kind === 'media'))
    .map((s) => ({
      url: s.url,
      label: s.label || '',
      codec: s.codec || '',
      format: s.format || (/\.m3u8(\?|$)/i.test(s.url) ? 'hls' : 'progressive'),
      headers: Object.assign({}, plugin.meta.defaultHeaders || {}, s.headers || {}),
    }));
  // WebView 的 MSE 对 HEVC 支持不稳定，预览片段排最后。
  const score = (s) => (s.codec === 'hevc' || /hevc|h\.?265/i.test(s.label) ? 2 : 0) + (/预览|preview|trailer/i.test(s.label) ? 4 : 0);
  return all.sort((a, b) => score(a) - score(b));
}

function createSurface(onFatal) {
  const video = h('video', { playsinline: true, 'webkit-playsinline': true, preload: 'auto' });
  let hls = null;
  let mediaRecovered = false;
  return {
    video,
    load(stream, startSec, autoplay) {
      this.stop();
      mediaRecovered = false;
      const src = mediaUrl(stream);
      if (stream.format === 'hls' && window.Hls && window.Hls.isSupported()) {
        hls = new window.Hls({ startPosition: startSec > 0 ? startSec : -1, maxBufferLength: 30, backBufferLength: 30 });
        hls.on(window.Hls.Events.ERROR, (_, data) => {
          if (!data.fatal) return;
          if (data.type === window.Hls.ErrorTypes.MEDIA_ERROR && !mediaRecovered) {
            mediaRecovered = true;
            hls.recoverMediaError();
            return;
          }
          onFatal(data.details || data.type);
        });
        hls.loadSource(src);
        hls.attachMedia(video);
      } else {
        video.src = src;
        if (startSec > 0) video.addEventListener('loadedmetadata', () => (video.currentTime = startSec), { once: true });
      }
      if (autoplay) video.play().catch(() => {});
    },
    stop() {
      if (hls) {
        hls.destroy();
        hls = null;
      }
      video.pause();
      video.removeAttribute('src');
      try {
        video.load();
      } catch (e) {}
    },
    loaded() {
      return !!hls || !!video.getAttribute('src');
    },
  };
}

async function ensureSlide(s) {
  if (!s.detail) {
    const d = await callPlugin(s.plugin, 'media', 'getDetail', { id: s.item.id });
    if (!d) throw new PluginError('UPSTREAM_CHANGED', '详情为空');
    if (!d.id) d.id = s.item.id;
    s.detail = d;
  }
  if (!s.pl) {
    const pls = (s.detail.playlists || []).filter((p) => p && Array.isArray(p.episodes) && p.episodes.length);
    if (!pls.length) throw new PluginError('NOT_FOUND', '没有分集');
    const hist = findHist(s.plugin.meta.id, s.detail.id);
    s.pl = (hist && pls.find((p) => p.id === hist.playlistId)) || pls[0];
  }
  if (!s.ep) {
    const hist = findHist(s.plugin.meta.id, s.detail.id);
    const byId = (id) => id != null && s.pl.episodes.find((e) => e.id === String(id) && !e.locked);
    s.ep = (hist && byId(hist.epId)) || byId(s.item.entryEpisodeId) || s.pl.episodes.find((e) => !e.locked);
    if (s.ep && hist && s.ep.id === hist.epId && s.startMs == null) s.startMs = hist.posMs;
  }
  if (!s.ep) throw new PluginError('CONTENT_LOCKED', '没有可播的分集');
}

async function resolveSlide(s, reason) {
  const key = s.pl.id + '/' + s.ep.id;
  s.cache = s.cache || {};
  const c = s.cache[key];
  const fresh = c && (c.info.expiresAt ? c.info.expiresAt > Date.now() + 60000 : Date.now() - c.at < 600000);
  if (fresh && reason !== 'refresh') return c.info;
  const info = await callPlugin(s.plugin, 'media', 'resolvePlayback', {
    mediaId: s.detail.id,
    episodeId: s.ep.id,
    playlistId: s.pl.id,
    reason,
    codecs: ['h264'],
  });
  s.cache[key] = { info, at: Date.now() };
  return info;
}

function fmtTime(sec) {
  if (!isFinite(sec) || sec < 0) sec = 0;
  const m = Math.floor(sec / 60);
  return m + ':' + String(Math.floor(sec % 60)).padStart(2, '0');
}

function sideBtn(icon, label, onclick) {
  return h('button', { onclick: (e) => { e.stopPropagation(); onclick(e); } }, h('span', { class: 'ic', text: icon }), h('span', { class: 'lb', text: label }));
}

const RATES = [1, 1.25, 1.5, 2, 0.75];

function pagerView(opts) {
  const plugin = opts.plugin;
  const series = opts.mode === 'series';
  const box = h('div', { class: 'pager' });
  const root = h('div', null, box);
  root.classList.add('immersive');
  const view = { el: root, title: opts.title || '', immersive: true, nonav: !!opts.nonav };
  const slides = [];
  const seenIds = new Set();
  let active = -1;
  let token = 0;
  let cursor;
  let done = !opts.loadMore;
  let loading = false;
  let visible = false;
  let nativeActive = false;
  let rate = 1;
  let lastSave = 0;
  let sheet = null;

  const surface = createSurface((why) => {
    const s = slides[active];
    if (!s) return;
    if (s.si + 1 < s.streams.length) {
      s.si++;
      toast('换一条线路重试');
      startStream(s, surface.video.currentTime || 0);
    } else if (!s.refreshed) {
      s.refreshed = true;
      playSlide(s, token, 'refresh').catch((e) => showMsg(s, errText(e)));
    } else showMsg(s, '播放失败：' + why);
  });
  const video = surface.video;

  function showMsg(s, text) {
    s.msg.textContent = text || '';
    s.msg.style.display = text ? '' : 'none';
  }

  function startStream(s, startSec) {
    video.playbackRate = rate;
    surface.load(s.streams[s.si], startSec, visible && !nativeActive);
    video.playbackRate = rate;
  }

  function makeSlide(data) {
    const s = Object.assign({ plugin }, data);
    const bg = img(s.item.cover, plugin);
    if (bg) bg.className = 'bg';
    const poster = img(s.item.cover, plugin);
    if (poster) poster.className = 'poster';
    s.vslot = h('div', { class: 'vslot' });
    s.msg = h('div', { class: 'vmsg', style: 'display:none' });
    s.playIc = h('div', { class: 'vplay', text: '▶' });
    s.epEl = h('div', { class: 've' });
    s.seek = h('input', { type: 'range', min: 0, max: 1000, value: 0, class: 'seek' });
    s.time = h('div', { class: 'vtime' });
    s.rateBtn = sideBtn('⏩', '1.0x', () => {
      rate = RATES[(RATES.indexOf(rate) + 1) % RATES.length];
      video.playbackRate = rate;
      for (const x of slides) x.rateBtn.querySelector('.lb').textContent = rate.toFixed(rate % 1 ? 2 : 1).replace(/0$/, '') + 'x';
    });
    const title = h('div', { class: 'vt', text: s.item.title || '', onclick: (e) => {
      e.stopPropagation();
      if (!series) openDetail(s.detail || s.item, plugin);
    } });
    const desc = s.item.description ? h('div', { class: 'vd', text: s.item.description, onclick: (e) => {
      e.stopPropagation();
      e.currentTarget.classList.toggle('open');
    } }) : null;
    const side = h('div', { class: 'side' },
      sideBtn('☰', '选集', () => openEpisodes(s)),
      series ? null : sideBtn('ⓘ', '详情', () => openDetail(s.detail || s.item, plugin)),
      sideBtn('⤢', '横屏', () => goNative(s)),
      s.rateBtn);
    s.el = h('div', { class: 'slide' }, bg, poster, s.vslot, s.playIc, s.msg,
      h('div', { class: 'ov' }, title, s.epEl, desc), side, s.time, s.seek,
      series ? h('button', { class: 'vback', text: '‹', onclick: (e) => { e.stopPropagation(); back(); } }) : null);
    s.el.addEventListener('click', (e) => {
      if (e.target.closest('button,input,.ov')) return;
      if (slides[active] !== s || !surface.loaded()) return;
      if (video.paused) video.play().catch(() => {});
      else video.pause();
    });
    s.seek.addEventListener('input', () => {
      s.dragging = true;
      if (video.duration) s.time.textContent = fmtTime((s.seek.value / 1000) * video.duration) + ' / ' + fmtTime(video.duration);
      s.time.classList.add('show');
    });
    s.seek.addEventListener('change', () => {
      s.dragging = false;
      s.time.classList.remove('show');
      if (slides[active] === s && video.duration) video.currentTime = (s.seek.value / 1000) * video.duration;
    });
    s.update = () => {
      const n = s.pl ? s.pl.episodes.length : s.item.episodeCount;
      s.epEl.textContent = s.ep ? epName(s.ep) + (n ? ' / 共' + n + '集' : '') : n ? '共' + n + '集' : '';
    };
    s.update();
    return s;
  }

  function append(items) {
    for (const d of items) {
      const id = d.item && d.item.id != null ? String(d.item.id) + (series ? '/' + d.ep.id : '') : null;
      if (!id || seenIds.has(id)) continue;
      seenIds.add(id);
      const s = makeSlide(d);
      slides.push(s);
      box.append(s.el);
      io.observe(s.el);
    }
  }

  async function more() {
    if (loading || done) return;
    loading = true;
    try {
      const page = await opts.loadMore(cursor);
      const items = (page && page.items) || [];
      append(items.map((it) => ({ item: it })));
      cursor = page && page.next;
      if (!cursor || !items.length) done = true;
      if (!slides.length) box.replaceChildren(h('div', { class: 'state', style: 'padding-top:40vh', text: '暂无内容' }));
    } catch (e) {
      if (!slides.length) {
        box.replaceChildren(errBox(e, () => {
          box.replaceChildren();
          more();
        }));
        box.firstChild.style.paddingTop = '40vh';
      } else toast(errText(e));
    }
    loading = false;
  }

  async function playSlide(s, my, reason) {
    const info = await resolveSlide(s, reason);
    if (my !== token) return;
    s.streams = pickStreams(plugin, info);
    s.si = 0;
    if (!s.streams.length) throw new PluginError('CONTENT_LOCKED', '没有可播放的流');
    let startMs = s.startMs || 0;
    s.startMs = null;
    if (!startMs && info.resumeSec) startMs = info.resumeSec * 1000;
    saveHist(plugin, s.detail, s.pl, s.ep, startMs, 0, false);
    showMsg(s, '');
    startStream(s, startMs / 1000);
  }

  async function activate(i) {
    if (i === active || i < 0) return;
    const prev = slides[active];
    if (prev) prev.el.classList.remove('playing', 'started', 'paused');
    active = i;
    const s = slides[i];
    const my = ++token;
    surface.stop();
    s.vslot.append(video);
    s.el.classList.add('playing');
    s.seek.value = 0;
    showMsg(s, '加载中…');
    s.refreshed = false;
    try {
      await ensureSlide(s);
      if (my !== token) return;
      s.update();
      await playSlide(s, my, 'play');
    } catch (e) {
      if (my === token) showMsg(s, errText(e));
    }
    if (my !== token) return;
    if (!done && i >= slides.length - 3) more();
    const n = slides[i + 1];
    if (n) ensureSlide(n).then(() => { n.update(); return resolveSlide(n, 'preload'); }).catch(() => {});
  }

  function playEpisode(s, ep, startMs) {
    s.ep = ep;
    s.startMs = startMs || 0;
    s.update();
    s.el.classList.remove('started', 'paused');
    const my = ++token;
    surface.stop();
    showMsg(s, '加载中…');
    s.refreshed = false;
    playSlide(s, my, 'play').catch((e) => my === token && showMsg(s, errText(e)));
  }

  function scrollToIndex(i) {
    box.scrollTo({ top: i * box.clientHeight, behavior: 'smooth' });
  }

  function onEnded() {
    const s = slides[active];
    if (!s) return;
    saveHist(plugin, s.detail, s.pl, s.ep, 0, (video.duration || 0) * 1000, true);
    if (series) {
      if (active + 1 < slides.length) scrollToIndex(active + 1);
      else toast('已经是最后一集');
      return;
    }
    const next = nextEpisode(s.pl, s.ep);
    if (next) playEpisode(s, next, 0);
    else if (active + 1 < slides.length) scrollToIndex(active + 1);
  }

  function openEpisodes(s) {
    if (!s.pl) return toast('加载中…');
    closeSheet();
    const grid = h('div', { class: 'eps' });
    for (const ep of s.pl.episodes) {
      grid.append(h('button', {
        class: 'ep' + (ep.id === (s.ep && s.ep.id) ? ' cur' : ''),
        text: ep.label || ep.title || ep.id,
        disabled: !!ep.locked,
        onclick: () => {
          closeSheet();
          if (series) {
            const i = slides.findIndex((x) => x.ep.id === ep.id);
            if (i >= 0) {
              box.scrollTop = i * box.clientHeight;
              activate(i);
            }
          } else playEpisode(s, ep, 0);
        },
      }));
    }
    sheet = h('div', { class: 'sheet-mask', onclick: (e) => e.target === sheet && closeSheet() },
      h('div', { class: 'sheet' }, h('div', { class: 'sheet-h' }, h('b', { text: s.detail ? s.detail.title : '' }), h('span', { text: '共' + s.pl.episodes.length + '集' })), grid));
    document.body.append(sheet);
  }

  function closeSheet() {
    if (sheet) sheet.remove();
    sheet = null;
  }

  function goNative(s) {
    if (!s.streams || !s.streams.length || slides[active] !== s) return toast('还没加载好');
    nativeActive = true;
    const pos = Math.floor((video.currentTime || 0) * 1000);
    video.pause();
    nativeReturn = (ended, posMs) => {
      nativeActive = false;
      nativeReturn = null;
      if (ended) onEnded();
      else {
        if (posMs > 0) video.currentTime = posMs / 1000;
        if (visible) video.play().catch(() => {});
      }
    };
    window.HGNative.play(JSON.stringify({
      title: (s.detail ? s.detail.title : s.item.title || '') + ' · ' + epName(s.ep),
      streams: s.streams.slice(s.si).concat(s.streams.slice(0, s.si)),
      startMs: pos,
    }));
  }

  video.addEventListener('timeupdate', () => {
    const s = slides[active];
    if (!s || !video.duration) return;
    if (!s.dragging) s.seek.value = Math.round((video.currentTime / video.duration) * 1000);
    const now = Date.now();
    if (now - lastSave > 5000 && s.detail) {
      lastSave = now;
      saveHist(plugin, s.detail, s.pl, s.ep, video.currentTime * 1000, video.duration * 1000, false);
    }
  });
  video.addEventListener('playing', () => {
    const s = slides[active];
    if (s) {
      showMsg(s, '');
      s.el.classList.remove('paused');
      s.el.classList.add('started');
    }
  });
  video.addEventListener('pause', () => {
    const s = slides[active];
    if (s && !video.ended && !nativeActive && visible) s.el.classList.add('paused');
  });
  video.addEventListener('waiting', () => {
    const s = slides[active];
    if (s) showMsg(s, '缓冲中…');
  });
  video.addEventListener('ended', onEnded);

  const io = new IntersectionObserver((es) => {
    for (const e of es) {
      if (e.isIntersecting && e.intersectionRatio >= 0.6) activate(slides.findIndex((x) => x.el === e.target));
    }
  }, { root: box, threshold: [0.6] });

  view.onShow = () => {
    visible = true;
    if (!nativeActive && surface.loaded() && active >= 0) video.play().catch(() => {});
  };
  view.onHide = () => {
    visible = false;
    closeSheet();
    video.pause();
  };
  view.dispose = () => {
    io.disconnect();
    closeSheet();
    surface.stop();
    if (nativeActive) nativeReturn = null;
  };

  if (opts.initial) {
    append(opts.initial);
    const start = Math.max(0, opts.startIndex || 0);
    view.afterPush = () => {
      box.scrollTop = start * box.clientHeight;
      requestAnimationFrame(() => {
        if (active !== start) box.scrollTop = start * box.clientHeight;
      });
    };
  } else more();
  return view;
}

function feedView(plugin) {
  let loadMore;
  if (has(plugin, 'feed', 'list')) {
    loadMore = (cursor) => callPlugin(plugin, 'feed', 'list', { cursor, limit: 10 });
  } else {
    loadMore = async (cursor) => {
      if (cursor) return { items: [], next: null };
      const r = await callPlugin(plugin, 'home', 'getSections', {});
      const items = [];
      for (const sec of (r && r.items) || []) items.push(...(sec.items || []));
      return { items, next: null };
    };
  }
  return pagerView({ plugin, mode: 'feed', title: '推荐', loadMore });
}

function seriesView(plugin, d, pl, ep, startMs) {
  const eps = pl.episodes.filter((e) => !e.locked);
  const initial = eps.map((e) => ({ item: d, detail: d, pl, ep: e, startMs: e.id === ep.id ? startMs : 0 }));
  return pagerView({
    plugin,
    mode: 'series',
    title: d.title || '',
    initial,
    startIndex: eps.findIndex((e) => e.id === ep.id),
    nonav: true,
  });
}

// ---- 图文 -------------------------------------------------------------------

const SAFE_TAGS = new Set(['P', 'DIV', 'BR', 'IMG', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'UL', 'OL', 'LI', 'BLOCKQUOTE',
  'SPAN', 'STRONG', 'EM', 'B', 'I', 'U', 'A', 'FIGURE', 'FIGCAPTION', 'TABLE', 'THEAD', 'TBODY', 'TR', 'TD', 'TH',
  'PRE', 'CODE', 'HR', 'SECTION', 'ARTICLE']);
const DROP_TAGS = new Set(['SCRIPT', 'STYLE', 'IFRAME', 'OBJECT', 'EMBED', 'FORM', 'INPUT', 'BUTTON', 'TEXTAREA',
  'SELECT', 'LINK', 'META', 'SVG', 'MATH', 'VIDEO', 'AUDIO', 'NOSCRIPT', 'TEMPLATE']);

function sanitize(html, plugin, coverRef) {
  const doc = new DOMParser().parseFromString(String(html), 'text/html');
  // 正文里的图床图片和封面同源时，沿用封面的解密方式。
  let coverHost = '';
  let coverTransform = null;
  if (coverRef && typeof coverRef === 'object' && coverRef.transform) {
    try {
      coverHost = new URL(coverRef.url).hostname;
      coverTransform = coverRef.transform;
    } catch (e) {}
  }
  const base = (plugin.endpoint && plugin.endpoint.url) || 'https://invalid.local';
  const all = Array.from(doc.body.querySelectorAll('*')).reverse();
  for (const el of all) {
    if (DROP_TAGS.has(el.tagName)) {
      el.remove();
      continue;
    }
    if (!SAFE_TAGS.has(el.tagName)) {
      el.replaceWith(...el.childNodes);
      continue;
    }
    const src = el.tagName === 'IMG' ? el.getAttribute('data-src') || el.getAttribute('data-original') || el.getAttribute('src') : null;
    const href = el.tagName === 'A' ? el.getAttribute('href') : null;
    for (const a of Array.from(el.attributes)) el.removeAttribute(a.name);
    if (el.tagName === 'IMG') {
      let abs = '';
      try {
        abs = new URL(src || '', base + '/').toString();
      } catch (e) {}
      if (!/^https?:/.test(abs)) {
        el.remove();
        continue;
      }
      let ref = abs;
      try {
        if (coverTransform && new URL(abs).hostname === coverHost) ref = { url: abs, transform: coverTransform };
      } catch (e) {}
      el.setAttribute('src', imgSrc(ref, plugin));
      el.setAttribute('loading', 'lazy');
    }
    if (el.tagName === 'A' && href) {
      try {
        const u = new URL(href, base + '/');
        if (/^https?:$/.test(u.protocol)) el.setAttribute('data-href', u.toString());
      } catch (e) {}
    }
  }
  const frag = document.createDocumentFragment();
  frag.append(...doc.body.childNodes);
  return frag;
}

function articlesView(plugin) {
  const list = h('div');
  const g = paged((cursor) => callPlugin(plugin, 'articles', 'list', { cursor, limit: PAGE }), (a) =>
    h('div', { class: 'article', onclick: () => openArticle(a, plugin) },
      img(a.cover, plugin) || h('img', { alt: '' }),
      h('div', { style: 'min-width:0' }, h('div', { class: 't', text: a.title || '' }), a.summary ? h('div', { class: 's', text: a.summary }) : null)),
    list);
  return { el: h('div', null, g), title: '图文', dispose: g.dispose };
}

function openArticle(a, plugin) {
  const el = h('div');
  const view = { el, title: a.title || '图文' };
  push(view);
  async function load() {
    el.replaceChildren(stateBox('加载中…'));
    try {
      const d = await callPlugin(plugin, 'articles', 'getDetail', { id: a.id });
      const body = h('div', { class: 'prose' });
      if (d.contentHtml) body.append(sanitize(d.contentHtml, plugin, d.cover || a.cover));
      else if (d.contentText) body.append(h('div', { style: 'white-space:pre-wrap', text: d.contentText }));
      body.addEventListener('click', (e) => {
        const link = e.target.closest('a[data-href]');
        if (link) window.HGNative.openExternal(link.getAttribute('data-href'));
      });
      el.replaceChildren(h('h2', { text: d.title || a.title || '' }),
        d.publishedAt ? h('div', { class: 'meta', text: new Date(d.publishedAt).toLocaleDateString() }) : null,
        body);
    } catch (e) {
      el.replaceChildren(errBox(e, load));
    }
  }
  load();
}

// ---- 插件页 -----------------------------------------------------------------

function pluginsView() {
  const el = h('div');
  const view = { el, title: '插件' };

  function paint() {
    const sw = h('div', { class: 'switch' + (matureOn() ? ' on' : '') });
    const setting = h('div', { class: 'setting', onclick: () => {
      localStorage.setItem('hg:mature', matureOn() ? '0' : '1');
      resetAll();
      showTab('plugins');
    } }, h('div', null, '显示成人内容', h('small', { text: '关闭时隐藏标记为 mature 的插件' })), sw);

    const input = h('input', { type: 'url', placeholder: 'manifest.json 或插件 .js 地址', style: 'flex:1' });
    const importForm = h('form', { class: 'search-bar' }, input, h('button', { class: 'btn', type: 'submit', text: '导入' }));
    importForm.addEventListener('submit', async (e) => {
      e.preventDefault();
      const url = input.value.trim();
      if (!/^https?:\/\//i.test(url)) return toast('请输入 http(s) 地址');
      await doImport([url]);
    });

    const items = registry.map((rec) => {
      const loaded = plugins.find((p) => p.meta.id === rec.id);
      return h('div', { class: 'plugin' },
        h('div', { class: 't' }, rec.name, rec.version ? h('span', { class: 'tag', text: 'v' + rec.version }) : null,
          rec.mature ? h('span', { class: 'tag mature', text: '成人' }) : null,
          rec.error ? h('span', { class: 'tag', text: '加载失败' }) : h('span', { class: 'tag', text: '已就绪' })),
        h('div', { class: 's', text: (rec.error ? rec.error + '\n' : '') + (rec.manifestUrl || rec.url) +
          (loaded && loaded.endpoint ? '\n线路：' + (loaded.endpoint.label || loaded.endpoint.url) : '') }),
        h('div', { class: 'acts' },
          h('button', { class: 'btn ghost', text: '更新', onclick: () => doImport([rec.manifestUrl || rec.url]) }),
          h('button', { class: 'btn danger', text: '删除', onclick: async () => {
            if (!confirm('删除插件「' + rec.name + '」？')) return;
            registry = registry.filter((r) => r.id !== rec.id);
            localStorage.removeItem('hgep:' + rec.id);
            saveRegistry();
            await loadAll();
            resetAll();
            showTab('plugins');
          } })));
    });

    el.replaceChildren(setting,
      h('h3', { text: '导入与订阅' }), importForm,
      registry.length ? null : h('button', { class: 'btn ghost', text: '导入默认源（黄果短剧）', onclick: () => doImport(DEFAULT_SOURCES) }),
      h('h3', { text: '已安装' }),
      items.length ? items : stateBox('还没有插件'),
      h('div', { class: 'state', text: 'HG Player · HPP 1.0 宿主 ' + ((window.HGNative && window.HGNative.version && window.HGNative.version()) || '') }));
  }

  view.refresh = paint;
  paint();
  return view;
}

async function doImport(urls) {
  toast('导入中…');
  let lastErr = null;
  for (const url of urls) {
    try {
      const added = await importFrom(url);
      toast('已导入 ' + added.map((r) => r.name).join('、'));
      if (added.some((r) => r.mature) && !matureOn()) {
        if (confirm('导入的插件含成人内容，默认隐藏。现在打开「显示成人内容」吗？')) localStorage.setItem('hg:mature', '1');
      }
      const first = added[0];
      if (first && (matureOn() || !first.mature)) {
        curId = first.id;
        localStorage.setItem('hg:cur', curId);
      }
      resetAll();
      return true;
    } catch (e) {
      lastErr = e;
    }
  }
  toast('导入失败：' + errText(lastErr));
  return false;
}

// ---- 启动 -------------------------------------------------------------------

$back.addEventListener('click', back);
for (const b of document.querySelectorAll('#nav button')) b.addEventListener('click', () => {
  if (b.dataset.tab === tab) {
    // 再点一次当前标签：回到该标签根页面
    const s = stacks[tab] || [];
    while (s.length > 1) back();
    const top = s[0];
    if (top) top.el.scrollTo({ top: 0, behavior: 'smooth' });
    return;
  }
  showTab(b.dataset.tab);
});
$source.addEventListener('change', () => {
  curId = $source.value;
  localStorage.setItem('hg:cur', curId);
  resetAll();
});

let bootResolve;
const booted = new Promise((r) => (bootResolve = r));

(async function boot() {
  await loadAll();
  refreshChrome();
  showTab(navVisible(DEFAULT_TAB) ? DEFAULT_TAB : 'home');
  bootResolve();
  if (!registry.length && !localStorage.getItem('hg:init')) {
    localStorage.setItem('hg:init', '1');
    await doImport(DEFAULT_SOURCES);
  }
})();
