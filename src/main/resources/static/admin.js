'use strict';

let toastTimeout;
function toast(text) {
    const notice = document.querySelector('#toast');
    clearTimeout(toastTimeout);
    notice.textContent = text;
    notice.hidden = false;
    toastTimeout = setTimeout(() => notice.hidden = true, 4500);
}

async function api(path, body, method = 'POST') {
    const response = await fetch('/api/admin/' + path, {
        method,
        headers: {
            'Content-Type': 'application/json',
            'X-CSRF-TOKEN': document.querySelector('meta[name=csrf]').content
        },
        body: JSON.stringify(body)
    });
    const result = await response.json();
    if (!response.ok || result.code !== 0) throw new Error(result.message || '操作失败，请稍后重试');
    return result.data;
}

// 管理页和编辑器共用服务端输出的分类。选项使用完整路径，便于区分不同分支中的同名分类。
const categoryPicker = document.querySelector('#category');
const categories = new Map();
for (const option of categoryPicker.options) {
    if (option.value) categories.set(option.value, {
        name: option.textContent, parent: option.dataset.parent || '', version: Number(option.dataset.version),
        visible: option.dataset.visible === 'true'
    });
}

function categoryPath(id) {
    const path = [];
    while (categories.has(id)) {
        path.unshift(id);
        id = categories.get(id).parent;
    }
    return path;
}

function categoryLabel(id) {
    return categoryPath(id).map(key => categories.get(key).name).join(' / ') || '未分类';
}

function categoryHidden(id) {
    while (id) {
        const category = categories.get(id);
        if (!category?.visible) return true;
        id = category.parent;
    }
    return false;
}

function privacyNotice(privateArticle, hidden, published) {
    if (privateArticle) return '私密文章发布后仅管理员和原投稿作者可读。不会发布草稿中的修改。';
    if (hidden) return '当前分类或上级分类未公开。取消文章私密后，仍受分类限制。';
    return published ? '当前已发布版本将立即向所有访客公开，未发布的修改仍保留在草稿中。'
        : '草稿仍不会公开。发布时将按所属分类的可见性展示。';
}

function fillPicker(picker, rootLabel, excludeId) {
    picker.replaceChildren(new Option(rootLabel, ''));
    const children = new Map();
    categories.forEach((item, id) => {
        if (!children.has(item.parent)) children.set(item.parent, []);
        if (id !== excludeId) children.get(item.parent).push(id);
    });
    const remaining = [...(children.get('') || [])].reverse();
    while (remaining.length) {
        const id = remaining.pop();
        picker.add(new Option(categoryLabel(id), id));
        if (children.has(id)) remaining.push(...children.get(id).reverse());
    }
}
fillPicker(categoryPicker, '未分类');

function showForm(dialog, submit) {
    const errorText = dialog.querySelector('.error');
    const submitButton = dialog.querySelector('[type=submit]');
    errorText.hidden = true;
    dialog.querySelector('form').onsubmit = async event => {
        event.preventDefault();
        if (submitButton.disabled) return;
        submitButton.disabled = true;
        errorText.hidden = true;
        try {
            await submit();
            dialog.close();
        } catch (error) {
            errorText.textContent = error.message;
            errorText.hidden = false;
        } finally {
            submitButton.disabled = false;
        }
    };
    dialog.showModal();
}

function openCategoryForm(parentId, editId, onSaved, moveCount = 0) {
    const dialog = document.querySelector('#category-dialog');
    const input = dialog.querySelector('#category-name');
    const parent = dialog.querySelector('#category-parent');
    const visible = dialog.querySelector('#category-visible');
    const current = categories.get(editId);
    const title = current ? '编辑分类' : (parentId ? '新建子分类' : '新建分类');
    dialog.querySelector('h3').textContent = moveCount ? '新建分类并移动 ' + moveCount + ' 篇文章' : title;
    dialog.querySelector('[type=submit]').textContent = moveCount ? '创建并移动' : (current ? '保存' : '创建');
    input.value = current?.name || '';
    visible.checked = current?.visible ?? false;
    fillPicker(parent, '顶层分类', editId);
    parent.value = parentId;
    showForm(dialog, async () => {
        const body = {name: input.value.trim(), parentId: Number(parent.value) || null, visible: visible.checked};
        if (!body.name) throw new Error('请填写分类名称');
        if (current) body.version = current.version;
        const saved = await api(current ? 'categories/' + editId : 'categories', body, current ? 'PUT' : 'POST');
        const key = String(saved.id);
        categories.set(key, {
            name: saved.name, parent: String(saved.parentId || ''), version: saved.version, visible: saved.visible
        });
        await onSaved(key);
    });
    input.select();
}

function moveArticles(items, targetId) {
    const articles = items.map(item => ({id: Number(item.id), categoryId: Number(item.category) || null}));
    return api('articles/category', {articles, targetId: Number(targetId) || null}, 'PUT');
}
