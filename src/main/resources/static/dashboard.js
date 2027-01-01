'use strict';

const documentsPanel = document.querySelector('.documents');
let results = document.querySelector('#results');
const selected = new Map();
let request;
let debounce;
const scopes = [...document.querySelectorAll('.sidebar [data-scope]')];
const filters = [...document.querySelectorAll('[data-filter]')];
const query = document.querySelector('#query');
const selectAll = document.querySelector('#select-all');
const selection = document.querySelector('#selection');
const writeLink = document.querySelector('#write');
const nodes = new Map([...document.querySelectorAll('[data-node]')].map(node => [node.dataset.node, node]));
let scope = results.dataset.scope;
let statusFilter = results.dataset.status;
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

function params(page, size = results.dataset.size) {
    const filters = new URLSearchParams();
    if (scope !== 'all') filters.set('scope', scope);
    if (statusFilter !== 'all') filters.set('status', statusFilter);
    if (query.value.trim()) filters.set('q', query.value.trim());
    if (Number(page) !== 1) filters.set('page', page);
    if (Number(size) !== 30) filters.set('pageSize', size);
    return filters;
}

function renderScope() {
    const folder = categories.has(scope);
    const labels = {all: '全部文章', stars: '星标文章', unclassified: '未分类'};
    const heading = document.querySelector('#scope-name');
    heading.textContent = heading.title = folder ? categoryLabel(scope) : labels[scope];
    document.querySelector('#folder-actions').hidden = !folder;
    writeLink.href = '/admin/editor' + (folder ? '?category=' + scope : '');
    scopes.forEach(button => button.setAttribute('aria-pressed', button.dataset.scope === scope));
    filters.forEach(button => button.setAttribute('aria-pressed', button.dataset.filter === statusFilter));
    categoryPath(scope).forEach(id => expand(nodes.get(id), true));
}

function updateSelection() {
    const total = Number(results.dataset.total);
    const count = selected.size;
    selectAll.disabled = !total || !!request;
    const visible = results.querySelectorAll('.admin-row');
    selectAll.checked = count > 0 && count === total && [...visible].every(row => selected.has(row.dataset.id));
    selectAll.indeterminate = count > 0 && !selectAll.checked;
    selection.hidden = !count;
    selection.querySelector('span').textContent = '已选 ' + count + ' 篇';
    document.querySelector('#status-tabs').hidden = count > 0;
    document.querySelector('#result-count').textContent = total + ' 篇';
    visible.forEach(row => {
        row.querySelector('.pick').checked = selected.has(row.dataset.id);
    });
}

function renderPage() {
    const counts = new Map([...results.querySelectorAll('[data-count-key]')]
        .map(node => [node.dataset.countKey, node.textContent]));
    scopes.forEach(button => button.querySelector('small').textContent = counts.get(button.dataset.scope) || 0);
    results.querySelectorAll('.admin-row').forEach(row => {
        const star = row.querySelector('button.star');
        star.title = row.dataset.starred === 'true' ? '取消星标' : '添加星标';
        star.setAttribute('aria-label', star.title);
        const folder = row.querySelector('.folder-link');
        const category = row.dataset.category;
        folder.disabled = !!category && !categories.has(category);
        folder.querySelector('span').textContent = folder.title =
            folder.disabled ? '分类已变化，请刷新' : categoryLabel(category);
    });
    renderScope();
    updateSelection();
}

// 查询和全选共用一个进行中的请求。筛选变化立即取消旧请求，避免延迟响应覆盖新列表。
function beginRequest() {
    clearTimeout(debounce);
    request?.abort();
    request = new AbortController();
    results.setAttribute('aria-busy', 'true');
    results.inert = true;
    selection.inert = true;
    selectAll.disabled = true;
    return request;
}

function finishRequest(current) {
    if (request !== current) return;
    request = null;
    results.removeAttribute('aria-busy');
    results.inert = false;
    selection.inert = false;
    updateSelection();
}

async function loadPage(page = results.dataset.page, size = results.dataset.size, scroll = false) {
    const current = beginRequest();
    const parameters = params(page, size);
    try {
        const response = await fetch('/admin/rows?' + parameters, {signal: current.signal});
        if (response.redirected) return location.reload();
        if (!response.ok) throw new Error('列表加载失败，请刷新重试');
        const fragment = new DOMParser().parseFromString(await response.text(), 'text/html');
        if (request !== current) return;
        const next = fragment.querySelector('#results');
        if (!next) throw new Error('列表加载失败，请刷新重试');
        renderIcons(next);
        results.replaceWith(next);
        results = next;
        renderPage();
        const search = params(results.dataset.page).toString();
        history.replaceState(null, '', location.pathname + (search ? '?' + search : ''));
        if (scroll) documentsPanel.scrollIntoView({block: 'start'});
    } catch (error) {
        if (request !== current) return;
        scope = results.dataset.scope;
        statusFilter = results.dataset.status;
        query.value = results.dataset.query || '';
        const sizePicker = results.querySelector('#page-size');
        if (sizePicker) sizePicker.value = results.dataset.size;
        renderScope();
        toast(error.message);
    } finally {
        finishRequest(current);
    }
}

function changeFilter(delayed = false) {
    selected.clear();
    updateSelection();
    renderScope();
    if (!delayed) return loadPage(1);
    beginRequest();
    debounce = setTimeout(() => loadPage(1), 300);
}
function selectScope(key) {
    scope = key;
    changeFilter();
}

query.oninput = () => changeFilter(true);
filters.forEach(button => button.onclick = () => {
    statusFilter = button.dataset.filter;
    changeFilter();
});
scopes.forEach(button => button.onclick = () => selectScope(button.dataset.scope));
selectAll.onchange = async () => {
    if (!selectAll.checked) {
        selected.clear();
        updateSelection();
        return;
    }
    const current = beginRequest();
    try {
        const response = await fetch('/api/admin/articles/selection?' + params(1), {signal: current.signal});
        const result = await response.json();
        if (request !== current) return;
        if (!response.ok || result.code !== 0) throw new Error(result.message || '全选失败，请重试');
        // 只使用全选时的归属和版本，移动或删除时不再展开查询条件，避免误处理后续新增文章。
        selected.clear();
        result.data.forEach(item => {
            const id = String(item.id);
            selected.set(id, {id, category: String(item.categoryId ?? ''), version: item.version});
        });
        if (selected.size !== Number(results.dataset.total)) await loadPage();
    } catch (error) {
        if (request === current) toast(error.message);
    } finally {
        finishRequest(current);
    }
};
document.querySelector('#clear-selection').onclick = () => {
    selected.clear();
    updateSelection();
};

function reloadAt(key, notice) {
    scope = key || 'unclassified';
    const search = params(1).toString();
    history.replaceState({notice}, '', location.pathname + (search ? '?' + search : ''));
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
    confirmAction('删除分类“' + current.name + '”？', '文章将移回未分类，原先受分类限制的文章会保留为私密。',
        '确认删除', () => api('categories/' + scope + '?version=' + current.version, undefined, 'DELETE'), '');
};

function confirmAction(title, detail, label, submit, nextScope = scope) {
    const modal = document.querySelector('#confirm');
    const proceed = modal.querySelector('#proceed');
    const cancel = modal.querySelector('.dismiss');
    modal.querySelector('h3').textContent = title;
    modal.querySelector('p').textContent = detail;
    proceed.textContent = label;
    // 请求发出后不能再取消，避免关闭确认框后重新勾选的文章被上一次回调清空。
    modal.oncancel = event => {
        if (proceed.disabled) event.preventDefault();
    };
    modal.onclick = event => {
        if (event.target === modal && !proceed.disabled) modal.close();
    };
    proceed.onclick = async () => {
        proceed.disabled = cancel.disabled = true;
        try {
            await submit();
            if (nextScope !== scope) return reloadAt(nextScope);
            modal.close();
            await loadPage();
        } catch (error) {
            modal.close();
            toast(error.message);
        } finally {
            proceed.disabled = cancel.disabled = false;
        }
    };
    modal.showModal();
}

async function moveRows(items, target) {
    if (moving) throw new Error('正在移动文章，请稍候');
    const changed = items.filter(item => item.category !== target);
    if (!changed.length) return toast('文章已在此分类中');
    moving = true;
    try {
        await moveArticles(items, target);
        items.forEach(item => selected.delete(item.id));
        toast('已将 ' + changed.length + ' 篇文章移到“' + categoryLabel(target) + '”');
        await loadPage();
    } finally {
        moving = false;
    }
}

function openMove(items) {
    if (!categories.size) {
        return openCategoryForm('', null, async key => {
            try {
                await moveArticles(items, key);
                reloadAt(key, '已移动 ' + items.length + ' 篇文章');
            } catch (error) {
                // 分类已经创建成功，不能再次提交创建表单。
                reloadAt(scope, '已创建分类，移动失败。' + error.message);
            }
        }, items.length);
    }
    const dialog = document.querySelector('#move-dialog');
    dialog.querySelector('h3').textContent = '移动 ' + items.length + ' 篇文章';
    categoryPicker.value = items[0].category || '';
    showForm(dialog, () => moveRows(items, categoryPicker.value));
}
document.querySelector('#batch-move').onclick = () => openMove([...selected.values()]);
document.querySelector('#batch-delete').onclick = () => {
    const articles = [...selected.values()].map(item => ({id: Number(item.id), version: item.version}));
    if (!articles.length) return;
    if (articles.some(item => !Number.isSafeInteger(item.id) || !Number.isSafeInteger(item.version))) {
        return toast('无法核对所选文章的标识或版本，请刷新后重试');
    }
    const visible = results.querySelectorAll('.pick:checked').length;
    const extra = articles.length > visible ? '其中 ' + (articles.length - visible) + ' 篇不在当前页。' : '';
    confirmAction('永久删除选中的 ' + articles.length + ' 篇文章？',
        extra + '草稿、公开版本、全部历史版本和关联投稿原稿都会删除，无法找回。',
        '确认删除', async () => {
            await api('articles/batch', {articles}, 'DELETE');
            selected.clear();
            updateSelection();
            toast('已删除 ' + articles.length + ' 篇文章');
        });
};

// 上传使用浏览器生成的 multipart 边界，下载返回压缩包。两者沿用后台防伪令牌。
async function transferMarkdown(action, body) {
    const headers = {'X-CSRF-TOKEN': document.querySelector('meta[name=csrf]').content};
    if (action === 'export') headers['Content-Type'] = 'application/json';
    const response = await fetch('/api/admin/markdown/' + action, {method: 'POST', headers, body});
    if (action === 'export' && response.ok && response.headers.get('Content-Type')?.startsWith('application/zip')) {
        return response.blob();
    }
    const result = await response.json().catch(() => null);
    if (!response.ok || result?.code !== 0 || action === 'export') {
        throw new Error(result?.message || '文件传输失败，请刷新核对后再试');
    }
    return result.data;
}

const importDialog = document.querySelector('#import-dialog');
const importFiles = document.querySelector('#markdown-files');
const importCategory = document.querySelector('#import-category');
const importSubmit = importDialog.querySelector('[type=submit]');
importDialog.oncancel = event => {
    if (importSubmit.disabled) event.preventDefault();
};
importDialog.onclick = event => {
    if (event.target === importDialog && !importSubmit.disabled) importDialog.close();
};
document.querySelector('#import-markdown').onclick = () => {
    importFiles.value = '';
    fillPicker(importCategory, '未分类');
    importCategory.value = categories.has(scope) ? scope : '';
    showForm(importDialog, async () => {
        const files = [...importFiles.files];
        if (!files.length || files.length > 30) throw new Error('每批请选择 1 至 30 个文件');
        const data = new FormData();
        for (const file of files) {
            if (!/\.(md|markdown)$/i.test(file.name)) throw new Error(file.name + ' 不是 Markdown 文件');
            if (file.size > 320 * 1024) throw new Error(file.name + ' 超过 320 KiB');
            data.append('files', file);
        }
        const target = importCategory.value;
        if (target) data.append('categoryId', target);
        const cancel = importDialog.querySelector('.dismiss');
        importFiles.disabled = importCategory.disabled = cancel.disabled = true;
        importSubmit.textContent = '正在导入…';
        try {
            const count = await transferMarkdown('import', data);
            statusFilter = 'draft';
            query.value = '';
            scope = target || 'unclassified';
            toast('已新建 ' + count + ' 篇草稿');
            await changeFilter();
        } catch (error) {
            if (error instanceof TypeError) throw new Error('连接中断，请刷新核对草稿后再试');
            throw error;
        } finally {
            importFiles.disabled = importCategory.disabled = cancel.disabled = false;
            importSubmit.textContent = '导入草稿';
        }
    });
};

const exportButton = document.querySelector('#export-markdown');
exportButton.onclick = async () => {
    if (!selected.size || selected.size > 30) return toast('每批请选择 1 至 30 篇文章导出');
    exportButton.disabled = true;
    exportButton.textContent = '打包中…';
    try {
        const ids = [...selected.keys()].map(Number);
        const zip = await transferMarkdown('export', JSON.stringify({ids}));
        const download = document.createElement('a');
        download.href = URL.createObjectURL(zip);
        download.download = 'articles.zip';
        download.click();
        setTimeout(() => URL.revokeObjectURL(download.href), 60000);
    } catch (error) {
        toast(error instanceof TypeError ? '文件下载失败，请检查网络后重试' : error.message);
    } finally {
        exportButton.textContent = '导出 Markdown';
        exportButton.disabled = false;
    }
};

function source(row) {
    return {id: row.dataset.id, category: row.dataset.category || '', version: Number(row.dataset.version)};
}

documentsPanel.addEventListener('change', event => {
    if (event.target.id === 'page-size') return loadPage(1, event.target.value, true);
    if (!event.target.matches('.pick')) return;
    const item = source(event.target.closest('.admin-row'));
    if (event.target.checked) selected.set(item.id, item);
    else selected.delete(item.id);
    updateSelection();
});

documentsPanel.addEventListener('click', async event => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.page) return loadPage(button.dataset.page, results.dataset.size, true);
    if (button.id === 'reset') {
        statusFilter = 'all';
        query.value = '';
        return changeFilter();
    }
    const row = button.closest('.admin-row');
    if (!row) return;
    const item = source(row);
    if (button.matches('.folder-link')) return selectScope(item.category || 'unclassified');
    if (button.matches('.move')) return openMove([item]);
    if (button.matches('.star')) {
        button.disabled = true;
        const starred = row.dataset.starred !== 'true';
        try {
            await api('articles/' + item.id + '/star', {starred}, 'PUT');
            if (!starred && scope === 'stars') selected.delete(item.id);
            await loadPage();
        } catch (error) {
            toast(error.message);
        } finally {
            button.disabled = false;
        }
    }
    if (button.dataset.action) {
        const remove = button.dataset.action === 'delete';
        const title = row.querySelector('.row-title').textContent;
        row.querySelector('details').open = false;
        if (button.dataset.action === 'privacy') {
            const privateArticle = row.dataset.private !== 'true';
            const label = privateArticle ? '设为私密' : '取消私密';
            const detail = privacyNotice(privateArticle, row.dataset.categoryHidden === 'true',
                row.dataset.published === 'true');
            return confirmAction('将《' + title + '》' + label + '？', detail, label, async () => {
                await api('articles/' + item.id + '/privacy', {version: Number(row.dataset.version), privateArticle}, 'PUT');
                selected.delete(item.id);
            });
        }
        confirmAction((remove ? '永久删除' : '撤回') + '《' + title + '》？',
            remove ? '草稿、发布版本和全部历史版本都会删除，无法找回。' : '文章将停止发布，草稿和历史版本仍会保留。',
            remove ? '确认删除' : '确认撤回',
            async () => {
                await api('articles/' + item.id + (remove ? '' : '/unpublish'),
                    {version: Number(row.dataset.version)}, remove ? 'DELETE' : 'POST');
                if (remove || statusFilter !== 'all') selected.delete(item.id);
            });
    }
});

documentsPanel.addEventListener('dragstart', event => {
    const row = event.target.closest('.admin-row');
    if (!row) return;
    dragging = selected.has(row.dataset.id) ? [...selected.values()] : [source(row)];
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', row.dataset.id);
});
documentsPanel.addEventListener('dragend', () => {
    dragging = [];
    scopes.forEach(button => button.classList.remove('drag-over'));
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
        const target = button.dataset.scope === 'unclassified' ? '' : button.dataset.scope;
        if (dragging.length) moveRows(dragging, target).catch(error => toast(error.message));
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

query.value = results.dataset.query || '';
renderPage();
if (history.state?.notice) {
    toast(history.state.notice);
    history.replaceState(null, '', location.href);
}
