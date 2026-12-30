// 跳过的标题级别不产生空的目录项。同级或退回上级时从上一个兄弟项接着编号。
export function sectionNumbers(levels) {
    const path = [];
    return levels.map(level => {
        let previous = 0;
        while (path.length && path.at(-1).level >= level) previous = path.pop().number;
        path.push({level, number: previous + 1});
        return path.map(item => item.number).join('.');
    });
}

// 在标题和正文块中二分定位阅读点，避免在每次滚动时遍历整篇文章。
function blockAt(blocks, y) {
    let left = 0;
    let right = blocks.length;
    while (left < right) {
        const middle = Math.floor((left + right) / 2);
        if (blocks[middle].getBoundingClientRect().top <= y) left = middle + 1;
        else right = middle;
    }
    return left - 1;
}

// 只滚动所在的栏，避免 scrollIntoView 连带移动正文。
function revealCurrent(container) {
    const current = container.querySelector('[aria-current]');
    if (!current || !container.clientHeight) return;
    const bounds = container.getBoundingClientRect();
    const rect = current.getBoundingClientRect();
    if (rect.top < bounds.top || rect.bottom > bounds.bottom) {
        container.scrollTop += rect.top - bounds.top - Math.max(0, (bounds.height - rect.height) / 2);
    }
}

function restoreAnchor(diagramsReady) {
    if (!/^#section-\d+$/.test(location.hash)) return;
    const heading = document.querySelector(location.hash);
    if (!heading) return;
    heading.scrollIntoView();

    // 图表异步替换源码时可能改变标题位置。读者已开始操作后不再自动跳转。
    const pending = new AbortController();
    for (const type of ['wheel', 'touchstart', 'keydown', 'pointerdown', 'hashchange']) {
        window.addEventListener(type, () => pending.abort(), {signal: pending.signal, passive: true});
    }
    Promise.resolve(diagramsReady).then(() => {
        if (!pending.signal.aborted) heading.scrollIntoView();
        pending.abort();
    }, () => pending.abort());
}

function setupContents(prose, nav, diagramsReady) {
    const headings = [...prose.querySelectorAll('h1,h2,h3,h4,h5,h6')];
    if (!headings.length) {
        const empty = document.createElement('small');
        empty.textContent = '暂无章节';
        nav.append(empty);
        return () => {};
    }
    const numbers = sectionNumbers(headings.map(heading => Number(heading.tagName[1])));
    const links = headings.map((heading, index) => {
        heading.id = 'section-' + (index + 1);
        const link = document.createElement('a');
        link.href = '#' + heading.id;
        link.dataset.depth = Math.min(3, numbers[index].split('.').length - 1);
        const number = document.createElement('span');
        number.textContent = numbers[index];
        number.setAttribute('aria-hidden', 'true');
        link.append(number, heading.textContent.trim() || heading.querySelector('img')?.alt || '章节 ' + (index + 1));
        nav.append(link);
        return link;
    });
    restoreAnchor(diagramsReady);
    let active;
    return complete => {
        const current = complete && window.scrollY > 0 ? links.at(-1) : links[Math.max(0, blockAt(headings, 80))];
        if (current === active) return;
        active?.removeAttribute('aria-current');
        active = current;
        active.setAttribute('aria-current', 'location');
        revealCurrent(nav);
    };
}

// 窄屏复用同一棵分类树和目录，让展开状态和当前章节在抽屉内外保持一致。
function setupDrawer(drawer) {
    const compact = matchMedia('(max-width: 1120px)');
    const paper = document.querySelector('#paper');
    document.querySelectorAll('#mobile [data-open]').forEach(button => {
        button.onclick = () => {
            const side = document.getElementById(button.dataset.open);
            drawer.querySelector('#drawer-title').textContent = side.id === 'left' ? '浏览文章' : '阅读导航';
            drawer.append(side);
            drawer.showModal();
            drawer.scrollTop = 0;
            revealCurrent(side.querySelector('nav'));
        };
    });
    drawer.addEventListener('close', () => {
        const side = drawer.querySelector('.shelf-side');
        if (side.id === 'left') paper.before(side);
        else paper.after(side);
        if (!compact.matches) revealCurrent(side.querySelector('nav'));
    });
    drawer.addEventListener('click', event => {
        if (event.target.closest('a')) drawer.close();
    });
    compact.addEventListener('change', () => {
        drawer.close();
        if (!compact.matches) document.querySelectorAll('.shelf-side nav').forEach(revealCurrent);
    });
}

// 固定阅读点所在段落及段内比例，长段落换行或行距变化后仍能接着阅读。
function changeLayout(prose, mode) {
    const y = 96;
    const block = prose.children[blockAt(prose.children, y)] ?? prose;
    const before = block.getBoundingClientRect();
    const fraction = Math.max(0, Math.min(1, (y - before.top) / (before.height || 1)));
    const atTop = window.scrollY === 0;
    document.body.classList.toggle(mode);
    const after = block.getBoundingClientRect();
    if (!atTop) {
        const delta = after.top - before.top + (after.height - before.height) * fraction;
        window.scrollBy(0, Math.round(delta));
    }
    document.querySelectorAll('.shelf-side nav').forEach(revealCurrent);
}

export function setupShelf(prose, diagramsReady) {
    const drawer = document.querySelector('#shelf-drawer');
    const markSection = setupContents(prose, document.querySelector('.toc'), diagramsReady);
    setupDrawer(drawer);
    revealCurrent(document.querySelector('.shelf-tree'));

    const toggleFocus = () => {
        drawer.close();
        changeLayout(prose, 'is-focused');
    };
    document.querySelectorAll('[data-fold]').forEach(button => {
        button.onclick = () => changeLayout(prose, button.dataset.fold + '-hidden');
    });
    document.querySelectorAll('[data-op=focus]').forEach(button => button.onclick = toggleFocus);
    document.querySelectorAll('[data-op=top],[data-op=bottom]').forEach(button => {
        button.onclick = () => {
            drawer.close();
            window.scrollTo({
                top: button.dataset.op === 'top' ? 0 : document.documentElement.scrollHeight,
                behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth'
            });
        };
    });
    document.addEventListener('keydown', event => {
        if (event.defaultPrevented || event.repeat || event.isComposing || event.ctrlKey || event.altKey ||
            event.metaKey || event.target.isContentEditable || event.target.closest('input,textarea,select') ||
            document.querySelector('dialog[open]')) return;
        if (event.key.toLowerCase() === 'f' || (event.key === 'Escape' && document.body.classList.contains('is-focused'))) {
            event.preventDefault();
            toggleFocus();
        }
    });
    return markSection;
}
