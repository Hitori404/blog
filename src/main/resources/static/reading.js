import {ReadingLog, progressAt, readingStats} from './reading-state.js';
import {prepareCodeBlocks} from './highlight.js';
import {setupShelf} from './shelf.js';

const reader = document.querySelector('.reader');
// 阅读记录和收藏由同一浏览器的所有账号共享，私密页只在当前页面计算进度。
const post = reader && reader.dataset.private !== 'true' && {
    id: reader.dataset.articleId,
    title: reader.querySelector('.article-title').textContent,
    publishedAt: reader.querySelector('time').dateTime
};
const trigger = document.querySelector('#reading-log');
const dialog = document.querySelector('#reading-dialog');
const recent = document.querySelector('#recent');
const favorites = document.querySelector('#favorites');
const clear = document.querySelector('#clear-recent');
const entries = document.querySelector('#reading-entries');
const bookmark = document.querySelector('#bookmark');
const resume = document.querySelector('#resume');
let log;

// 本地存储被禁用或空间不足时仍可阅读、跳转目录和复制代码。
function withLog(action) {
    try {
        if (!log) log = new ReadingLog(localStorage);
        action(log);
    } catch (error) {
        if (!(error instanceof DOMException)) throw error;
        const message = '浏览器无法保存阅读记录，请检查存储权限和剩余空间。';
        entries.textContent = message;
        clear.hidden = true;
        if (reader) {
            const hint = document.querySelector('#reading-error');
            hint.textContent = message;
            hint.hidden = false;
        }
    }
}

function syncBookmark(data) {
    if (!post) return;
    const saved = data.favorites.some(item => item.id === post.id);
    bookmark.setAttribute('aria-pressed', String(saved));
    bookmark.querySelector('span').textContent = saved ? '已收藏' : '收藏';
    bookmark.hidden = false;
}

function percent(fraction) {
    return Math.floor(fraction * 100) + '%';
}

function showEntries(saved) {
    recent.setAttribute('aria-pressed', String(!saved));
    favorites.setAttribute('aria-pressed', String(saved));
    withLog(store => {
        const data = store.read();
        const items = saved ? data.favorites : data.recent;
        clear.hidden = saved || !items.length;
        entries.replaceChildren();
        if (!items.length) entries.textContent = saved ? '还没有收藏的文章' : '还没有阅读记录';
        for (const item of items) {
            const row = document.createElement('div');
            row.className = 'between';
            const link = document.createElement('a');
            link.href = '/articles/' + item.id;
            link.textContent = item.title;
            row.append(link);
            if (saved) {
                const remove = document.createElement('button');
                remove.textContent = '取消收藏';
                remove.onclick = () => withLog(current => {
                    syncBookmark(current.setFavorite(item, false));
                    showEntries(true);
                });
                row.append(remove);
            } else {
                const status = document.createElement('small');
                status.textContent = item.position === 1 ? '已读完' : percent(item.position);
                row.append(status);
            }
            entries.append(row);
        }
    });
}

trigger.hidden = false;
trigger.onclick = () => {
    showEntries(false);
    dialog.showModal();
};
recent.onclick = () => showEntries(false);
favorites.onclick = () => showEntries(true);
clear.onclick = () => {
    if (!confirm('清空本浏览器的最近阅读和阅读位置？收藏会保留。')) return;
    withLog(store => {
        store.clearRecent();
        if (resume) resume.hidden = true;
        showEntries(false);
    });
};

function setupLinkPreview(prose) {
    const tip = document.querySelector('#link-preview');
    const icon = document.querySelector('#links h2 .icon');
    let active;

    function hide() {
        if (!active) return;
        active.removeAttribute('aria-describedby');
        active = null;
        tip.hidden = true;
    }

    function show(event) {
        if (event.pointerType === 'touch') return;
        hide();
        active = event.currentTarget;
        tip.querySelector('b').textContent = active.dataset.title;
        tip.querySelector('p').textContent = active.dataset.summary || '暂无摘要';
        tip.hidden = false;
        active.setAttribute('aria-describedby', tip.id);
        const rect = active.getBoundingClientRect();
        const left = Math.min(rect.left, document.documentElement.clientWidth - tip.offsetWidth - 12);
        const below = rect.bottom + 8;
        const above = rect.top - tip.offsetHeight - 8;
        tip.style.left = Math.max(12, left) + 'px';
        tip.style.top = Math.max(8, below + tip.offsetHeight < innerHeight ? below : above) + 'px';
    }

    for (const link of prose.querySelectorAll('.wiki-link')) {
        if (icon) link.prepend(icon.cloneNode(true));
        link.addEventListener('pointerenter', show);
        link.addEventListener('focus', show);
        link.addEventListener('pointerleave', hide);
        link.addEventListener('blur', hide);
    }
    window.addEventListener('scroll', hide, {passive: true});
    window.addEventListener('resize', hide);
}

function setupReading() {
    const prose = reader.querySelector('article');
    const {count, minutes} = readingStats(prose.textContent);
    const words = document.querySelector('#word-count');
    const time = document.querySelector('#reading-time');
    words.querySelector('span').textContent = count + ' 字';
    time.querySelector('span').textContent = '约 ' + minutes + ' 分钟阅读';
    words.hidden = time.hidden = false;
    setupLinkPreview(prose);
    const diagramsReady = prepareCodeBlocks(prose);
    const markSection = setupShelf(prose, diagramsReady);
    const bar = document.querySelector('#reading-progress');
    bar.hidden = false;
    const end = () => prose.getBoundingClientRect().bottom + window.scrollY - window.innerHeight;
    const progress = () => progressAt(window.scrollY, end());
    const update = () => {
        const fraction = progress();
        bar.value = fraction * 100;
        markSection(fraction === 1);
    };
    window.addEventListener('scroll', update, {passive: true});
    window.addEventListener('resize', update);
    new ResizeObserver(update).observe(reader);
    // 首屏图表和图片完成布局后再判断短文，避免把加载中的长文记为已读完。
    const loaded = new Promise(resolve => window.addEventListener('load', resolve, {once: true}));
    Promise.all([loaded, diagramsReady]).then(() => {
        update();
        if (post && end() <= 0) withLog(store => store.savePosition(post, 1));
    });
    update();
    if (!post) return;
    withLog(store => {
        const data = store.visit(post);
        syncBookmark(data);
        const {position} = data.recent[0];
        if (position > 0 && position < 1 && !location.hash) {
            resume.hidden = false;
            resume.textContent = '继续阅读 · ' + percent(position);
            resume.onclick = () => {
                resume.hidden = true;
                window.scrollTo(0, position * end());
            };
        }
    });
    bookmark.onclick = () => withLog(store => {
        syncBookmark(store.setFavorite(post, bookmark.getAttribute('aria-pressed') !== 'true'));
    });
    // 再访后尚未滚动时保留原位置。正常滚动合并写入，离开页面前再保存一次。
    let pending;
    const flush = () => {
        if (!pending) return;
        clearTimeout(pending);
        pending = null;
        withLog(store => store.savePosition(post, progress()));
    };
    window.addEventListener('scroll', () => {
        clearTimeout(pending);
        pending = setTimeout(flush, 300);
    }, {passive: true});
    window.addEventListener('pagehide', flush);
    document.addEventListener('visibilitychange', () => {
        if (document.hidden) flush();
    });
    window.addEventListener('storage', () => withLog(store => {
        const data = store.read();
        syncBookmark(data);
        if (!data.recent.some(item => item.id === post.id)) resume.hidden = true;
    }));
}

if (reader) setupReading();
