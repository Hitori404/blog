'use strict';

(() => {
    const find = selector => document.querySelector(selector);
    const drafts = '/api/author/submissions';
    const authors = '/api/admin/authors';
    const feedback = find('#feedback');

    async function write(path, body, method = 'POST', headers = {}) {
        const response = await fetch(path, {
            method, headers: {...headers, 'Content-Type': 'application/json', 'X-CSRF-TOKEN': find('meta[name=csrf]').content},
            body: JSON.stringify(body)
        });
        const result = await response.json();
        if (!response.ok || result.code !== 0) throw new Error(result.message || '操作失败，请稍后重试');
        return result.data;
    }

    // 保存和送审串行执行，写入期间锁定表单，防止未保存的键入被当作已提交。
    async function perform(container, task, notice = feedback) {
        if (container.getAttribute('aria-busy') === 'true') return;
        container.setAttribute('aria-busy', 'true');
        notice.hidden = true;
        const controls = container.querySelectorAll('button:enabled, input:enabled, textarea:enabled, select:enabled');
        controls.forEach(control => control.disabled = true);
        try {
            await task();
        } catch (error) {
            notice.className = 'error';
            notice.textContent = error.message;
            notice.hidden = false;
        } finally {
            controls.forEach(control => control.disabled = false);
            container.removeAttribute('aria-busy');
        }
    }

    const registration = find('#registration');
    find('#new-author')?.addEventListener('click', () => registration.showModal());
    registration?.addEventListener('close', () => {
        find('#register-author').reset();
        registration.querySelector('.error').hidden = true;
    });
    find('#register-author')?.addEventListener('submit', event => {
        event.preventDefault();
        const form = event.currentTarget;
        const data = Object.fromEntries(new FormData(form));
        perform(form, async () => {
            await write(authors, data);
            form.reset();
            location.reload();
        }, form.querySelector('.error'));
    });

    const issued = find('#issued');
    issued?.addEventListener('close', () => {
        issued.querySelector('textarea').value = '';
        location.reload();
    });
    document.querySelectorAll('[data-command]').forEach(button => button.addEventListener('click', () => {
        const row = button.closest('[data-username]');
        const command = button.dataset.command;
        const path = authors + '/' + row.dataset.username;
        const notice = {
            issue: '签发新令牌后，旧令牌立即失效。',
            revoke: '撤销令牌后，自动投稿将停止。',
            disable: '禁用会注销作者并撤销令牌，已有稿件保留。',
            enable: '重新启用后，作者可以使用原密码登录。'
        };
        if (!confirm(row.dataset.username + ' · ' + notice[command] + '确认继续？')) return;
        perform(row, async () => {
            if (command === 'issue') {
                const result = await write(path + '/token');
                const field = issued.querySelector('textarea');
                field.value = result.token;
                issued.showModal();
                field.select();
                return;
            }
            if (command === 'revoke') await write(path + '/token', undefined, 'DELETE');
            else await write(path + '/enabled', {enabled: command === 'enable'}, 'PUT');
            location.reload();
        });
    }));

    const editor = find('#manuscript');
    const suggestion = find('#submission-category');
    if (suggestion) suggestion.value = find('#category-names [data-selected=true]')?.value || '';
    let changed = false;
    let requestKey;
    editor?.addEventListener('input', () => changed = true);
    if (editor) window.addEventListener('beforeunload', event => {
        if (changed) {
            event.preventDefault();
            event.returnValue = true;
        }
    });
    editor?.addEventListener('submit', event => {
        event.preventDefault();
        const data = Object.fromEntries(new FormData(editor));
        const submit = event.submitter?.value === 'submit';
        perform(editor, async () => {
            if (submit && !data.content.trim()) throw new Error('请填写正文后再提交审核');
            if (!editor.dataset.id) {
                requestKey ??= crypto.randomUUID();
                const saved = await write(drafts, data, 'POST', {'Idempotency-Key': requestKey});
                editor.dataset.id = saved.id;
                editor.dataset.version = saved.version;
                history.replaceState(null, '', '/author/editor?id=' + saved.id);
            } else if (changed || !submit) {
                data.version = Number(editor.dataset.version);
                const saved = await write(drafts + '/' + editor.dataset.id, data, 'PUT');
                editor.dataset.version = saved.version;
            }
            changed = false;
            if (submit) {
                const request = {version: Number(editor.dataset.version)};
                if (suggestion?.value.trim()) request.categoryName = suggestion.value.trim();
                await write(drafts + '/' + editor.dataset.id + '/submit', request);
                location.replace('/author?submitted');
                return;
            }
            feedback.className = 'success';
            feedback.textContent = '草稿已保存';
            feedback.hidden = false;
        });
    });

    const directory = find('#author-categories');
    if (directory) {
        const path = '/api/author/categories';
        const form = directory.querySelector('form');
        const picker = form.elements.category;
        const name = form.elements.namedItem('name');
        const remove = form.querySelector('[value=delete]');
        const error = form.querySelector('.error');
        function selectCategory() {
            error.hidden = true;
            name.value = picker.value ? picker.selectedOptions[0].text : '';
            remove.hidden = !picker.value;
            form.querySelector('[value=save]').textContent = picker.value ? '保存名称' : '创建';
            name.focus();
        }
        find('#manage-categories').onclick = () => {
            form.reset();
            directory.showModal();
            selectCategory();
        };
        picker.onchange = selectCategory;
        form.onsubmit = event => {
            event.preventDefault();
            const data = {name: name.value.trim()};
            const id = picker.value;
            if (id) data.version = Number(picker.selectedOptions[0].dataset.version);
            perform(form, async () => {
                if (!data.name) throw new Error('请填写分类名称');
                await write(id ? path + '/' + id : path, data, id ? 'PUT' : 'POST');
                location.reload();
            }, error);
        };
        remove.onclick = () => {
            const option = picker.selectedOptions[0];
            if (!option.value || !confirm('删除「' + option.text + '」？文章会保留并回到未分类。')) return;
            perform(form, async () => {
                await write(path + '/' + option.value + '?version=' + option.dataset.version, undefined, 'DELETE');
                location.reload();
            }, error);
        };
    }

    const move = find('#change-category');
    document.querySelectorAll('.change-category').forEach(button => button.onclick = () => {
        const form = move.querySelector('form');
        const error = form.querySelector('.error');
        const target = form.elements.targetId;
        const previousId = Number(button.dataset.category) || null;
        target.value = button.dataset.category || '';
        if (target.selectedIndex < 0) target.value = '';
        error.hidden = true;
        move.querySelector('.hint').textContent = button.closest('article').querySelector('h2').textContent;
        form.onsubmit = event => {
            event.preventDefault();
            const targetId = Number(target.value);
            perform(form, async () => {
                await write(drafts + '/' + button.dataset.id + '/category', {previousId, targetId}, 'PUT');
                location.reload();
            }, error);
        };
        move.showModal();
    });

    const review = find('#review');
    review?.addEventListener('submit', event => {
        event.preventDefault();
        const action = event.submitter?.value;
        if (!['publish', 'return'].includes(action)) return;
        const data = {version: Number(review.dataset.version)};
        if (action === 'publish') {
            if (!confirm('确认审核通过并立即向访客公开这篇文章？')) return;
            data.categoryId = Number(find('#category').value) || null;
        } else {
            data.reason = review.elements.reason.value.trim();
        }
        perform(review, async () => {
            const result = await write('/api/admin/reviews/' + review.dataset.id + '/' + action, data);
            location.replace(action === 'publish' ? '/articles/' + result.articleId : '/admin/reviews?returned');
        });
    });
})();
