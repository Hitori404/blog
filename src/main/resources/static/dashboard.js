'use strict';

const rows = [...document.querySelectorAll('.admin-row')];
const scopes = [...document.querySelectorAll('[data-scope]')];
const filters = [...document.querySelectorAll('[data-filter]')];
const query = document.querySelector('#query');
const selectAll = document.querySelector('#select-all');
const selection = document.querySelector('#selection');
const empty = document.querySelector('#empty');
const reset = document.querySelector('#reset');
const writeLink = document.querySelector('#write');
const nodes = new Map([...document.querySelectorAll('[data-node]')].map(node => [node.dataset.node, node]));
let scope = 'all';
let statusFilter = 'all';
let dragging = [];
let moving = false;

function expand(node, open) {
    node.querySelector('.expand').setAttribute('aria-expanded', open);
    node.querySelector('ul').hidden = !open;
}

nodes.forEach((node, id) => {
    const parent = nodes.get(categories.get(id).parent);
    if (parent) parent.querySelector('ul').append(node);
    node.querySelector('.expand').onclick = () => expand(node, node.querySelector('ul').hidden);
});
nodes.forEach(node => {
    node.querySelector('.expand').disabled = !node.querySelector('ul').children.length;
});

function updateCounts() {
    const counts = new Map([['all', rows.length]]);
    for (const row of rows) {
        const keys = row.dataset.category ? categoryPath(row.dataset.category) : [''];
        if (row.dataset.starred === 'true') keys.push('stars');
        for (const key of keys) counts.set(key, (counts.get(key) || 0) + 1);
    }
    scopes.forEach(button => button.querySelector('small').textContent = counts.get(button.dataset.scope) || 0);
}

function selectedRows() {
    return rows.filter(row => !row.hidden && row.querySelector('.pick').checked);
}

function updateSelection() {
    const count = selectedRows().length;
    const visible = rows.filter(row => !row.hidden).length;
    selectAll.disabled = !visible;
    selectAll.checked = count > 0 && count === visible;
    selectAll.indeterminate = count > 0 && count < visible;
    selection.hidden = !count;
    selection.querySelector('span').textContent = '已选 ' + count + ' 篇';
    document.querySelector('#status-tabs').hidden = count > 0;
    document.querySelector('#result-count').textContent = visible + ' 篇';
    empty.hidden = visible > 0;
    reset.hidden = statusFilter === 'all' && !query.value.trim();
    empty.querySelector('p').textContent = reset.hidden ? '这里还没有文章' : '没有符合条件的文章';
}

function inScope(row) {
    if (scope === 'all') return true;
    if (scope === 'stars') return row.dataset.starred === 'true';
    if (!scope) return !row.dataset.category;
    return categoryPath(row.dataset.category).includes(scope);
}

function filterRows() {
    const term = query.value.trim().toLowerCase();
    filters.forEach(button => button.setAttribute('aria-pressed', button.dataset.filter === statusFilter));
    for (const row of rows) {
        const statusMatches = statusFilter === 'all' || statusFilter === row.dataset.kind
            || (statusFilter === 'modified' && row.dataset.modified === 'true');
        const matches = !term || row.querySelector('.row-title').textContent.toLowerCase().includes(term)
            || (row.dataset.summary || '').toLowerCase().includes(term);
        row.hidden = !inScope(row) || !statusMatches || !matches;
        if (row.hidden) row.querySelector('.pick').checked = false;
    }
    updateSelection();
}

function selectScope(key) {
    scope = key;
    const folder = categories.has(key);
    const name = folder ? categoryLabel(key) : {all: '全部文章', stars: '星标文章', '': '未分类'}[key];
    const heading = document.querySelector('#scope-name');
    heading.textContent = heading.title = name;
    document.querySelector('#folder-actions').hidden = !folder;
    writeLink.href = '/admin/editor' + (folder ? '?category=' + key : '');
    scopes.forEach(button => button.setAttribute('aria-pressed', button.dataset.scope === key));
    categoryPath(key).forEach(id => expand(nodes.get(id), true));
    selectAll.checked = false;
    rows.forEach(row => row.querySelector('.pick').checked = false);
    history.replaceState({scope}, '', location.pathname);
    filterRows();
}

query.oninput = filterRows;
filters.forEach(button => button.onclick = () => {
    statusFilter = button.dataset.filter;
    filterRows();
});
scopes.forEach(button => button.onclick = () => selectScope(button.dataset.scope));
reset.onclick = () => {
    statusFilter = 'all';
    query.value = '';
    filterRows();
};
selectAll.onchange = () => {
    rows.forEach(row => row.querySelector('.pick').checked = !row.hidden && selectAll.checked);
    updateSelection();
};
document.querySelector('#clear-selection').onclick = () => {
    selectAll.checked = false;
    selectAll.onchange();
};

function reloadAt(key, notice) {
    history.replaceState({scope: key, notice}, '', location.pathname);
    location.reload();
}
function newCategory(parent) {
    openCategoryForm(parent, null, reloadAt);
}
document.querySelector('#add-category').onclick = () => newCategory('');
document.querySelector('.new-folder')?.addEventListener('click', () => newCategory(''));
document.querySelector('#add-child').onclick = () => newCategory(scope);
document.querySelector('#edit-category').onclick = () => openCategoryForm(categories.get(scope).parent, scope, reloadAt);
document.querySelector('#delete-category').onclick = () => {
    if (nodes.get(scope).querySelector('ul').children.length) return toast('请先移走或删除子分类');
    const current = categories.get(scope);
    confirmAction('删除分类“' + current.name + '”？', '分类中的文章将移回未分类，草稿和公开版本都会保留。',
        '确认删除', () => api('categories/' + scope + '?version=' + current.version, undefined, 'DELETE'), '');
};

function confirmAction(title, detail, label, submit, nextScope = scope) {
    const modal = document.querySelector('#confirm');
    const proceed = modal.querySelector('#proceed');
    modal.querySelector('h3').textContent = title;
    modal.querySelector('p').textContent = detail;
    proceed.textContent = label;
    proceed.onclick = async () => {
        proceed.disabled = true;
        try {
            await submit();
            reloadAt(nextScope);
        } catch (error) {
            modal.close();
            toast(error.message);
            proceed.disabled = false;
        }
    };
    modal.showModal();
}

function updateFolderLink(row) {
    const button = row.querySelector('.folder-link');
    const id = row.dataset.category || '';
    button.disabled = !!id && !categories.has(id);
    const label = button.disabled ? '分类已变化，请刷新' : categoryLabel(id);
    button.querySelector('span').textContent = button.title = label;
    button.onclick = () => selectScope(id);
}

async function moveRows(items, target) {
    if (moving) throw new Error('正在移动文章，请稍候');
    const changed = items.filter(row => (row.dataset.category || '') !== target);
    if (!changed.length) return toast('文章已在此分类中');
    moving = true;
    try {
        await moveArticles(items.map(row => row.dataset), target);
        for (const row of items) {
            row.dataset.category = target;
            row.querySelector('.pick').checked = false;
            updateFolderLink(row);
        }
        updateCounts();
        filterRows();
        toast('已将 ' + changed.length + ' 篇文章移到“' + categoryLabel(target) + '”');
    } finally {
        moving = false;
    }
}

function openMove(items) {
    if (!categories.size) {
        return openCategoryForm('', null, async key => {
            try {
                await moveArticles(items.map(row => row.dataset), key);
                reloadAt(key, '已移动 ' + items.length + ' 篇文章');
            } catch (error) {
                // 分类已经创建成功，不能再次提交创建表单。
                reloadAt(scope, '已创建分类，移动失败。' + error.message);
            }
        }, items.length);
    }
    const dialog = document.querySelector('#move-dialog');
    dialog.querySelector('h3').textContent = '移动 ' + items.length + ' 篇文章';
    categoryPicker.value = items[0].dataset.category || '';
    showForm(dialog, () => moveRows(items, categoryPicker.value));
}
document.querySelector('#batch-move').onclick = () => openMove(selectedRows());

function updateStar(row) {
    const button = row.querySelector('button.star');
    const active = row.dataset.starred === 'true';
    button.setAttribute('aria-pressed', active);
    button.title = active ? '取消星标' : '添加星标';
    button.setAttribute('aria-label', button.title);
}

rows.forEach(row => {
    updateStar(row);
    updateFolderLink(row);
    row.querySelector('.pick').onchange = updateSelection;
    row.querySelector('button.move').onclick = () => openMove([row]);
    const star = row.querySelector('button.star');
    star.onclick = async () => {
        star.disabled = true;
        const starred = row.dataset.starred !== 'true';
        try {
            await api('articles/' + row.dataset.id + '/star', {starred}, 'PUT');
            row.dataset.starred = starred;
            updateStar(row);
            updateCounts();
            filterRows();
        } catch (error) {
            toast(error.message);
        } finally {
            star.disabled = false;
        }
    };
    row.querySelectorAll('[data-action]').forEach(button => button.onclick = () => {
        const remove = button.dataset.action === 'delete';
        const title = row.querySelector('.row-title').textContent;
        row.querySelector('details').open = false;
        confirmAction((remove ? '永久删除' : '撤回') + '《' + title + '》？',
            remove ? '草稿和公开版本都会删除，无法恢复。' : '文章不再公开，草稿仍会保留。',
            remove ? '确认删除' : '确认撤回',
            () => api('articles/' + row.dataset.id + (remove ? '' : '/unpublish'),
                {version: Number(row.dataset.version)}, remove ? 'DELETE' : 'POST'));
    });
    row.ondragstart = event => {
        dragging = row.querySelector('.pick').checked ? selectedRows() : [row];
        event.dataTransfer.effectAllowed = 'move';
        event.dataTransfer.setData('text/plain', row.dataset.id);
    };
    row.ondragend = () => {
        dragging = [];
        scopes.forEach(button => button.classList.remove('drag-over'));
    };
});

scopes.filter(button => !['stars', 'all'].includes(button.dataset.scope)).forEach(button => {
    button.ondragover = event => {
        if (!dragging.length) return;
        event.preventDefault();
        button.classList.add('drag-over');
    };
    button.ondragleave = () => button.classList.remove('drag-over');
    button.ondrop = event => {
        event.preventDefault();
        if (dragging.length) moveRows(dragging, button.dataset.scope).catch(error => toast(error.message));
    };
});

document.addEventListener('click', event => {
    document.querySelectorAll('details[open]').forEach(menu => {
        if (!menu.contains(event.target)) menu.open = false;
    });
});
document.addEventListener('keydown', event => {
    if (event.key === 'Escape') document.querySelectorAll('details[open]').forEach(menu => menu.open = false);
});
updateCounts();
const lastScope = history.state?.scope;
if (history.state?.notice) toast(history.state.notice);
selectScope(scopes.some(button => button.dataset.scope === lastScope) ? lastScope : 'all');
