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
        if (!option.value || !confirm('删除「' + option.text + '」？文章会回到未分类，原先受分类限制的文章仍为私密。')) return;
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

    // 两种审核入口共用 admin.js 的完整分类路径与建议校验，过期建议回退到顶层 codex。
    function reviewCategory({author, category}) {
        if (author !== 'codex') return '';
        const root = [...categories].find(([, item]) => !item.parent && item.name === 'codex')?.[0];
        if (!root) return '';
        return categories.get(category)?.parent === root ? category : root;
    }

    function reviewVisibility(picker, privacy, hint) {
        function update() {
            if (categoryHidden(picker.value)) hint.textContent = '分类未公开，仅管理员和投稿作者可读。';
            else hint.textContent = privacy.checked ? '仅管理员和投稿作者可读。' : '发布后所有访客可读。';
        }
        privacy.onchange = picker.onchange = update;
        update();
    }

    const review = find('#review');
    if (review) {
        const selected = reviewCategory(review.dataset);
        if (selected) {
            categoryPicker.value = selected;
            const note = find('#category-note');
            note.textContent = (selected === review.dataset.category ? '投稿建议' : '默认分类') + ' · ' + categoryLabel(selected);
            note.hidden = false;
        }
        reviewVisibility(categoryPicker, review.elements.privateArticle, find('#review-visibility'));
    }
    review?.addEventListener('submit', event => {
        event.preventDefault();
        const action = event.submitter?.value;
        if (!['publish', 'return'].includes(action)) return;
        const data = {version: Number(review.dataset.version)};
        if (action === 'publish') {
            data.privateArticle = review.elements.privateArticle.checked;
            if (!confirm(find('#review-visibility').textContent + '确认通过并发布？')) return;
            data.categoryId = Number(find('#category').value) || null;
        } else {
            data.reason = review.elements.reason.value.trim();
        }
        perform(review, async () => {
            const result = await write('/api/admin/reviews/' + review.dataset.id + '/' + action, data);
            location.replace(action === 'publish' ? '/articles/' + result.articleId : '/admin/reviews?returned');
        });
    });

    const toolbar = find('#review-toolbar');
    if (!toolbar) return;
    const picks = [...document.querySelectorAll('.review-pick')];
    const all = find('#review-all');
    const clear = find('#review-clear');
    const publish = find('#batch-publish');
    const remove = find('#batch-delete');
    const dialog = find('#review-batch');
    const form = dialog.querySelector('form');
    const error = dialog.querySelector('.error');
    const confirmButton = dialog.querySelector('[type=submit]');
    const list = find('#batch-items');

    function updateSelection() {
        const count = picks.filter(pick => pick.checked).length;
        all.checked = count === picks.length;
        all.indeterminate = count > 0 && !all.checked;
        find('#review-count').textContent = '已选 ' + count + ' 篇';
        clear.hidden = publish.disabled = remove.disabled = count === 0;
    }

    function selectPage(checked) {
        picks.forEach(pick => pick.checked = checked);
        updateSelection();
    }

    // JSON 数字必须能无损还原数据库标识和版本，避免舍入后误处理其他稿件。
    function reviewNumber(raw) {
        const number = Number(raw);
        if (!Number.isSafeInteger(number) || number <= 0 || String(number) !== raw) {
            throw new Error('无法核对稿件、版本或分类，请刷新后重试');
        }
        return number;
    }

    function batchItem({pick, picker, privacy}) {
        const item = {id: reviewNumber(pick.dataset.id), version: reviewNumber(pick.dataset.version)};
        if (picker) {
            item.categoryId = picker.value === '' ? null : reviewNumber(picker.value);
            item.privateArticle = privacy.checked;
        }
        return item;
    }

    function openBatch(publishing) {
        const selected = picks.filter(pick => pick.checked);
        if (!selected.length) return;
        error.hidden = true;
        find('#batch-title').textContent = (publishing ? '通过并发布 ' : '永久删除 ') + selected.length + ' 篇稿件？';
        find('#batch-hint').textContent = publishing ? '请核对每篇文章的分类和阅读范围，确认后立即发布。'
            : '这些稿件会从待审列表和作者的「我的投稿」中永久删除，原稿无法恢复。';
        confirmButton.textContent = publishing ? '确认发布' : '确认永久删除';
        confirmButton.value = publishing ? 'publish' : 'delete';
        list.replaceChildren();
        const rows = selected.map(pick => {
            const title = pick.closest('article').querySelector('h2').textContent;
            const row = document.createElement('li');
            row.textContent = title + ' · @' + pick.dataset.author;
            list.append(row);
            if (!publishing) return {pick};
            const picker = categoryPicker.cloneNode(true);
            picker.removeAttribute('id');
            picker.setAttribute('aria-label', '《' + title + '》发布到');
            picker.value = reviewCategory(pick.dataset);
            const label = document.createElement('label');
            label.className = 'privacy-choice';
            const privacy = document.createElement('input');
            privacy.type = 'checkbox';
            privacy.setAttribute('aria-label', '《' + title + '》设为私密');
            label.append(privacy, '设为私密');
            const hint = document.createElement('small');
            hint.className = 'category-note';
            hint.setAttribute('role', 'status');
            row.append(picker, label, hint);
            reviewVisibility(picker, privacy, hint);
            return {pick, picker, privacy};
        });
        form.onsubmit = event => {
            event.preventDefault();
            perform(form, async () => {
                const items = rows.map(batchItem);
                const path = '/api/admin/reviews/batch';
                await write(publishing ? path + '/publish' : path, {items}, publishing ? 'POST' : 'DELETE');
                dialog.close();
                const page = Number(toolbar.dataset.page);
                const next = items.length === picks.length ? Math.max(1, page - 1) : page;
                location.replace('/admin/reviews?page=' + next + (publishing ? '&published' : '&deleted'));
            }, error);
        };
        dialog.showModal();
        list.scrollTop = 0;
    }

    dialog.oncancel = event => {
        if (confirmButton.disabled) event.preventDefault();
    };
    dialog.onclick = event => {
        if (event.target === dialog && !confirmButton.disabled) dialog.close();
    };
    all.onchange = () => selectPage(all.checked);
    clear.onclick = () => selectPage(false);
    picks.forEach(pick => pick.onchange = updateSelection);
    publish.onclick = () => openBatch(true);
    remove.onclick = () => openBatch(false);
    updateSelection();
})();
