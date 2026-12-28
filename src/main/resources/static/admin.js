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

const rows = [...document.querySelectorAll('.admin-row')];
document.querySelectorAll('[data-filter]').forEach(button => {
    button.onclick = () => {
        document.querySelectorAll('[data-filter]').forEach(el => el.setAttribute('aria-pressed', el === button));
        rows.forEach(row => row.hidden = button.dataset.filter !== 'all' && row.dataset.kind !== button.dataset.filter);
        document.querySelector('#empty').hidden = rows.some(row => !row.hidden);
    };
});

const modal = document.querySelector('#confirm');
document.querySelectorAll('[data-action]').forEach(button => {
    button.onclick = () => {
        const row = button.closest('.admin-row');
        const remove = button.dataset.action === 'delete';
        const proceed = modal.querySelector('#proceed');
        modal.querySelector('h3').textContent = (remove ? '永久删除' : '撤回') + '《' + row.querySelector('a').textContent + '》？';
        modal.querySelector('p').textContent = remove ? '草稿和公开版本都会删除，无法恢复。' : '文章不再公开，草稿仍会保留。';
        proceed.textContent = remove ? '确认删除' : '确认撤回';
        proceed.onclick = async () => {
            proceed.disabled = true;
            try {
                await api('articles/' + row.dataset.id + (remove ? '' : '/unpublish'),
                    {version: Number(row.dataset.version)}, remove ? 'DELETE' : 'POST');
                location.reload();
            } catch (error) {
                modal.close();
                toast(error.message);
                proceed.disabled = false;
            }
        };
        modal.showModal();
    };
});
