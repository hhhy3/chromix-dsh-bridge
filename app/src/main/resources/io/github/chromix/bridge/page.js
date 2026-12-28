/* Generated from dsh-go-browse-use 1.15.0 extension page functions.
 * The extension is MIT-licensed (Copyright (c) 2026 dsh-go-browse-use contributors).
 * Kept in an isolated world by Chromix; only the bridge command executor calls this API.
 */
(() => {
  'use strict';
function fMark(a) {
  const ON = a.on !== false;
  const PREFIX = a.prefix || '\u25c6 ';
  const html = document.documentElement;
  const st = html.dataset;
  const findIcon = () => document.querySelector('link[rel~="icon"], link[rel="shortcut icon"]');

  if (ON) {
    if (st.bbTitle0 === undefined) st.bbTitle0 = document.title || '';
    if (!String(document.title || '').startsWith(PREFIX)) document.title = PREFIX + (st.bbTitle0 || document.title || '');
    if (st.bbIcon0 === undefined) {
      const l = findIcon();
      st.bbIcon0 = l ? l.href : '';
      if (l) window.__bbIconEl = l;
      else {
        const n = document.createElement('link');
        n.rel = 'icon';
        n.href = a.icon;
        n.setAttribute('data-bb-mark', '1');
        (document.head || html).appendChild(n);
        window.__bbIconEl = n;
      }
    }
    /* 图标：帧序列（Chromium）就逐帧换 href；单张（Firefox 动画 GIF）直接设。
     * Chromium 不渲染动画 GIF，只画第一帧 —— 这是 Chromium 的老 bug，
     * 所以那边必须靠 JS 逐帧换。 */
    const frames = Array.isArray(a.frames) && a.frames.length > 1 ? a.frames : null;
    const el = window.__bbIconEl || findIcon();
    if (el) el.href = frames ? frames[0] : a.icon;
    if (window.__bbIconTimer) { try { clearInterval(window.__bbIconTimer); } catch (_) {} window.__bbIconTimer = null; }
    if (frames) {
      const ms = Number(a.frameMs) || 90;
      let i = 0;
      window.__bbIconTimer = setInterval(() => {
        i = (i + 1) % frames.length;
        const e2 = window.__bbIconEl || findIcon();
        if (e2) e2.href = frames[i];
      }, ms);
      st.bbIconAnim = '1';
    } else {
      delete st.bbIconAnim;
    }
    if (!st.bbWatch) {
      st.bbWatch = '1';
      /* SPA 会不停改标题，用一个观察器把前缀挂回去（只观察 title 节点，代价很低） */
      const target = document.querySelector('title') || document.head;
      const mo = new MutationObserver(() => {
        if (html.dataset.bbMarkOn === '0') return;
        const cur = document.title || '';
        if (cur && !cur.startsWith(PREFIX)) {
          html.dataset.bbTitle0 = cur;
          document.title = PREFIX + cur;
        }
      });
      try { mo.observe(target, { childList: true, subtree: true, characterData: true }); } catch (_) {}
      window.__bbMarkObs = mo;
    }
    st.bbMarkOn = '1';
    return { marked: true, title: document.title };
  }

  st.bbMarkOn = '0';
  if (window.__bbMarkObs) { try { window.__bbMarkObs.disconnect(); } catch (_) {} window.__bbMarkObs = null; }
  if (window.__bbIconTimer) { try { clearInterval(window.__bbIconTimer); } catch (_) {} window.__bbIconTimer = null; }
  delete st.bbIconAnim;
  /* 撤掉光效条 */
  const bar = document.querySelector('[data-bb-bar]');
  if (bar) { try { bar.remove(); } catch (_) {} }
  /* 撤掉呼吸光环 */
  const ring = document.querySelector('[data-bb-ring]');
  if (ring) { try { ring.remove(); } catch (_) {} }
  if (st.bbTitle0 !== undefined) {
    document.title = st.bbTitle0;
    delete st.bbTitle0;
  }
  /* 先摘掉自己塞的那个，再还页面原本的 icon */
  const mine = document.querySelector('link[data-bb-mark]');
  if (mine) { try { mine.remove(); } catch (_) {} }
  if (st.bbIcon0 !== undefined) {
    const l = findIcon();
    if (l && st.bbIcon0) l.href = st.bbIcon0;
    else if (l && !st.bbIcon0) { try { l.remove(); } catch (_) {} }
    delete st.bbIcon0;
  }
  delete st.bbWatch;
  return { marked: false, title: document.title };
}

/* ---------- 标记块外面那圈呼吸光环 ----------
 *
 * 想法：浏览器真正的标签栏是 chrome:// 内部界面，扩展改不了它的样式，
 * 所以「围着标签栏那一小块发光」只能在页面里画。我们把打标记的那个 ◆
 * 做成页面左上角的一个小徽标（跟标签上那个 ◆ 一一对应），
 * 外面套两圈反向旋转的虚线光环 —— 一圈快一圈慢 —— 再叠一层整体呼吸。
 *
 * 全部是 CSS 动画（transform / opacity），不吃 JS 主线程；
 * pointer-events:none，不挡任何内容；刷新页面自动复原。
 */
function fRing(a) {
  const ON = a.on !== false;
  const html = document.documentElement;
  const old = document.querySelector('[data-bb-ring]');

  if (!ON) {
    if (old) { try { old.remove(); } catch (_) {} }
    const st = document.querySelector('[data-bb-ring-style]');
    if (st) { try { st.remove(); } catch (_) {} }
    delete html.dataset.bbRingOn;
    return { ring: false };
  }

  if (!old) {
    /* 样式一次注入即可 */
    if (!document.querySelector('[data-bb-ring-style]')) {
      const style = document.createElement('style');
      style.setAttribute('data-bb-ring-style', '1');
      style.textContent = [
        '@keyframes bb-spin-cw{from{transform:rotate(0)}to{transform:rotate(360deg)}}',
        '@keyframes bb-spin-ccw{from{transform:rotate(0)}to{transform:rotate(-360deg)}}',
        '@keyframes bb-breathe{0%,100%{opacity:.55}50%{opacity:1}}',
        '@keyframes bb-core{0%,100%{transform:scale(1)}50%{transform:scale(1.12)}}',
        '[data-bb-ring]{position:fixed;left:10px;top:10px;width:46px;height:46px;z-index:2147483646;pointer-events:none}',
        '[data-bb-ring] .bb-core{position:absolute;left:50%;top:50%;width:18px;height:18px;margin:-9px 0 0 -9px;border-radius:50%;background:#4D6BFE;color:#fff;font-size:12px;line-height:18px;text-align:center;animation:bb-core 1.8s ease-in-out infinite}',
        '[data-bb-ring] .bb-orbit{position:absolute;left:50%;top:50%;margin:-23px 0 0 -23px;width:46px;height:46px;border-radius:50%;border:2px dashed rgba(77,107,254,.9)}',
        '[data-bb-ring] .bb-orbit.fast{border-color:rgba(77,107,254,.95);animation:bb-spin-cw 1.6s linear infinite}',
        '[data-bb-ring] .bb-orbit.slow{border-color:rgba(77,107,254,.45);border-style:dotted;animation:bb-spin-ccw 4.2s linear infinite}',
        '[data-bb-ring].breathe{animation:bb-breathe 2.4s ease-in-out infinite}',
        '@media (prefers-reduced-motion:reduce){[data-bb-ring] *{animation:none!important}}',
      ].join('');
      (document.head || html).appendChild(style);
    }

    /* 徽标本体：内圈是 ◆（跟标签上的标记同一个符号），外面两圈虚线光环 */
    const wrap = document.createElement('div');
    wrap.setAttribute('data-bb-ring', '1');
    wrap.className = 'breathe';

    const fast = document.createElement('div');
    fast.className = 'bb-orbit fast';
    const slow = document.createElement('div');
    slow.className = 'bb-orbit slow';
    const core = document.createElement('div');
    core.className = 'bb-core';
    core.textContent = '\u25c6';

    wrap.appendChild(fast);
    wrap.appendChild(slow);
    wrap.appendChild(core);
    (document.body || html).appendChild(wrap);
  } else {
    old.classList.add('breathe');
  }
  html.dataset.bbRingOn = '1';
  return { ring: true };
}

/* ---------- AI 正在用的那个标签：顶边一条流动光效 ----------
 *
 * 画在页面视口的最上沿一条 3px 的窄条里：一段亮蓝沿着一排短划往前跑，
 * 像标签栏下沿在发光。桌面端它紧贴标签栏，手机端贴在内容区顶部。
 * 纯 CSS 动画（transform 偏移），不占 JS 主线程；只改 DOM，刷新即复原。
 * 「亮蓝」用的是 DeepSeek 主题色 #4D6BFE。
 */
function fBar(a) {
  const html = document.documentElement;
  const ON = a.on !== false;
  const old = document.querySelector('[data-bb-bar]');

  if (!ON) {
    if (old) { try { old.remove(); } catch (_) {} }
    delete html.dataset.bbBarOn;
    return { bar: false };
  }

  if (old) {
    old.remove();
  } else {
    const wrap = document.createElement('div');
    wrap.setAttribute('data-bb-bar', '1');
    /* 贴顶、左右通栏、高 3px；pointer-events:none 保证完全不挡内容 */
    wrap.style.cssText = [
      'position:fixed', 'top:0', 'left:0', 'right:0', 'height:3px',
      'z-index:2147483646', 'pointer-events:none', 'overflow:hidden',
      'background:repeating-linear-gradient(90deg,rgba(77,107,254,.16) 0 10px,rgba(77,107,254,0) 10px 22px)',
    ].join(';');

    /* 跑动的亮段：比容器宽，靠 transform 平移形成流动 */
    const run = document.createElement('div');
    run.style.cssText = [
      'position:absolute', 'top:0', 'left:0', 'height:3px', 'width:38%',
      'background:linear-gradient(90deg,rgba(77,107,254,0),#4D6BFE 55%,rgba(77,107,254,0))',
      'animation:bb-flow 1.15s linear infinite',
    ].join(';');

    const style = document.createElement('style');
    style.setAttribute('data-bb-bar-style', '1');
    style.textContent = '@keyframes bb-flow{from{transform:translateX(-120%)}to{transform:translateX(320%)}}' +
      '@media (prefers-reduced-motion:reduce){[data-bb-bar] div{animation:none!important}}';

    wrap.appendChild(run);
    (document.head || html).appendChild(style);
    (document.body || html).appendChild(wrap);
  }
  html.dataset.bbBarOn = '1';
  return { bar: true };
}

function fInfo() {
  const d = document;
  return {
    url: location.href,
    title: d.title,
    readyState: d.readyState,
    lang: d.documentElement.lang || null,
    charset: d.characterSet,
    viewport: { w: innerWidth, h: innerHeight, dpr: devicePixelRatio },
    scroll: { x: scrollX, y: scrollY, maxY: Math.max(0, d.documentElement.scrollHeight - innerHeight) },
    doc: { w: d.documentElement.scrollWidth, h: d.documentElement.scrollHeight },
    selection: String(getSelection() || '').slice(0, 2000),
    forms: d.forms.length,
    links: d.links.length,
    images: d.images.length,
  };
}

function fText(a) {
  const max = (a && a.max) || 20000;
  const sel = (a && a.selector) || 'body';
  const root = document.querySelector(sel);
  if (!root) return { error: 'selector not found: ' + sel };
  let t = root.innerText || root.textContent || '';
  t = t.replace(/[ \t\u00a0]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
  /* 分段取：offset/limit 按行切，避免一次性把整篇塞进上下文。
   * 清单 #4 说「模型看不到内容」—— 现在可以一段段拿。 */
  if (a && a.offset != null || a && a.limit != null) {
    const lines = t.split('\n');
    const off = Math.max(0, Number(a.offset) || 0);
    const lim = Math.min(Number(a.limit) || 200, 2000);
    const part = lines.slice(off, off + lim);
    return {
      selector: sel, length: t.length,
      totalLines: lines.length, offset: off, returnedLines: part.length,
      hasMore: off + part.length < lines.length,
      nextOffset: off + part.length,
      text: part.join('\n'),
    };
  }
  return { selector: sel, length: t.length, text: t.slice(0, max) };
}

function fHtml(a) {
  const max = (a && a.max) || 60000;
  const sel = (a && a.selector) || 'html';
  const root = document.querySelector(sel);
  if (!root) return { error: 'selector not found: ' + sel };
  const h = root.outerHTML;
  return { selector: sel, length: h.length, html: h.slice(0, max) };
}

function fLinks(a) {
  const max = (a && a.max) || 300;
  const only = a && a.filter ? String(a.filter).toLowerCase() : null;
  const out = [];
  for (const el of document.querySelectorAll('a[href]')) {
    const text = (el.innerText || el.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
    const href = el.href;
    if (only) {
      const hay = (text + ' ' + href).toLowerCase();
      if (!hay.includes(only)) continue;
    }
    out.push({ text: text.slice(0, 160), href });
    if (out.length >= max) break;
  }
  return { count: out.length, links: out };
}

function fQuery(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const sel = bbSel(a.selector);
  const max = a.max || 50;
  /* 按文字找元素：先要完全相等的，再要「包含且长度接近」的。 */
  const bbFind = (want) => {
    if (!want) return null;
    const SEL2 = 'a[href],button,[role=button],[role=link],input,textarea,select,summary,[onclick],li,div,span,p,td';
    const nodes = Array.from(document.querySelectorAll(SEL2));
    let loose = null;
    for (const n of nodes) {
      const t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!t) continue;
      if (t === want) return n;
      if (!loose && t.indexOf(want) !== -1 && t.length <= want.length + 40) loose = n;
    }
    return loose;
  };
  const byText = bbText(a.selector) ? bbFind(bbText(a.selector)) : null;
  const nodes = byText
    ? [byText]
    : Array.from(document.querySelectorAll(sel)).slice(0, max);
  return {
    selector: sel,
    matchedBy: byText ? 'text' : 'selector',
    total: byText ? 1 : document.querySelectorAll(sel).length,
    items: nodes.map((n) => ({
      tag: n.tagName,
      text: (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 300),
      html: n.outerHTML.slice(0, 1200),
      attrs: Array.from(n.attributes || []).reduce((o, at) => (o[at.name] = at.value, o), {}),
      rect: (() => { const r = n.getBoundingClientRect(); return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) }; })(),
    })),
  };
}

/* page.eval 的求值细节在 eval-host.js 里（各平台一份，接口一致）：
 * Firefox 用 tabs.executeScript({code}) 让浏览器自己去执行，Chromium 用页面主世界。
 * 这一侧只负责「把它跑起来、把结果拿回来」，不碰求值本身。 */


/** 选择器统一入口：支持 CSS、`aria-ref=e3`、`e3`、`[data-bb-ref="e3"]`。
 * 一切能定位元素的命令都先过这里，快照给的引用在哪个命令里都能用。 */
function bbSel(s) {
  const raw = String(s == null ? '' : s).trim();
  const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
  return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
}

function fClick(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const sel = bbSel(a.selector);
  /* 按文字找元素：先要完全相等的，再要「包含且长度接近」的。
   * 只在可交互元素里找，避免点到一堆嵌套 span。 */
  const bbFind = (want) => {
    if (!want) return null;
    const SEL2 = 'a[href],button,[role=button],[role=link],input,textarea,select,summary,[onclick],li,div,span,p,td';
    const nodes = Array.from(document.querySelectorAll(SEL2));
    let loose = null;
    for (const n of nodes) {
      const t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!t) continue;
      if (t === want) return n;
      if (!loose && t.indexOf(want) !== -1 && t.length <= want.length + 40) loose = n;
    }
    return loose;
  };
  const el = bbText(a.selector) ? bbFind(bbText(a.selector)) : document.querySelector(sel);
  const hits = el ? (bbText(a.selector) ? 1 : document.querySelectorAll(sel).length) : 0;
  if (!el) return { ok: false, error: 'not found: ' + a.selector, hit: 0 };
  el.scrollIntoView({ block: 'center' });
  if (a.href && el.tagName === 'A' && !a.keepHref) {
    location.href = a.href;
    return { ok: true, hit: hits, tag: el.tagName, navigated: a.href };
  }
  const before = location.href;
  let threw = null;
  try {
    el.click();
  } catch (e) {
    threw = (e && e.message) || String(e);
  }
  return {
    ok: !threw,
    hit: hits,
    tag: el.tagName,
    text: (el.innerText || '').slice(0, 80),
    href: el.href || null,
    beforeUrl: before,
    afterUrl: location.href,
    navigated: before !== location.href,
    /* click() 是同步的，导航要等下一个任务；这里只能报告「已触发」，
     * 真正到没到新页面由调用方再看一次 page.info。 */
    dispatched: !threw,
    error: threw || undefined,
  };
}

function fFill(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const sel = bbSel(a.selector);
  /* 按文字找元素：先要完全相等的，再要「包含且长度接近」的。
   * 只在可交互元素里找，避免点到一堆嵌套 span。 */
  const bbFind = (want) => {
    if (!want) return null;
    const SEL2 = 'a[href],button,[role=button],[role=link],input,textarea,select,summary,[onclick],li,div,span,p,td';
    const nodes = Array.from(document.querySelectorAll(SEL2));
    let loose = null;
    for (const n of nodes) {
      const t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!t) continue;
      if (t === want) return n;
      if (!loose && t.indexOf(want) !== -1 && t.length <= want.length + 40) loose = n;
    }
    return loose;
  };
  const el = bbText(a.selector) ? bbFind(bbText(a.selector)) : document.querySelector(sel);
  const hits = el ? (bbText(a.selector) ? 1 : document.querySelectorAll(sel).length) : 0;
  if (!el) return { ok: false, error: 'not found: ' + a.selector, hit: 0 };
  el.focus();
  const v = a.value == null ? '' : String(a.value);
  const before = 'value' in el ? String(el.value == null ? '' : el.value) : null;
  let threw = null;
  try {
    if (el.isContentEditable) {
      el.textContent = v;
    } else {
      const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const desc = Object.getOwnPropertyDescriptor(proto, 'value');
      /* 受控组件（React/Vue）会劫持 value setter，必须走原型上的原生 setter，
       * 直接 el.value = x 会被忽略。取不到 setter 就退回普通赋值。 */
      if (desc && desc.set) desc.set.call(el, v);
      else el.value = v;
    }
    for (const ev of ['input', 'change', 'keyup']) {
      el.dispatchEvent(new Event(ev, { bubbles: true }));
    }
    if (a.submit && el.form) el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit();
  } catch (e) {
    threw = (e && e.message) || String(e);
  }
  const after = 'value' in el ? String(el.value == null ? '' : el.value) : null;
  return {
    ok: !threw && after === v,
    hit: hits,
    tag: el.tagName,
    before,
    after,
    /* value property 和 value attribute 是两回事：受控组件可能只更新前者 */
    valueAttribute: el.getAttribute ? el.getAttribute('value') : null,
    changed: before !== after,
    submitted: !!(a.submit && el.form),
    error: threw || (after !== v ? '值没有真正写进去（可能被页面重置了）' : undefined),
  };
}

function fScroll(a) {
  const amount = a.by == null ? innerHeight * 0.8 : a.by;
  if (a.direction === 'up') scrollBy({ top: -Math.abs(amount), behavior: 'smooth' });
  else if (a.direction === 'down') scrollBy({ top: Math.abs(amount), behavior: 'smooth' });
  else if (a.to === 'bottom') scrollTo({ top: document.documentElement.scrollHeight, behavior: 'smooth' });
  else if (a.to === 'top') scrollTo({ top: 0, behavior: 'smooth' });
  else if (typeof a.y === 'number') scrollTo({ top: a.y, behavior: 'smooth' });
  else scrollBy({ top: amount, behavior: 'smooth' });
  return { ok: true, y: Math.round(scrollY) };
}

function fWait(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const sel = bbSel(a.selector);
  const ms = Math.min(a.ms || 8000, 20000);
  return new Promise((resolve) => {
    const t0 = Date.now();
    const hit = () => document.querySelector(sel);
    if (hit()) return resolve({ ok: true, waitedMs: 0 });
    const iv = setInterval(() => {
      if (hit()) { clearInterval(iv); resolve({ ok: true, waitedMs: Date.now() - t0 }); }
      else if (Date.now() - t0 > ms) { clearInterval(iv); resolve({ ok: false, error: 'timeout', waitedMs: Date.now() - t0 }); }
    }, 200);
  });
}

/* ---------- 交互补全：press / select / scrollTo / waitFor ---------- */

/** 在目标元素上按一次键。手机没有物理回车键，搜索框、登录框多半要 Enter 才提交，
 * 所以 Enter 额外兜一层 form.requestSubmit()（很多站点监听的是 submit 而不是 keydown）。 */
function fPress(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  /* 老代码库只认 keyCode/charCode，不认 key —— 自带一份映射。
   * 必须定义在函数体内：注入页面时外部作用域不存在。 */
  const KEY_CODES = {
    Enter: 13, Escape: 27, Tab: 9, Backspace: 8, Delete: 46, Space: 32,
    ArrowUp: 38, ArrowDown: 40, ArrowLeft: 37, ArrowRight: 39,
    PageUp: 33, PageDown: 34, Home: 36, End: 35,
  };
  const sel = a.selector ? bbSel(a.selector) : '';
  const el = (sel && document.querySelector(sel)) || document.activeElement || document.body;
  if (!el) return { ok: false, error: 'no target element', hit: 0 };
  const keys = Array.isArray(a.keys) ? a.keys : String(a.keys || a.key || 'Enter').split(/[+\s]+/).filter(Boolean);
  const key = keys[keys.length - 1] || 'Enter';
  const mods = { alt: keys.includes('Alt'), ctrl: keys.includes('Control') || keys.includes('Ctrl'),
    shift: keys.includes('Shift'), meta: keys.includes('Meta') };
  try { el.focus({ preventScroll: false }) } catch (_) { /* 元素不可聚焦就按在 document 上 */ }

  const mk = (type, code) => {
    /* keyCode / charCode 也要给：不少老代码库只认这两个数字，
     * 只给 key 的话按下去等于没按。 */
    const keyCode = KEY_CODES[key] || key.toUpperCase().charCodeAt(0);
    const ev = new KeyboardEvent(type, {
      key, code, bubbles: true, cancelable: true,
      keyCode, charCode: type === 'keypress' ? keyCode : 0,
      altKey: mods.alt, ctrlKey: mods.ctrl, shiftKey: mods.shift, metaKey: mods.meta,
    });
    el.dispatchEvent(ev);
    return ev.defaultPrevented;
  };
  const codeMap = { Enter: 'Enter', Escape: 'Escape', Tab: 'Tab', Backspace: 'Backspace', Delete: 'Delete',
    ArrowUp: 'ArrowUp', ArrowDown: 'ArrowDown', ArrowLeft: 'ArrowLeft', ArrowRight: 'ArrowRight', ' ': 'Space' };
  const code = codeMap[key] || ('Key' + key.toUpperCase());
  const preventedDown = mk('keydown', code);
  mk('keypress', code);
  mk('keyup', code);

  let submitted = false;
  if (key === 'Enter' && el.form && el.form.requestSubmit) {
    /* 用户明确要「提交」时才补这一手；不替页面做别的决定 */
    setTimeout(() => { try { el.form.requestSubmit() } catch (_) {} }, 0);
    submitted = true;
  }
  return {
    ok: true,
    hit: sel ? document.querySelectorAll(sel).length : 1,
    key, code, tag: el.tagName,
    focused: document.activeElement === el,
    /* 被页面 preventDefault 吃掉了 —— 那这次按键对页面就是没发生 */
    prevented: preventedDown,
    submitted,
    value: (el.value == null ? '' : String(el.value)).slice(0, 120),
  };
}

/** 下拉框选值。fill 对 <select> 无效，必须设 value 再派发 change。 */
function fSelect(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const _sel = bbSel(a.selector);
  /* 按文字找元素：先要完全相等的，再要「包含且长度接近」的。 */
  const bbFind = (want) => {
    if (!want) return null;
    const SEL2 = 'a[href],button,[role=button],[role=link],input,textarea,select,summary,[onclick],li,div,span,p,td';
    const nodes = Array.from(document.querySelectorAll(SEL2));
    let loose = null;
    for (const n of nodes) {
      const t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!t) continue;
      if (t === want) return n;
      if (!loose && t.indexOf(want) !== -1 && t.length <= want.length + 40) loose = n;
    }
    return loose;
  };
  const el = bbText(a.selector) ? bbFind(bbText(a.selector)) : document.querySelector(_sel);
  if (!el) return { error: 'not found: ' + a.selector };
  if (!/^SELECT$/i.test(el.tagName)) return { error: 'not a <select>: ' + el.tagName };
  const opts = Array.from(el.options || []);
  let idx = -1;
  if (a.index != null) idx = Number(a.index);
  else if (a.label != null) idx = opts.findIndex((o) => (o.textContent || '').trim() === String(a.label).trim());
  else if (a.value != null) idx = opts.findIndex((o) => o.value === String(a.value));
  if (idx < 0 || !opts[idx]) {
    return { error: 'option not found', options: opts.slice(0, 20).map((o) => ({ value: o.value, label: (o.textContent || '').trim() })) };
  }
  el.value = opts[idx].value;
  for (const ev of ['input', 'change']) el.dispatchEvent(new Event(ev, { bubbles: true }));
  return { ok: true, value: el.value, label: (opts[idx].textContent || '').trim(), index: idx };
}

/** 滚到某个元素（不是「滚一屏」）。长页面上找东西全靠它。 */
function fScrollTo(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  if (a.selector) {
    const _sel = bbSel(a.selector);
    /* 按文字找元素：先要完全相等的，再要「包含且长度接近」的。 */
    const bbFind = (want) => {
      if (!want) return null;
      const SEL2 = 'a[href],button,[role=button],[role=link],input,textarea,select,summary,[onclick],li,div,span,p,td';
      const nodes = Array.from(document.querySelectorAll(SEL2));
      let loose = null;
      for (const n of nodes) {
        const t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim();
        if (!t) continue;
        if (t === want) return n;
        if (!loose && t.indexOf(want) !== -1 && t.length <= want.length + 40) loose = n;
      }
      return loose;
    };
    const el = bbText(a.selector) ? bbFind(bbText(a.selector)) : document.querySelector(_sel);
    if (!el) return { error: 'not found: ' + a.selector };
    el.scrollIntoView({ block: a.block || 'center', inline: 'nearest', behavior: a.smooth === false ? 'auto' : 'smooth' });
    const r = el.getBoundingClientRect();
    return { ok: true, y: Math.round(scrollY), rect: { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) },
      visible: r.bottom > 0 && r.top < innerHeight };
  }
  const y = a.y === 'bottom' ? document.documentElement.scrollHeight : Number(a.y || 0);
  scrollTo({ top: y, behavior: a.smooth === false ? 'auto' : 'smooth' });
  return { ok: true, y: Math.round(scrollY) };
}

/** 等到某个条件成立再返回。比盲等 sleep 稳：站点慢的时候不会读到旧页面，
 * 快的时候不浪费时间。kind: selector（默认）| text | gone（元素消失）| url。 */
function fWaitFor(a) {
  /* 选择器解析：CSS / `aria-ref=e3` / `e3` / `[data-bb-ref="e3"]`。
   * 必须定义在函数体内 —— 这个函数会被单独注入页面，
   * 外部作用域里的同名函数在页面里并不存在。 */
  const bbSel = (s) => {
    const raw = String(s == null ? '' : s).trim();
    const m = /^(?:aria-ref=)?(e[0-9]+)$/.exec(raw) || /^\[(?:data-bb-ref|ref)=["']?(e[0-9]+)["']?\]$/.exec(raw);
    return m ? '[data-bb-ref="' + m[1] + '"]' : raw;
  };
  /* 文字定位：text=促智药奥拉西坦研究进展
   * aria-ref 编号在页面重载后就失效了（实测导航一次就 not found），
   * 文字定位不受这个影响。 */
  const bbText = (s) => {
    const raw = String(s == null ? '' : s).trim();
    return /^text=/.test(raw) ? raw.slice(5) : null;
  };
  const kind = a.kind || 'selector';
  const ms = Math.min(Number(a.ms) || 15000, 25000);
  const sel = a.selector ? bbSel(a.selector) : '';
  const text = a.text == null ? '' : String(a.text);
  const t0 = Date.now();
  const hit = () => {
    if (kind === 'selector') {
      const el = sel ? document.querySelector(sel) : null;
      if (!el) return false;
      if (a.visible === true) {
        const r = el.getBoundingClientRect();
        const cs = getComputedStyle(el);
        return r.width > 0 && r.height > 0 && cs.visibility !== 'hidden' && cs.display !== 'none';
      }
      return true;
    }
    if (kind === 'text') return (document.body ? document.body.innerText : '').includes(text);
    if (kind === 'gone') return !sel || !document.querySelector(sel);
    if (kind === 'url') return String(a.url || '') ? location.href.includes(String(a.url)) : document.readyState === 'complete';
    return true;
  };
  return new Promise((resolve) => {
    if (hit()) return resolve({ ok: true, kind, waitedMs: 0, url: location.href });
    const iv = setInterval(() => {
      if (hit()) {
        clearInterval(iv);
        resolve({ ok: true, kind, waitedMs: Date.now() - t0, url: location.href });
      } else if (Date.now() - t0 > ms) {
        clearInterval(iv);
        resolve({ ok: false, kind, error: 'timeout（' + ms + 'ms）', waitedMs: Date.now() - t0, url: location.href });
      }
    }, 250);
  });
}

/* ---------- 弹窗：不 freeze，改为「记录 + 按策略应答」 ----------
 *
 * alert/confirm/prompt 是同步阻塞的：一旦弹出，页面里所有脚本停住，
 * 我们的注入也跟着停，直到有人手点。手机上没有手点的人（用户在看别的 app），
 * 所以这里换成非阻塞版本：记录内容、按策略立刻给答案（默认 confirm=true, prompt=''），
 * 页面继续跑，我们事后能看见「它问过什么」。策略可以改。 */
function fDialog(a) {
  const op = a.op || 'status';
  const W = window;
  if (!W.__bbDlg) {
    const D = { log: [], policy: { confirm: true, prompt: '' }, installedAt: Date.now(), native: {} };
    W.__bbDlg = D;
    D.native = { alert: W.alert, confirm: W.confirm, prompt: W.prompt };
    W.alert = function (msg) {
      D.log.push({ type: 'alert', message: String(msg == null ? '' : msg), at: Date.now() });
      return undefined;
    };
    W.confirm = function (msg) {
      const answer = D.policy.confirm !== false;
      D.log.push({ type: 'confirm', message: String(msg == null ? '' : msg), answer, at: Date.now() });
      return answer;
    };
    W.prompt = function (msg, def) {
      const answer = D.policy.prompt != null ? String(D.policy.prompt) : String(def == null ? '' : def);
      D.log.push({ type: 'prompt', message: String(msg == null ? '' : msg), answer, at: Date.now() });
      return answer;
    };
    D.log.push({ type: 'install', at: Date.now() });
  }
  const D = W.__bbDlg;
  if (op === 'clear') { D.log = []; return { ok: true, cleared: true }; }
  if (op === 'policy') {
    if (a.policy && typeof a.policy === 'object') {
      if ('confirm' in a.policy) D.policy.confirm = a.policy.confirm !== false;
      if ('prompt' in a.policy) D.policy.prompt = a.policy.prompt == null ? null : String(a.policy.prompt);
    }
    return { ok: true, policy: D.policy };
  }
  if (op === 'restore') {
    try { if (D.native.alert) W.alert = D.native.alert; if (D.native.confirm) W.confirm = D.native.confirm; if (D.native.prompt) W.prompt = D.native.prompt; } catch (_) {}
    delete W.__bbDlg;
    return { ok: true, restored: true };
  }
  D.log = D.log.slice(-40);
  return { ok: true, installed: true, policy: D.policy, count: D.log.length, log: D.log.slice(-10) };
}

/* ---------- 让用户接管（对应手机端的 handoff） ----------
 *
 * 登录、验证码、支付这类事只能人来做。这里在页面上放一条横幅，说清要做什么，
 * 用户弄完点「继续」，agent 才接着走；不点就等到超时，并明确告诉 agent「人没回来」。 */
function fRequestHelp(a) {
  const id = 'bb-help-' + Date.now().toString(36);
  const text = String(a.message || '需要你在这页完成一步（登录 / 验证码 / 确认）');
  const wait = a.wait !== false;
  const ms = Math.min(Number(a.ms) || 120000, 300000);
  const old = document.getElementById('bb-help');
  if (old) old.remove();

  return new Promise((resolve) => {
    const box = document.createElement('div');
    box.id = 'bb-help';
    box.setAttribute('data-bb-help', id);
    box.style.cssText = [
      'position:fixed', 'left:12px', 'right:12px', 'bottom:16px', 'z-index:2147483647',
      'background:#4D6BFE', 'color:#fff', 'border-radius:14px', 'padding:14px 16px',
      'font:14px/1.5 -apple-system,system-ui,"Segoe UI",Roboto,sans-serif',
      'box-shadow:0 8px 28px rgba(0,0,0,.28)', 'display:flex', 'flex-direction:column', 'gap:10px',
    ].join(';');
    const msg = document.createElement('div');
    msg.textContent = text;
    const row = document.createElement('div');
    row.style.cssText = 'display:flex;gap:8px;justify-content:flex-end';
    const mkBtn = (label, bg, color, onClick) => {
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = label;
      b.style.cssText = 'border:0;border-radius:10px;padding:8px 14px;font-size:14px;font-weight:600;' +
        'background:' + bg + ';color:' + color + ';cursor:pointer';
      b.addEventListener('click', onClick);
      return b;
    };
    let done = false;
    const finish = (how) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      try { box.remove() } catch (_) {}
      /* shown 也算成功：横幅确实放出来了，只是没等人 */
      resolve({ ok: how === 'done' || how === 'shown', how, waitedMs: Date.now() - t0 });
    };
    const t0 = Date.now();
    const timer = setTimeout(() => finish('timeout'), ms);
    row.appendChild(mkBtn('我还没好', 'rgba(255,255,255,.18)', '#fff', () => finish('timeout')));
    row.appendChild(mkBtn('继续', '#fff', '#4D6BFE', () => finish('done')));
    box.appendChild(msg);
    box.appendChild(row);
    (document.body || document.documentElement).appendChild(box);

    if (!wait) { finish('shown'); return; }
  });
}

/* ---------- 一次拿齐：状态 + 快照（省往返） ---------- */

/* fSnapshot —— 精简的可交互元素快照（a11y 风格 + 稳定引用）。
 *
 * 为什么不直接给整页 HTML 或截图：
 *  - 截图像素进上下文太贵（一屏 100KB+），手机上还只有 400×400 的视口；
 *  - outerHTML 噪声大，模型要自己找「哪个能点」，一次就吃掉几千 token。
 * 这里只挑人/模型真正会操作的元素，给稳定引用 data-bb-ref="eN"，
 * 之后 page.click / page.fill / page.wait 都能直接写 aria-ref=eN。
 * 引用每刷新一次重新编号，页面结构变了就重新 snapshot。 */
function fSnapshot(a) {
  const max = Math.min((a && a.max) || 120, 300);
  const withRect = !!(a && a.rect);
  /* 限定区域：scope 可以是选择器（'#results'）或区域名（'main'）。
   * 实测维普结果页的 120 条全被年份/学科筛选项占满，
   * 一篇文章链接都没有 —— 必须能只取正文区。 */
  let root = document.body || document.documentElement;
  if (!root) return { error: 'no body' };
  if (a && a.scope) {
    const sc = String(a.scope).trim();
    const named = {
      main: 'main, [role=main], #main, .main, #content, .content, .article, .article-content, .detail, .detail-content, .list, .result-list',
      body: 'body',
    }[sc.toLowerCase()];
    const pick = named || sc;
    const found = document.querySelector(pick);
    if (found) root = found;
  }

  const SEL = [
    'a[href]', 'button', 'input', 'textarea', 'select', 'summary',
    '[role=button]', '[role=link]', '[role=tab]', '[role=checkbox]', '[role=radio]',
    '[role=menuitem]', '[role=combobox]', '[role=switch]', '[role=option]',
    '[contenteditable=""]', '[contenteditable=true]', '[onclick]',
  ].join(',');

  const visible = (el) => {
    if (el.hidden) return false;
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden' || Number(cs.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };

  const nameOf = (el) => {
    const t = el.tagName;
    if (t === 'INPUT' || t === 'TEXTAREA' || t === 'SELECT') {
      const lab = el.labels && el.labels[0];
      return String(
        el.getAttribute('aria-label') || (lab && lab.innerText) || el.getAttribute('placeholder') ||
        el.getAttribute('title') || el.value || el.name || ''
      ).replace(/\s+/g, ' ').trim().slice(0, 120);
    }
    return String(
      el.getAttribute('aria-label') || el.getAttribute('title') ||
      el.innerText || el.textContent || ''
    ).replace(/\s+/g, ' ').trim().slice(0, 120);
  };

  const roleOf = (el) => {
    const r = el.getAttribute('role');
    if (r) return r;
    const t = el.tagName;
    if (t === 'A') return 'link';
    if (t === 'BUTTON') return 'button';
    if (t === 'INPUT') {
      const ty = (el.type || 'text').toLowerCase();
      if (ty === 'checkbox') return 'checkbox';
      if (ty === 'radio') return 'radio';
      if (ty === 'submit' || ty === 'button') return 'button';
      if (ty === 'search') return 'searchbox';
      return 'textbox';
    }
    if (t === 'TEXTAREA') return 'textbox';
    if (t === 'SELECT') return 'combobox';
    if (t === 'SUMMARY') return 'button';
    return 'generic';
  };

  /* 清掉上一轮的编号，避免和这轮的引用混在一起 */
  for (const old of document.querySelectorAll('[data-bb-ref]')) old.removeAttribute('data-bb-ref');

  /* 区域加权：正文里的元素排前面，侧边栏/筛选区排后面。
   * 否则 limit=120 会被一堆「2026/2025/…/医药卫生」筛选项吃光，
   * 一条正文链接都轮不到。 */
  const AREA_MAIN = /^(MAIN|ARTICLE|SECTION)$/;
  const AREA_SIDE = /(ASIDE|NAV|FOOTER|HEADER)$/;
  const inFilter = (el) => {
    /* 命中常见筛选/侧栏容器的，降权 */
    let p = el.parentElement;
    for (let i = 0; i < 4 && p; i++, p = p.parentElement) {
      const tag = p.tagName || '';
      if (AREA_SIDE.test(tag)) return true;
      const cls = String(p.className || '');
      if (/(filter|sidebar|side-bar|aside|facet|facets|recommend|related|hot|rank|tag-?list|menu|crumb|breadcrumb)/i.test(cls)) return true;
    }
    return false;
  };
  const weightOf = (el) => {
    if (inFilter(el)) return 2;
    let p = el.parentElement;
    for (let i = 0; i < 3 && p; i++, p = p.parentElement) {
      if (AREA_MAIN.test(p.tagName || '')) return 0;
    }
    return 1;
  };

  const els = Array.from(root.querySelectorAll(SEL));
  const kept = els.filter((el) => visible(el));
  /* 稳定排序：先按权重，权重相同保持 DOM 顺序（sort 稳定） */
  kept.forEach((el, i) => { el.__bbOrder = i; });
  const ordered = kept.slice().sort((x, y) => {
    const d = weightOf(x) - weightOf(y);
    return d !== 0 ? d : (x.__bbOrder - y.__bbOrder);
  });
  const out = [];
  let n = 0;
  for (const el of ordered) {
    if (n >= max) break;
    const ref = 'e' + (++n);
    try { el.setAttribute('data-bb-ref', ref) } catch (_) { continue }
    const item = { ref, role: roleOf(el), name: nameOf(el) };
    const t = el.tagName;
    if (t === 'A') item.href = String(el.getAttribute('href') || '').slice(0, 300);
    if (t === 'INPUT' || t === 'TEXTAREA' || t === 'SELECT') {
      item.tag = t.toLowerCase();
      item.type = (el.type || '').toLowerCase() || undefined;
      if (el.type === 'checkbox' || el.type === 'radio') item.checked = !!el.checked;
      else if (el.value) item.value = String(el.value).slice(0, 80);
      if (el.disabled) item.disabled = true;
      if (el.readOnly) item.readonly = true;
    }
    if (el.getAttribute('aria-expanded') != null) item.expanded = el.getAttribute('aria-expanded') === 'true';
    if (withRect) {
      const r = el.getBoundingClientRect();
      item.rect = { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) };
    }
    out.push(item);
  }

  return {
    url: location.href,
    title: document.title,
    count: out.length,
    total: ordered.length,
    truncated: ordered.length > out.length,
    scope: (a && a.scope) ? String(a.scope) : null,
    hint: '引用写法：selector 里直接写 aria-ref=eN 或 [data-bb-ref=eN]。'
      + '页面结构变了就重新 snapshot（编号会失效）。'
      + '也可以用 text=文字 定位，文字定位不受编号失效影响。',
    items: out,
  };
}

function fMeta() {
  const out = { meta: {}, jsonld: [], og: {} };
  for (const m of document.querySelectorAll('meta')) {
    const k = m.getAttribute('property') || m.getAttribute('name');
    const v = m.getAttribute('content');
    if (!k || !v) continue;
    out.meta[k] = v.slice(0, 400);
    if (k.startsWith('og:')) out.og[k] = v.slice(0, 400);
  }
  for (const s of document.querySelectorAll('script[type="application/ld+json"]')) {
    try { out.jsonld.push(JSON.parse(s.textContent)); } catch (_) {}
  }
  out.canonical = (document.querySelector('link[rel=canonical]') || {}).href || null;
  return out;
}

function fEmails(a) {
  const max = (a && a.max) || 100;
  const txt = document.body ? (document.body.innerText || '') : '';
  const html = document.documentElement.outerHTML || '';
  const re = /[a-zA-Z0-9._%+\-]+@[a-zA-Z0-9.\-]+\.[a-zA-Z]{2,}/g;
  const uniq = new Set((txt.match(re) || []).concat((html.match(re) || [])));
  return { count: uniq.size, emails: Array.from(uniq).slice(0, max) };
}

function fPhones(a) {
  const max = (a && a.max) || 100;
  const txt = document.body ? (document.body.innerText || '') : '';
  const re = /(?:\+?86[-\s]?)?1[3-9]\d{9}|(?:\+?\d{1,3}[-\s]?)?\(?\d{2,4}\)?[-\s]?\d{3,4}[-\s]?\d{4}/g;
  const uniq = new Set((txt.match(re) || []).map((s) => s.replace(/[\s\-()]/g, '')));
  const valid = Array.from(uniq).filter((s) => s.length >= 7 && s.length <= 15);
  return { count: valid.length, phones: valid.slice(0, max) };
}

  async function netFetch(a) {
    const timeout = Math.min(Number(a && a.timeout) || 30000, 60000);
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), timeout);
    try {
      const headers = (a && a.headers) || {};
      const body = a && a.body != null ? String(a.body) : undefined;
      const r = await fetch(String(a.url), {
        method: String((a && a.method) || 'GET').toUpperCase(),
        credentials: 'include', headers, body, signal: ctl.signal
      });
      const buf = await r.arrayBuffer();
      const bytes = new Uint8Array(buf);
      let bin = '';
      for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
      const contentType = r.headers.get('content-type') || '';
      const isText = /^text\/|json|javascript|xml/i.test(contentType);
      return {
        ok: r.ok, status: r.status, statusText: r.statusText, url: r.url,
        contentType, bytes: bytes.length,
        body: isText ? btoa(unescape(encodeURIComponent(bin))) : '', binary: !isText
      };
    } catch (e) {
      return { error: String((e && e.message) || e) };
    } finally {
      clearTimeout(timer);
    }
  }

  return Object.freeze({
    info: fInfo, text: fText, html: fHtml, links: fLinks, query: fQuery,
    snapshot: fSnapshot, meta: fMeta, click: fClick, fill: fFill,
    scroll: fScroll, wait: fWait, press: fPress, select: fSelect,
    scrollTo: fScrollTo, waitFor: fWaitFor, dialog: fDialog, help: fRequestHelp,
    emails: fEmails, phones: fPhones, mark: fMark, bar: fBar, ring: fRing,
    fetch: netFetch
  });
})()
