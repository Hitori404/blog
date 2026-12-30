const prefix = 'bocchi:unsaved:';

// 已在服务器的相同文本不必重复恢复，版本不一致的副本必须人工核对。
export function availableDrafts(storage, id, version, current) {
    const copies = [];
    const fields = ['title', 'summary', 'content'];
    for (const name of Object.keys(storage)) {
        if (!name.startsWith(prefix)) continue;
        const raw = storage.getItem(name);
        let item;
        try { item = JSON.parse(raw); } catch { continue; }
        if (!item || item.id !== id || !Number.isFinite(item.time)) continue;
        if (!fields.every(field => typeof item[field] === 'string')) continue;
        if (fields.every(field => item[field] === current[field])) continue;
        const stale = Boolean(item.autoPaused || (id && item.version !== version));
        copies.push({...item, key: name, raw, stale});
    }
    return copies.sort((a, b) => b.time - a.time);
}

// 每个窗口只维护自己的副本。确认保存后仅删除没有被其他窗口改写的内容。
export function createRecovery() {
    const key = prefix + crypto.getRandomValues(new Uint32Array(4)).join('-');
    let restored;
    let warned = false;
    function store(action) {
        try {
            return action(localStorage);
        } catch {
            if (!warned) toast('浏览器本地存储不可用，请及时手动保存草稿');
            warned = true;
        }
    }
    function remove(storage, item) {
        if (storage.getItem(item.key) === item.raw) storage.removeItem(item.key);
    }
    function save(draft) {
        store(storage => {
            storage.setItem(key, JSON.stringify({...draft, time: Date.now()}));
            if (restored) remove(storage, restored);
            restored = null;
        });
    }
    function clear() {
        store(storage => storage.removeItem(key));
    }
    function offer(id, version, current, restore) {
        const copies = store(storage => availableDrafts(storage, id, version, current));
        if (!copies?.length) return;
        const dialog = document.querySelector('#recover-dialog');
        const picker = dialog.querySelector('#recover-items');
        const selected = () => copies[picker.selectedIndex];
        for (const item of copies) {
            const label = new Date(item.time).toLocaleString() + ' · ' + (item.title || '未命名草稿');
            picker.add(new Option(label));
        }
        picker.onchange = () => {
            const item = selected();
            dialog.querySelector('#recover-preview').textContent =
                [item.title, item.summary, item.content].join('\n').slice(0, 800);
            dialog.querySelector('#recover-note').textContent = item.stale
                ? '服务器可能已有新版。恢复后请核对内容，再手动保存。'
                : '恢复后可继续编辑，草稿不会自动发布。';
        };
        dialog.querySelector('#later').onclick = () => dialog.close();
        dialog.querySelector('#discard-recovery').onclick = () => {
            if (!confirm('永久丢弃所选的本地副本？')) return;
            store(storage => remove(storage, selected()));
            copies.splice(picker.selectedIndex, 1);
            picker.remove(picker.selectedIndex);
            if (copies.length) picker.onchange();
            else dialog.close();
        };
        dialog.querySelector('#recover').onclick = () => {
            restored = selected();
            restore(restored, restored.stale);
            dialog.close();
        };
        picker.onchange();
        dialog.showModal();
    }
    return {save, clear, offer};
}
