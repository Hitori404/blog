import {ReadingLog, progressAt, readingStats} from './reading-state.js';
import {prepareCodeBlocks} from './highlight.js';

const reader = document.querySelector('.reader');
const post = reader && {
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

function setupContents(prose) {
    const headings = [...prose.querySelectorAll('h1,h2,h3,h4,h5,h6')];
    if (!headings.length) return () => {};
    const contents = document.querySelector('.contents');
    const nav = contents.querySelector('nav');
    const levels = headings.map(heading => Number(heading.tagName[1]));
    const firstLevel = Math.min(...levels);
    const links = headings.map((heading, index) => {
        heading.id = 'section-' + (index + 1);
        const link = document.createElement('a');
        link.href = '#' + heading.id;
        link.textContent = heading.textContent.trim() || heading.querySelector('img')?.alt || '章节 ' + (index + 1);
        link.dataset.depth = Math.min(3, levels[index] - firstLevel);
        nav.append(link);
        return link;
    });
    const wide = matchMedia('(min-width: 1024px)');
    contents.hidden = false;
    contents.open = wide.matches;
    wide.onchange = () => contents.open = wide.matches;
    if (/^#section-\d+$/.test(location.hash)) document.querySelector(location.hash)?.scrollIntoView();
    let active;
    return complete => {
        // 二分定位视口上沿最近的小节，避免每次滚动都遍历整篇长文。
        let left = 0;
        let right = headings.length;
        while (left < right) {
            const middle = Math.floor((left + right) / 2);
            if (headings[middle].getBoundingClientRect().top <= 64) left = middle + 1;
            else right = middle;
        }
        const current = complete && window.scrollY > 0 ? links.at(-1) : links[Math.max(0, left - 1)];
        if (current === active) return;
        active?.removeAttribute('aria-current');
        active = current;
        active.setAttribute('aria-current', 'location');
        if (wide.matches && contents.open) {
            const bounds = nav.getBoundingClientRect();
            const rect = active.getBoundingClientRect();
            if (rect.top < bounds.top) nav.scrollTop += rect.top - bounds.top;
            if (rect.bottom > bounds.bottom) nav.scrollTop += rect.bottom - bounds.bottom;
        }
    };
}

function setupReading() {
    const prose = reader.querySelector('article');
    const {count, minutes} = readingStats(prose.textContent);
    document.querySelector('#reading-time').textContent = count + ' 字 · 约 ' + minutes + ' 分钟阅读';
    prepareCodeBlocks(prose);
    const markSection = setupContents(prose);
    const bar = document.querySelector('#reading-progress');
    bar.hidden = false;
    const end = () => prose.getBoundingClientRect().bottom + window.scrollY - window.innerHeight;
    const progress = () => progressAt(window.scrollY, end());
    const update = () => {
        const fraction = progress();
        bar.value = fraction * 100;
        markSection(fraction === 1);
    };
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
        update();
        clearTimeout(pending);
        pending = setTimeout(flush, 300);
    }, {passive: true});
    window.addEventListener('pagehide', flush);
    document.addEventListener('visibilitychange', () => {
        if (document.hidden) flush();
    });
    window.addEventListener('resize', update);
    new ResizeObserver(update).observe(reader);
    window.addEventListener('load', () => {
        update();
        if (end() <= 0) withLog(store => store.savePosition(post, 1));
    });
    window.addEventListener('storage', () => withLog(store => {
        const data = store.read();
        syncBookmark(data);
        if (!data.recent.some(item => item.id === post.id)) resume.hidden = true;
    }));
    update();
}

if (post) setupReading();
